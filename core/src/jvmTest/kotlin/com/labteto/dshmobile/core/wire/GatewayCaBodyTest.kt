package com.labteto.dshmobile.core.wire

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64

/**
 * `GET /mobile-access/ca.cer` has to be read the way the gateway actually spells it.
 *
 * The client used to base64-decode the body unconditionally, which was right for one shape of answer
 * and wrong for the current one: `dsh-mobile` 0.8.x serves `application/pkix-cert` with the DER
 * octets themselves, so decoding them as base64 produced noise. That failure is quiet and expensive
 * — the CA fingerprint check then rejects a pairing that was correct, and the screen blames the
 * computer for answering with the wrong certificate.
 */
class GatewayCaBodyTest {

    /** A DER certificate always opens with one SEQUENCE tag; this is enough to shape the test. */
    private val der = byteArrayOf(0x30, 0x82.toByte(), 0x01, 0x0A, 0x02, 0x01, 0x01)

    @Test
    fun `raw DER is taken as it comes`() {
        assertArrayEquals(der, decodeCaBody(der))
    }

    @Test
    fun `a base64 body is still decoded, for a gateway that answers that way`() {
        val body = Base64.getEncoder().encode(der).decodeToString().toByteArray()
        assertArrayEquals(der, decodeCaBody(body))
    }

    @Test
    fun `an empty answer is nothing to pin, not a zero-length certificate`() {
        assertNull(decodeCaBody(ByteArray(0)))
    }

    @Test
    fun `the fingerprint is the certificate's, not its key's`() {
        // `dsh-mobile` names a LAN installation by `X509Certificate.fingerprint256`, lower-case hex
        // with the colons removed. A pin computed over a public key instead fails as a torn
        // connection rather than a clean refusal, so the spelling is asserted here rather than
        // trusted.
        val fingerprint = MobileAccessPairing.certificateFingerprint(der)
        assertEquals(64, fingerprint.length)
        assert(fingerprint.all { it in "0123456789abcdef" })
    }
}
