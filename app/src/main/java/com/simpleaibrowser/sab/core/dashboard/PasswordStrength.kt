package com.simpleaibrowser.sab.core.dashboard

import kotlin.math.ln

/**
 * Lightweight password strength estimator (no external library). Produces a 0..4 score and a
 * human verdict, combining:
 *  - charset entropy: log2(alphabetSize ^ length)
 *  - penalties for common patterns (sequences, repeats, dictionary-ish words used alone)
 * The score is advisory UI guidance, not a security boundary.
 */
object PasswordStrength {

    data class Result(val score: Int, val label: String)

    private val COMMON_PATTERNS = listOf(
        "password", "passwort", "123456", "12345678", "qwerty", "azerty", "abc123",
        "letmein", "welcome", "admin", "iloveyou", "monkey", "dragon", "sunshine",
        "princess", "football", "baseball", "superman", "trustno1", "master"
    )

    fun evaluate(password: String): Result {
        if (password.isEmpty()) return Result(0, "Empty")
        var alphabetSize = 0
        if (password.any { it.isLowerCase() }) alphabetSize += 26
        if (password.any { it.isUpperCase() }) alphabetSize += 26
        if (password.any { it.isDigit() }) alphabetSize += 10
        if (password.any { !it.isLetterOrDigit() }) alphabetSize += 33
        if (alphabetSize == 0) alphabetSize = 26

        val entropyBits = password.length * (ln(alphabetSize.toDouble()) / ln(2.0))
        var score = when {
            entropyBits >= 90 -> 4
            entropyBits >= 60 -> 3
            entropyBits >= 40 -> 2
            entropyBits >= 25 -> 1
            else -> 0
        }

        val lower = password.lowercase()
        val penalized = COMMON_PATTERNS.any { pattern ->
            lower.contains(pattern) && lower.length <= pattern.length + 6
        }
        if (penalized) score = minOf(score, 1)

        if (hasRepeatedRun(password, 3)) score = minOf(score, 1)
        if (hasSequentialRun(password, 4)) score = minOf(score, 1)

        val label = when (score) {
            4 -> "Excellent"
            3 -> "Strong"
            2 -> "Fair"
            1 -> "Weak"
            else -> "Very weak"
        }
        return Result(score, label)
    }

    /** True when some character repeats [runLength] or more times consecutively ("aaa"). */
    private fun hasRepeatedRun(text: String, runLength: Int): Boolean {
        if (text.length < runLength) return false
        var run = 1
        for (i in 1 until text.length) {
            run = if (text[i] == text[i - 1]) run + 1 else 1
            if (run >= runLength) return true
        }
        return false
    }

    /** True when a strictly ascending or descending run of [runLength] exists ("1234", "dcba"). */
    private fun hasSequentialRun(text: String, runLength: Int): Boolean {
        if (text.length < runLength) return false
        var asc = 1
        var desc = 1
        for (i in 1 until text.length) {
            val delta = text[i] - text[i - 1]
            asc = if (delta == 1) asc + 1 else 1
            desc = if (delta == -1) desc + 1 else 1
            if (asc >= runLength || desc >= runLength) return true
        }
        return false
    }
}
