package com.labteto.dshmobile.connection

/**
 * What a successful relay pairing tells this app about an endpoint.
 *
 * Grouped rather than passed as four loose parameters because they are only ever meaningful
 * together: a fingerprint without a device id describes a relay this device cannot talk to, and a
 * device id without a scheme describes one it cannot address.
 *
 * It lives in the shared module since the Pair screen moved there: both apps hand one to their store
 * when a relay has been paired (`HostsStore.rememberHost` on Android, `UserDefaultsConnectStore` on iOS).
 */
data class RelayIdentity(
    val deviceId: String,
    val useTls: Boolean,
    val fingerprint: String?,
    val tokenExpiresAt: Long,
)

/**
 * What a successful `dsh-mobile` gateway pairing tells this app about an endpoint.
 *
 * Grouped for the same reason as [RelayIdentity]: the device id alone would describe a gateway this
 * app cannot address, and the CA is meaningless without the id it was verified against.
 *
 * [caDer] and [caFingerprint] are both null for a gateway on a publicly trusted certificate — a
 * tunnel or a reverse proxy — and both set for a LAN one, where the private CA *is* the identity.
 */
data class GatewayIdentity(
    val deviceId: String,
    val instanceId: String,
    val caDer: String?,
    val caFingerprint: String?,
    /**
     * The computer installation the gateway named, when it answered with one.
     *
     * Nullable because it is a negotiated capability rather than a base field: a gateway older than
     * 0.6.8 does not have one to give, and a pairing made through one is still a good pairing.
     */
    val installationId: String? = null,
)
