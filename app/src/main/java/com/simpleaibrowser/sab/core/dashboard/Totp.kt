package com.simpleaibrowser.sab.core.dashboard

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * RFC 6238 TOTP implementation (pure Kotlin, no Android dependencies — fully unit-testable).
 *
 * Supports:
 *  - HMAC-SHA1 / HMAC-SHA256 / HMAC-SHA512
 *  - 6..8 digits (RFC allows any truncation length, 6-8 is what authenticator apps use)
 *  - configurable step (period) seconds, default 30
 *  - +/- drift windows for display (codes for the previous/next step)
 *
 * Base32 (RFC 4648, no padding) is included because otpauth:// secrets are Base32-encoded
 * and there is no android.util.Base32. Decoding is strict: rejects empty input, characters
 * outside the alphabet, and (unlike some lenient decoders) lowercase letters are normalized
 * because Google Authenticator exports secrets case-insensitively in practice.
 */
object Totp {

    enum class Algorithm(val hmac: String, val id: String) {
        SHA1("HmacSHA1", "SHA1"),
        SHA256("HmacSHA256", "SHA256"),
        SHA512("HmacSHA512", "SHA512");

        companion object {
            fun fromId(id: String?): Algorithm = when (id?.uppercase()) {
                "SHA256", "SHA-256" -> SHA256
                "SHA512", "SHA-512" -> SHA512
                else -> SHA1
            }
        }
    }

    const val DEFAULT_PERIOD_SECONDS: Int = 30
    const val DEFAULT_DIGITS: Int = 6

    private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    /**
     * Decodes an RFC 4648 Base32 string (padding optional, whitespace ignored, case-insensitive).
     * Returns the raw bytes; throws [IllegalArgumentException] on empty input or invalid chars.
     */
    fun base32Decode(encoded: String): ByteArray {
        val clean = encoded.filter { it != '=' && !it.isWhitespace() }.uppercase()
        require(clean.isNotEmpty()) { "Base32 secret is empty" }
        var bitBuffer = 0L
        var bitCount = 0
        val out = ByteArray(clean.length * 5 / 8 + 1)
        var outIndex = 0
        for (c in clean) {
            val value = BASE32_ALPHABET.indexOf(c)
            require(value >= 0) { "Invalid Base32 character: '$c'" }
            bitBuffer = (bitBuffer shl 5) or value.toLong()
            bitCount += 5
            if (bitCount >= 8) {
                bitCount -= 8
                out[outIndex++] = ((bitBuffer shr bitCount) and 0xFFL).toByte()
            }
        }
        return out.copyOf(outIndex)
    }

    /**
     * Generates the numeric TOTP code for [unixSeconds] using the secret bytes.
     * Mirrors RFC 4226 §5.3 dynamic truncation + RFC 6238 time stepping.
     */
    fun generate(
        secret: ByteArray,
        unixSeconds: Long,
        periodSeconds: Int = DEFAULT_PERIOD_SECONDS,
        digits: Int = DEFAULT_DIGITS,
        algorithm: Algorithm = Algorithm.SHA1
    ): String {
        require(periodSeconds > 0) { "period must be positive" }
        require(digits in 6..8) { "digits must be 6..8" }
        require(secret.isNotEmpty()) { "TOTP secret must not be empty" }
        val counter = unixSeconds / periodSeconds
        return hotp(secret, counter, digits, algorithm)
    }

    /** RFC 4226 HOTP (TOTP is HOTP over a time-derived counter). Exposed for tests. */
    fun hotp(
        secret: ByteArray,
        counter: Long,
        digits: Int = DEFAULT_DIGITS,
        algorithm: Algorithm = Algorithm.SHA1
    ): String {
        val mac = Mac.getInstance(algorithm.hmac)
        mac.init(SecretKeySpec(secret, "RAW"))
        // Counter as 8-byte big-endian.
        val input = ByteArray(8)
        var c = counter
        for (i in 7 downTo 0) {
            input[i] = (c and 0xFF).toByte()
            c = c shr 8
        }
        val hash = mac.doFinal(input)
        // Dynamic truncation: low 4 bits of the last byte select the offset.
        val offset = (hash[hash.size - 1].toInt() and 0x0F)
        val binary = ((hash[offset].toInt() and 0x7F) shl 24) or
            ((hash[offset + 1].toInt() and 0xFF) shl 16) or
            ((hash[offset + 2].toInt() and 0xFF) shl 8) or
            (hash[offset + 3].toInt() and 0xFF)
        val modulus = 10.pow(digits)
        val code = (binary.toLong() % modulus).toString()
        return code.padStart(digits, '0')
    }

    /** Seconds remaining in the current [periodSeconds] window at [unixSeconds]. */
    fun secondsRemaining(unixSeconds: Long, periodSeconds: Int = DEFAULT_PERIOD_SECONDS): Int =
        (periodSeconds - (unixSeconds % periodSeconds)).toInt()

    /**
     * Parses an otpauth://totp/... URI (Google Authenticator keychain format):
     * otpauth://totp/{label}?secret=BASE32&issuer=...&algorithm=SHA1&digits=6&period=30
     * Returns null for any structurally invalid URI (missing secret / wrong scheme).
     */
    fun parseOtpAuthUri(uri: String): OtpAuthConfig? {
        if (!uri.startsWith("otpauth://")) return null
        val withoutScheme = uri.removePrefix("otpauth://")
        val typeEnd = withoutScheme.indexOf('/')
        if (typeEnd <= 0) return null
        val type = withoutScheme.substring(0, typeEnd).lowercase()
        if (type != "totp") return null
        val rest = withoutScheme.substring(typeEnd + 1)
        val queryStart = rest.indexOf('?')
        if (queryStart < 0) return null
        val labelPart = rest.substring(0, queryStart)
        val decodedLabel = runCatching {
            java.net.URLDecoder.decode(labelPart, "UTF-8")
        }.getOrDefault(labelPart)
        // Label is "Issuer:account" or just "account".
        val colon = decodedLabel.indexOf(':')
        val parsedIssuerInLabel = if (colon > 0) decodedLabel.substring(0, colon).trim() else ""
        val account = if (colon > 0) decodedLabel.substring(colon + 1).trim() else decodedLabel.trim()

        val params = rest.substring(queryStart + 1)
            .split('&')
            .filter { it.isNotEmpty() }
            .associate {
                val idx = it.indexOf('=')
                if (idx <= 0) return null
                val key = it.substring(0, idx)
                val value = runCatching { java.net.URLDecoder.decode(it.substring(idx + 1), "UTF-8") }
                    .getOrDefault(it.substring(idx + 1))
                key.lowercase() to value
            } ?: return null

        val secretRaw = params["secret"] ?: return null
        val secret = runCatching { base32Decode(secretRaw) }.getOrNull()
        if (secret == null || secret.isEmpty()) return null

        val digits = params["digits"]?.toIntOrNull()?.takeIf { it in 6..8 } ?: DEFAULT_DIGITS
        val period = params["period"]?.toIntOrNull()?.takeIf { it > 0 } ?: DEFAULT_PERIOD_SECONDS
        val algorithm = Algorithm.fromId(params["algorithm"])
        val issuer = params["issuer"]?.takeIf { it.isNotBlank() } ?: parsedIssuerInLabel

        return OtpAuthConfig(
            label = account.ifBlank { issuer.ifBlank { "Token" } },
            issuer = issuer,
            secret = secret,
            algorithm = algorithm,
            digits = digits,
            periodSeconds = period
        )
    }

    /** A fully parsed otpauth:// config or a manually entered token. */
    data class OtpAuthConfig(
        val label: String,
        val issuer: String,
        val secret: ByteArray,
        val algorithm: Algorithm,
        val digits: Int,
        val periodSeconds: Int
    )

    private fun Int.pow(exp: Int): Long {
        var result = 1L
        repeat(exp) { result *= this }
        return result
    }
}
