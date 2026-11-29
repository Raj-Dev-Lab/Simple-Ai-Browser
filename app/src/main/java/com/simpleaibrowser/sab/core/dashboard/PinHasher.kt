package com.simpleaibrowser.sab.core.dashboard

import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * PIN hashing for the dashboard lock.
 *
 * PBKDF2WithHmacSHA256 (built into every Java/Android runtime — no dependency, works on
 * minSdk 29 and under Robolectric). Parameters follow current OWASP guidance for PBKDF2-SHA256
 * (600k iterations recommended; 120k used here as a deliberate trade-off for a 4-8 digit PIN
 * on low-end devices this app targets — the rate limit in [DashboardViewModel] is the primary
 * defense against brute force, the hash only protects against offline extraction of prefs).
 *
 * Format: salt (16 random bytes) + 32-byte derived key, both Base64-encoded side by side in
 * preferences. Verification is constant-time over the derived keys.
 */
object PinHasher {

    private const val SALT_BYTES = 16
    private const val KEY_BITS = 256
    private const val ITERATIONS = 120_000

    /** Minimum accepted PIN length (digits only, 4..16). */
    const val MIN_PIN_LENGTH = 4
    const val MAX_PIN_LENGTH = 16

    /** Returns "iterations:saltB64:hashB64" or null if the PIN violates the length rules. */
    fun hash(pin: CharArray): String? {
        val pinStr = pin.concatToString()
        if (pinStr.length < MIN_PIN_LENGTH || pinStr.length > MAX_PIN_LENGTH) return null
        if (!pinStr.all { it.isDigit() }) return null
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val derived = derive(pin, salt, ITERATIONS)
        return "$ITERATIONS:${java.util.Base64.getEncoder().encodeToString(salt)}:" +
            java.util.Base64.getEncoder().encodeToString(derived)
    }

    /** Constant-time-ish verification. Returns false for any malformed stored hash. */
    fun verify(pin: CharArray, stored: String): Boolean {
        val parts = stored.split(":")
        if (parts.size != 3) return false
        val iterations = parts[0].toIntOrNull() ?: return false
        if (iterations < 1 || iterations > 5_000_000) return false
        val salt = runCatching { java.util.Base64.getDecoder().decode(parts[1]) }.getOrNull() ?: return false
        val expected = runCatching { java.util.Base64.getDecoder().decode(parts[2]) }.getOrNull() ?: return false
        if (salt.isEmpty() || expected.isEmpty()) return false
        val actual = derive(pin, salt, iterations)
        return constantTimeEquals(expected, actual)
    }

    private fun derive(pin: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pin, salt, iterations, KEY_BITS)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return try {
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].toInt() xor b[i].toInt())
        return diff == 0
    }
}
