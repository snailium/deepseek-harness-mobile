package com.labteto.dshmobile.ui.screens.pair

import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.labteto.dshmobile.connection.ConnectMode
import com.labteto.dshmobile.connection.ConnectionManager
import com.labteto.dshmobile.connection.GatewayIdentity
import com.labteto.dshmobile.connection.GatewaySessions
import com.labteto.dshmobile.connection.HarnessClientFactory
import com.labteto.dshmobile.connection.HostConfig
import com.labteto.dshmobile.connection.HostsStore
import com.labteto.dshmobile.connection.RelayCredentialStore
import com.labteto.dshmobile.connection.RelayIdentity
import com.labteto.dshmobile.core.wire.MobileAccess
import com.labteto.dshmobile.core.wire.MobileAccessInvite
import com.labteto.dshmobile.core.wire.MobileAccessPairing
import com.labteto.dshmobile.core.wire.MobileAccessTls
import com.labteto.dshmobile.core.wire.NativePairOutcome
import com.labteto.dshmobile.core.wire.TransportFailure
import com.labteto.dshmobile.core.wire.ObservedKey
import com.labteto.dshmobile.core.wire.OkHttpPlainHttp
import com.labteto.dshmobile.core.wire.PlainHttp
import com.labteto.dshmobile.core.wire.RelayTls
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import javax.inject.Inject

/**
 * The Android owner of the Pair screen.
 *
 * Everything the screen decides is in [PairController] (`:sharedUi`), which iOS drives too; this class
 * is what ties it to Android: it is the Hilt-scoped owner whose `viewModelScope` is the controller's
 * lifetime, and it builds the controller over the app's own singletons ([AndroidPairPorts], adapters
 * over them, so no stored data moved).
 *
 * It is scoped to the activity rather than to the screen, so it outlives a closed pairing screen. That
 * is why [PairUiState.paired] is a one-shot signal the screen consumes.
 */
@HiltViewModel
class PairViewModel @Inject constructor(
    hostsStore: HostsStore,
    credentials: RelayCredentialStore,
    clientFactory: HarnessClientFactory,
    connectionManager: ConnectionManager,
    gatewaySessions: GatewaySessions,
    okHttpClient: OkHttpClient,
) : ViewModel() {

    val controller: PairController = PairController(
        scope = viewModelScope,
        ports = AndroidPairPorts(
            hostsStore, credentials, clientFactory, connectionManager, gatewaySessions, okHttpClient,
        ),
    )

    val state: StateFlow<PairUiState> = controller.state
}

/**
 * [PairPorts] over what the Android app already has.
 *
 * The HTTP is OkHttp, wrapped in `OkHttpPlainHttp` exactly as the `RelayPairing.claim` extensions do:
 * a pinned client from the factory for a scanned QR, `RelayTls.trustOnFirstUseClient` for a typed
 * `https` address, the app's shared client otherwise. Nothing here is new behaviour; it is the
 * `PairViewModel` of before, cut at the points where iOS does something else.
 */
internal class AndroidPairPorts(
    private val hostsStore: HostsStore,
    private val credentials: RelayCredentialStore,
    private val clientFactory: HarnessClientFactory,
    private val connectionManager: ConnectionManager,
    private val gatewaySessions: GatewaySessions,
    private val okHttpClient: OkHttpClient,
) : PairPorts {

    /**
     * `Build.MODEL` rather than a generated id: the list is read by a person deciding what to revoke,
     * and "Pixel 8" answers that question where a UUID does not.
     */
    override val deviceName: String =
        listOfNotNull(Build.MANUFACTURER?.takeIf { Build.MODEL?.startsWith(it, ignoreCase = true) == false }, Build.MODEL)
            .joinToString(" ")
            .ifBlank { "Android device" }

    override fun nowMillis(): Long = System.currentTimeMillis()

    override suspend fun <T> withHttp(
        fingerprint: String?,
        observed: ObservedKey?,
        block: suspend (PlainHttp) -> T,
    ): T {
        val client = when {
            fingerprint != null -> clientFactory.httpClient(fingerprint)
            observed != null -> RelayTls.trustOnFirstUseClient(okHttpClient, observed)
            else -> okHttpClient
        }
        return block(OkHttpPlainHttp(client))
    }

    override suspend fun rememberRelay(host: String, port: Int, basePath: String, relay: RelayIdentity): HostConfig =
        hostsStore.rememberHost(
            name = host,
            host = host,
            port = port,
            isLoopback = false,
            basePath = basePath,
            relay = relay,
        )

    override suspend fun storeToken(hostId: String, token: String) = credentials.put(hostId, token)

    override suspend fun connect(config: HostConfig) = connectionManager.connect(config)

    /**
     * Enrol with a `dsh-mobile` gateway: pin what it serves, then claim, then store.
     *
     * The order is the whole security story. The gateway is spoken to first over a connection that
     * trusts anything, because nothing is known about it yet — but nothing is *sent* on that
     * connection either: the metadata probe and the CA fetch are unauthenticated reads. The
     * certificate that comes back is then checked against the fingerprint in the invitation, which
     * the user already holds, and only a match is stored. The claim — the one request that carries
     * the single-use code — is made over a connection pinned to that CA (or, when the gateway serves
     * a publicly trusted certificate, over the ordinary system-trust client).
     *
     * That is why a wrong-computer code fails *before* the code is spent: the fingerprint is checked
     * first, and a mismatch is a refusal rather than a warning.
     */
    override suspend fun enrolGateway(
        invite: MobileAccessInvite,
        declared: String?,
        label: String,
    ): GatewayEnrolment {
        val origin = invite.origin ?: declared?.let { MobileAccess.originOf(it) }
            ?: return GatewayEnrolment.Failed(PairFailure.AddressRequired)
        val parsed = origin.toHttpUrlOrNull()
            ?: return GatewayEnrolment.Failed(PairFailure.InvalidUrl)
        val authority = "${parsed.host}:${parsed.port}"
        val secure = parsed.scheme == "https"
        // Reads only, on a connection that cannot be verified yet; see the KDoc above.
        val probe = if (secure) MobileAccessTls.unpinnedClient(okHttpClient) else okHttpClient
        if (MobileAccessPairing.metadata(origin, probe) == null) {
            return GatewayEnrolment.Failed(PairFailure.NotAGateway(authority))
        }
        val caDer = if (secure) MobileAccessPairing.caCertificate(origin, probe) else null
        val fingerprint = caDer?.let { MobileAccessPairing.certificateFingerprint(it) }
        if (fingerprint != null && fingerprint != invite.instanceId) {
            return GatewayEnrolment.Failed(PairFailure.GatewayCaMismatch(authority))
        }
        if (fingerprint == null && invite.pinsPairingCa) {
            // A `dsh2.` key promises a CA to pin and the gateway served none, so the invitation and
            // the endpoint disagree. Continuing would mean trusting the platform store after being
            // told not to.
            return GatewayEnrolment.Failed(PairFailure.GatewayCaMismatch(authority))
        }
        val claimClient = if (caDer != null) MobileAccessTls.caPinnedClient(okHttpClient, caDer) else okHttpClient
        return when (val outcome = MobileAccessPairing.nativePair(origin, invite.token, label, claimClient)) {
            is NativePairOutcome.Paired -> enrolGateway(parsed, invite, outcome, caDer, fingerprint)
            // 401 is the gateway declining the token without saying why: wrong, expired, or replaced
            // by a newer window. Expiry is the one a reader can act on, and it is the common case —
            // a QR left on screen goes stale after a few minutes, and opening a new pairing window
            // invalidates the previous one immediately.
            NativePairOutcome.Rejected -> GatewayEnrolment.Failed(PairFailure.Expired)
            NativePairOutcome.HostRefused -> GatewayEnrolment.Failed(PairFailure.HostRefused(authority))
            is NativePairOutcome.RateLimited ->
                GatewayEnrolment.Failed(PairFailure.RateLimited(outcome.retryAfterSeconds))
            is NativePairOutcome.Unreachable ->
                GatewayEnrolment.Failed(
                    if (outcome.failure.kind == TransportFailure.CERTIFICATE_PIN) {
                        PairFailure.GatewayCaMismatch(authority)
                    } else {
                        PairFailure.Unreachable(authority)
                    },
                )
        }
    }

    /** Store what the claim produced, in the order everything downstream depends on. */
    private suspend fun enrolGateway(
        url: HttpUrl,
        invite: MobileAccessInvite,
        outcome: NativePairOutcome.Paired,
        caDer: ByteArray?,
        fingerprint: String?,
    ): GatewayEnrolment {
        val response = outcome.response
        val config = hostsStore.rememberHost(
            name = url.host,
            host = url.host,
            port = url.port,
            isLoopback = false,
            useTls = url.scheme == "https",
            basePath = url.encodedPath.trimEnd('/').takeIf { it.isNotEmpty() }.orEmpty(),
            gateway = GatewayIdentity(
                deviceId = response.deviceId,
                // The invitation's id, not the answer's: the answer repeats it, and a gateway that
                // answered with a different one is a different computer than the code named.
                instanceId = invite.instanceId,
                caDer = caDer?.let { java.util.Base64.getEncoder().encodeToString(it) },
                caFingerprint = fingerprint,
                // The capability this build asks for; null on a gateway that does not have one yet.
                installationId = response.installationId,
            ),
        )
        // The endpoint is remembered first so it has an id, the durable half of the credential is
        // stored against that id, and the session is adopted so the first connect needs no renewal.
        gatewaySessions.forget(config.id)
        if (response.deviceToken.isNotBlank()) credentials.put(config.id, response.deviceToken)
        gatewaySessions.adopt(config.id, response)
        // A paired endpoint lives on the "paired" half of the connect screen, and a gateway is one.
        // Without this the endpoint just enrolled would be filed under the LAN half and not shown.
        hostsStore.setSetting { it.copy(connectMode = ConnectMode.RELAY) }
        return GatewayEnrolment.Enrolled(config)
    }
}
