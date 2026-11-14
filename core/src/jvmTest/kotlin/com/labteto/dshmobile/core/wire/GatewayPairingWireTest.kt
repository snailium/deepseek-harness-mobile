package com.labteto.dshmobile.core.wire

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The gateway pairing exchange against a server that answers the way `dsh-mobile` 0.8.5 does.
 *
 * The shapes here are copied from that plugin's own route handlers, not from this client's DTOs,
 * which is the point: a field this client stopped matching would still round-trip through its own
 * serializer undetected. Three things in particular are pinned, because each of them fails silently:
 * the `ca.cer` body is DER rather than base64 text, the installation id only arrives when the
 * capability header asks for it, and a POST without an `Origin` is a 403 before any route is
 * reached.
 */
class GatewayPairingWireTest {

    private val requests = CopyOnWriteArrayList<Recorded>()

    private data class Recorded(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String,
    )

    /** A certificate only has to *start* like one for the encoding decision; nothing verifies it here. */
    private val caDer = byteArrayOf(0x30, 0x82.toByte(), 0x02, 0x0A, 0x02, 0x01, 0x01, 0x30, 0x00)

    private val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/mobile-access/metadata") { exchange ->
            recorded(exchange)
            json(exchange, 200, """{"version":1,"pluginVersion":"0.8.5","minimumAndroidAppVersion":"0.7.2","discoveryProtocol":1}""")
        }
        createContext("/mobile-access/ca.cer") { exchange ->
            recorded(exchange)
            // `application/pkix-cert` with the DER octets themselves — 0.8.5's actual answer.
            exchange.responseHeaders.add("Content-Type", "application/pkix-cert")
            exchange.sendResponseHeaders(200, caDer.size.toLong())
            exchange.responseBody.use { it.write(caDer) }
        }
        createContext("/mobile-access/auth/native-pair") { exchange ->
            val body = recorded(exchange)
            val origin = exchange.requestHeaders.getFirst("Origin")
            val capability = exchange.requestHeaders.getFirst("X-DSH-Mobile-Capabilities")
            if (origin == null) {
                // The gateway's own fence: a mutation with no Origin never reaches the route.
                json(exchange, 403, """{"error":"forbidden"}""")
                return@createContext
            }
            val installation = if (capability == "installation-id") ""","installationId":"inst-42"""" else ""
            assertTrue(body.contains(""""tok-1""""))
            json(
                exchange,
                201,
                """{"instanceId":"abc","deviceId":"dev-7","deviceToken":"dt-7","deviceExpiresAt":99,
                   "sessionToken":"st-7","csrfToken":"ct-7","sessionExpiresAt":100$installation}""",
            )
        }
        start()
    }

    private val baseUrl = "http://127.0.0.1:${server.address.port}"

    private val client = OkHttpClient()

    @After
    fun stop() = server.stop(0)

    private fun recorded(exchange: HttpExchange): String {
        val body = exchange.requestBody.use { it.readBytes() }.decodeToString()
        requests += Recorded(
            method = exchange.requestMethod,
            path = exchange.requestURI.path,
            headers = exchange.requestHeaders.entries.associate { (k, v) -> k.lowercase() to v.first() },
            body = body,
        )
        return body
    }

    private fun json(exchange: HttpExchange, status: Int, body: String) {
        val bytes = body.toByteArray()
        exchange.responseHeaders.add("Content-Type", "application/json")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    @Test
    fun `metadata says what the address is, and names the plugin version`() = runBlocking {
        val metadata = MobileAccessPairing.metadata(baseUrl, client)
        assertNotNull(metadata)
        assertEquals("0.8.5", metadata!!.pluginVersion)
        assertEquals(1, metadata.discoveryProtocol)
        assertEquals("0.7.2", metadata.minimumAndroidAppVersion)
    }

    @Test
    fun `the CA comes back as the DER octets the gateway served, not as base64`() = runBlocking {
        val served = MobileAccessPairing.caCertificate(baseUrl, client)
        assertTrue("a CA must arrive intact", caDer.contentEquals(served))
    }

    @Test
    fun `a claim carries the origin and asks for the installation id`() = runBlocking {
        val outcome = MobileAccessPairing.nativePair(baseUrl, "tok-1", "Pixel", client)
        assertTrue("expected a pairing, got $outcome", outcome is NativePairOutcome.Paired)
        val response = (outcome as NativePairOutcome.Paired).response
        assertEquals("dev-7", response.deviceId)
        assertEquals("dt-7", response.deviceToken)
        assertEquals("inst-42", response.installationId)

        val claim = requests.single { it.path == "/mobile-access/auth/native-pair" }
        assertEquals("POST", claim.method)
        // The fence refuses a mutation with no Origin before the route runs, so its absence would
        // have surfaced as a 403 rather than a pairing — asserted because a 403 that *looks* like a
        // wrong code is exactly how this would be misdiagnosed.
        assertEquals(baseUrl, claim.headers["origin"])
        assertEquals(MobileAccess.CAPABILITY_INSTALLATION_ID, claim.headers["x-dsh-mobile-capabilities"])
    }

    @Test
    fun `a gateway that was not asked answers without the extra key`() = runBlocking {
        // An older gateway ignores the header; the client must still be able to use the answer.
        val body = """{"instanceId":"abc","deviceId":"dev-7","deviceToken":"dt-7","deviceExpiresAt":99,
                       "sessionToken":"st-7","csrfToken":"ct-7","sessionExpiresAt":100}"""
        val decoded = WireJson.decodeFromString(NativePairResponse.serializer(), body)
        assertEquals(null, decoded.installationId)
        assertEquals("dev-7", decoded.deviceId)
        assertTrue(Base64.getEncoder().encodeToString(caDer).isNotEmpty())
    }
}
