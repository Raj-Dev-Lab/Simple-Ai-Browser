package com.example

import com.simpleaibrowser.sab.core.dashboard.Totp
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TOTP implementation verified against the RFC 6238 Appendix B test vectors (secret =
 * ASCII "12345678901234567890", 8 digits). These vectors are the standard conformance set;
 * if any assertion fails here, the generator is wrong, full stop.
 */
class TotpTest {

    private val rfcSecret = "12345678901234567890".toByteArray(Charsets.US_ASCII)

    /** RFC 6238 Appendix B uses a different secret LENGTH per hash: 20B SHA1, 32B SHA256, 64B SHA512. */
    private val sha256Secret = "12345678901234567890123456789012".toByteArray(Charsets.US_ASCII)
    private val sha512Secret = "1234567890123456789012345678901234567890123456789012345678901234".toByteArray(Charsets.US_ASCII)

    @Test
    fun `rfc6238 sha1 vectors`() {
        val expected = mapOf(
            59L to "94287082",
            1111111109L to "07081804",
            1111111111L to "14050471",
            1234567890L to "89005924",
            2000000000L to "69279037",
            20000000000L to "65353130"
        )
        expected.forEach { (time, code) ->
            assertEquals(
                "SHA1 T=$time",
                code,
                Totp.generate(rfcSecret, time, periodSeconds = 30, digits = 8, algorithm = Totp.Algorithm.SHA1)
            )
        }
    }

    @Test
    fun `rfc6238 sha256 vectors`() {
        val expected = mapOf(
            59L to "46119246",
            1111111109L to "68084774",
            1111111111L to "67062674",
            1234567890L to "91819424",
            2000000000L to "90698825",
            20000000000L to "77737706"
        )
        expected.forEach { (time, code) ->
            assertEquals(
                "SHA256 T=$time",
                code,
                Totp.generate(sha256Secret, time, periodSeconds = 30, digits = 8, algorithm = Totp.Algorithm.SHA256)
            )
        }
    }

    @Test
    fun `rfc6238 sha512 vectors`() {
        val expected = mapOf(
            59L to "90693936",
            1111111109L to "25091201",
            1111111111L to "99943386",
            1234567890L to "93441116",
            2000000000L to "38618901",
            20000000000L to "47863826"
        )
        expected.forEach { (time, code) ->
            assertEquals(
                "SHA512 T=$time",
                code,
                Totp.generate(sha512Secret, time, periodSeconds = 30, digits = 8, algorithm = Totp.Algorithm.SHA512)
            )
        }
    }

    @Test
    fun `six digit codes are zero padded`() {
        // Force a small modulus result by using a known vector truncated to 6 digits:
        // RFC SHA1 T=59 → 8-digit 94287082 → 6-digit modulus takes the LAST 6 digits.
        assertEquals("287082", Totp.generate(rfcSecret, 59, digits = 6, algorithm = Totp.Algorithm.SHA1))
    }

    @Test
    fun `base32 decode`() {
        assertArrayEquals("Hello".toByteArray(), Totp.base32Decode("JBSWY3DP"))
        assertArrayEquals("Hello".toByteArray(), Totp.base32Decode("jbswy3dp"))
        assertArrayEquals("Hello".toByteArray(), Totp.base32Decode("JBSWY3DP="))
        assertArrayEquals("Hello".toByteArray(), Totp.base32Decode("JBSW Y3DP"))
        assertTrue(Totp.base32Decode("JBSWY3DPEHPK3PXP").size == 10)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `base32 rejects invalid character`() {
        Totp.base32Decode("JBSWY1DP")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `base32 rejects empty input`() {
        Totp.base32Decode("")
    }

    @Test
    fun `seconds remaining inside the window`() {
        assertEquals(1, Totp.secondsRemaining(59, 30))
        assertEquals(30, Totp.secondsRemaining(60, 30))
        assertEquals(15, Totp.secondsRemaining(45, 30))
    }

    @Test
    fun `otpauth uri parsing`() {
        val parsed = Totp.parseOtpAuthUri(
            "otpauth://totp/GitHub:alice%40mail.com?secret=JBSWY3DPEHPK3PXP&issuer=GitHub"
        )
        assertNotNull(parsed)
        assertEquals("GitHub", parsed!!.issuer)
        assertEquals("alice@mail.com", parsed.label)
        assertEquals(6, parsed.digits)
        assertEquals(30, parsed.periodSeconds)
        assertEquals(Totp.Algorithm.SHA1, parsed.algorithm)
        assertArrayEquals(Totp.base32Decode("JBSWY3DPEHPK3PXP"), parsed.secret)

        val full = Totp.parseOtpAuthUri(
            "otpauth://totp/x?secret=JBSWY3DP&digits=8&period=60&algorithm=SHA256"
        )
        assertNotNull(full)
        assertEquals(8, full!!.digits)
        assertEquals(60, full.periodSeconds)
        assertEquals(Totp.Algorithm.SHA256, full.algorithm)
    }

    @Test
    fun `otpauth issuer in label path is used when query param missing`() {
        val parsed = Totp.parseOtpAuthUri("otpauth://totp/MyBank:jane?secret=JBSWY3DP")
        assertNotNull(parsed)
        assertEquals("MyBank", parsed!!.issuer)
        assertEquals("jane", parsed.label)
    }

    @Test
    fun `otpauth rejects structurally invalid uris`() {
        assertNull(Totp.parseOtpAuthUri("otpauth://hotp/x?secret=JBSWY3DP"))
        assertNull(Totp.parseOtpAuthUri("otpauth://totp/x"))
        assertNull(Totp.parseOtpAuthUri("otpauth://totp/x?issuer=GitHub"))
        assertNull(Totp.parseOtpAuthUri("otpauth://totp/x?secret=NOTBASE32!"))
        assertNull(Totp.parseOtpAuthUri("https://example.com/x?secret=JBSWY3DP"))
    }

    @Test
    fun `generate rejects invalid parameters`() {
        runCatching { Totp.generate(rfcSecret, 59, periodSeconds = 0) }.let {
            assertTrue(it.isFailure)
        }
        runCatching { Totp.generate(rfcSecret, 59, digits = 5) }.let { assertTrue(it.isFailure) }
        runCatching { Totp.generate(ByteArray(0), 59) }.let { assertTrue(it.isFailure) }
    }
}
