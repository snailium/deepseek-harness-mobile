package com.labteto.dshmobile.core.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The one negotiated addition to the native pairing contract: the gateway's installation id.
 *
 * `dsh-mobile` 0.6.16 started identifying a *computer installation* separately from a pairing, and
 * had to add it without breaking published Apps — those reject an answer carrying a key they do not
 * know, so the gateway withholds it unless the request asks for it by name. This test holds the
 * three facts that arrangement rests on: the header and the capability value are spelled the way
 * the gateway matches them, an answer carrying the extra key still decodes, and an answer that
 * omits it (an older gateway) decodes too.
 */
class MobileAccessCapabilityTest {

    @Test
    fun `the capability is requested with the exact header and value the gateway matches`() {
        // Both are string comparisons on the gateway side, so a different case or a hyphen in the
        // wrong place is silently "capability not requested" rather than an error.
        assertEquals("X-DSH-Mobile-Capabilities", MobileAccess.CAPABILITIES_HEADER)
        assertEquals("installation-id", MobileAccess.CAPABILITY_INSTALLATION_ID)
    }

    @Test
    fun `a pairing answer carrying an installation id decodes`() {
        val body = """
            {"instanceId":"abc","installationId":"inst-1","deviceId":"dev-1",
             "deviceToken":"dt","deviceExpiresAt":10,"sessionToken":"st",
             "csrfToken":"ct","sessionExpiresAt":20}
        """.trimIndent()
        val response = WireJson.decodeFromString(NativePairResponse.serializer(), body)
        assertEquals("inst-1", response.installationId)
        assertEquals("dev-1", response.deviceId)
    }

    @Test
    fun `an older gateway's answer, with no installation id, still decodes`() {
        val body = """
            {"instanceId":"abc","deviceId":"dev-1","deviceToken":"dt",
             "deviceExpiresAt":10,"sessionToken":"st","csrfToken":"ct","sessionExpiresAt":20}
        """.trimIndent()
        val response = WireJson.decodeFromString(NativePairResponse.serializer(), body)
        assertNull(response.installationId)
        assertEquals("dev-1", response.deviceId)
    }

    @Test
    fun `renewal and probe answers carry it too`() {
        val renew = WireJson.decodeFromString(
            NativeRenewResponse.serializer(),
            """{"instanceId":"abc","installationId":"inst-1","deviceId":"dev-1",
                "sessionToken":"st","csrfToken":"ct","sessionExpiresAt":20}""",
        )
        assertEquals("inst-1", renew.installationId)

        val probe = WireJson.decodeFromString(
            NativeProbeResponse.serializer(),
            """{"instanceId":"abc","installationId":"inst-1","deviceId":"dev-1","deviceExpiresAt":10}""",
        )
        assertEquals("inst-1", probe.installationId)
    }
}
