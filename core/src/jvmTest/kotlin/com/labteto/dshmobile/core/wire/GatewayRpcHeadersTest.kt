package com.labteto.dshmobile.core.wire

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * What a `dsh-mobile` gateway demands of every mutation, at the transport that actually sends them.
 *
 * The gateway's fence runs before any route: a non-GET with no accepted `Origin` is a **403**, and one
 * without the CSRF token is a **403** again, in both cases before the harness is reached and with no
 * body saying which of the two failed. A client missing either therefore looks paired and alive — the
 * mux handshake is a GET and gets through — while every `session/…` call afterwards is refused, which
 * is a connected app showing no sessions at all.
 */
class GatewayRpcHeadersTest {

    private val seen = CopyOnWriteArrayList<Map<String, String>>()

    private val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/api/ping") { exchange ->
            record(exchange)
            val body = "{}".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        start()
    }

    private val baseUrl = "http://127.0.0.1:${server.address.port}"

    @After
    fun stop() = server.stop(0)

    private fun record(exchange: HttpExchange) {
        seen += exchange.requestHeaders.entries.associate { (k, v) -> k.lowercase() to v.first() }
        exchange.requestBody.use { it.readBytes() }
    }

    @Test
    fun `a gateway mutation carries the origin and the csrf token`() = runBlocking {
        val transport = OkHttpRpcTransport(
            baseUrl = baseUrl,
            client = OkHttpClient(),
            origin = "https://192.168.111.90:3443",
            csrf = "ct-7",
            cookie = MobileAccess.sessionCookie("st-7"),
        )
        transport.post("/api/ping", "{}")

        val headers = seen.single()
        assertEquals("https://192.168.111.90:3443", headers["origin"])
        assertEquals("ct-7", headers[MobileAccess.CSRF_HEADER])
        assertEquals("dsh_ma_session=st-7", headers["cookie"])
    }

    @Test
    fun `a harness or relay request carries neither`() = runBlocking {
        val transport = OkHttpRpcTransport(baseUrl = baseUrl, client = OkHttpClient())
        transport.post("/api/ping", "{}")

        val headers = seen.single()
        // A relay and a bare harness never read these, and sending an Origin to one would be
        // claiming a browser context this client is not in.
        assertNull(headers["origin"])
        assertNull(headers[MobileAccess.CSRF_HEADER])
    }

    @Test
    fun `the csrf header is the one the gateway reads`() = runBlocking {
        // A string the fence compares against its own constant, so a different spelling is
        // "no token" rather than an error.
        assertEquals("x-dsh-mobile-csrf", MobileAccess.CSRF_HEADER)
    }
}
