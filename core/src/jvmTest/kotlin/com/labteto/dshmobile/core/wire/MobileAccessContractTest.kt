package com.labteto.dshmobile.core.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The two pure pieces that decide whether this client can talk to a gateway at all.
 *
 * Both were read off `dsh-mobile`'s own route handlers rather than inferred, and both fail quietly:
 * a discovery card whose keys drifted stops finding the computer (and the phone concludes nothing is
 * there), and an `Origin` the fence does not accept is a 403 on every mutation and on the mux
 * upgrade — which reads as "the gateway refused this device" rather than "the header was wrong".
 */
class MobileAccessContractTest {

    @Test
    fun `the discovery card decodes the keys 0_8_5 actually sends`() {
        // GET /mobile-access/discovery, and the same JSON is what a broadcast answer carries.
        val body = """{"deviceName":"dsh2","origin":"https://192.168.111.90:3443",
                       "port":3443,"protocol":1,"instanceId":"${"a".repeat(64)}"}"""
        val card = WireJson.decodeFromString(MobileAccessCard.serializer(), body)
        assertEquals("dsh2", card.deviceName)
        assertEquals("https://192.168.111.90:3443", card.origin)
        assertEquals(3443, card.port)
        assertEquals(1, card.protocol)
        assertEquals(64, card.instanceId?.length)
    }

    @Test
    fun `an origin is scheme and authority only`() {
        // Every shape the app hands a gateway: a typed address, a discovered base URL with a proxy
        // root, a trailing slash from pasting the panel's link.
        assertEquals("https://192.168.111.90:3443", MobileAccess.originOf("https://192.168.111.90:3443"))
        assertEquals("https://dsh2.local:3443", MobileAccess.originOf("https://dsh2.local:3443/"))
        assertEquals("https://agent.example.com", MobileAccess.originOf("https://agent.example.com/proxy/dsh"))
        assertEquals("http://10.0.0.5:3080", MobileAccess.originOf("http://10.0.0.5:3080/api"))
        // The scheme is normalised because the fence compares it; the authority is left as the user
        // wrote it, because rewriting a host is not this function's business.
        assertEquals("https://dsh2.local:3443", MobileAccess.originOf("  HTTPS://dsh2.local:3443  "))
    }

    @Test
    fun `an address with no scheme has no origin, and says so instead of guessing one`() {
        assertNull(MobileAccess.originOf("192.168.111.90:3443"))
        assertNull(MobileAccess.originOf("dsh2.local"))
        assertNull(MobileAccess.originOf(""))
    }

    @Test
    fun `an instance id is 64 lower-case hex, which is what makes it checkable`() {
        assertEquals(true, MobileAccess.isInstanceId("a".repeat(64)))
        assertEquals(false, MobileAccess.isInstanceId("a".repeat(63)))
        // Uppercase is a different string, and the fingerprint comparison is exact.
        assertEquals(false, MobileAccess.isInstanceId("A".repeat(64)))
        assertEquals(false, MobileAccess.isInstanceId("g".repeat(64)))
    }
}
