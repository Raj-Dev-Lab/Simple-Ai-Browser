package com.example

import com.simpleaibrowser.sab.core.dashboard.PinHasher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** PIN hashing: PBKDF2-SHA256 roundtrip, salt uniqueness, tamper rejection. */
class PinHasherTest {

    @Test
    fun `hash and verify roundtrip`() {
        val stored = PinHasher.hash("482916".toCharArray())
        assertNotNull(stored)
        assertTrue(PinHasher.verify("482916".toCharArray(), stored!!))
        assertFalse(PinHasher.verify("482917".toCharArray(), stored))
        assertFalse(PinHasher.verify("48291".toCharArray(), stored))
    }

    @Test
    fun `same pin hashes differently (random salt)`() {
        val a = PinHasher.hash("1357".toCharArray())!!
        val b = PinHasher.hash("1357".toCharArray())!!
        assertTrue(a != b)
        // Both still verify the same PIN.
        assertTrue(PinHasher.verify("1357".toCharArray(), a))
        assertTrue(PinHasher.verify("1357".toCharArray(), b))
    }

    @Test
    fun `stored hash format carries iterations`() {
        val stored = PinHasher.hash("0000".toCharArray())!!
        val parts = stored.split(":")
        assertEquals(3, parts.size)
        assertEquals("120000", parts[0])
        assertTrue(parts[1].isNotBlank())
        assertTrue(parts[2].isNotBlank())
    }

    @Test
    fun `rejects pins violating the rules`() {
        assertNull(PinHasher.hash("123".toCharArray()))
        assertNull(PinHasher.hash("12345678901234567".toCharArray())) // 17 digits > max 16
        assertNull(PinHasher.hash("12a4".toCharArray()))
    }

    @Test
    fun `tampered or malformed stored hashes fail closed`() {
        assertFalse(PinHasher.verify("1234".toCharArray(), ""))
        assertFalse(PinHasher.verify("1234".toCharArray(), "garbage"))
        assertFalse(PinHasher.verify("1234".toCharArray(), "120000:xx:yy"))
        assertFalse(PinHasher.verify("1234".toCharArray(), "120000:notb64!:notb64!"))
        val stored = PinHasher.hash("9876".toCharArray())!!
        val flipped = stored.dropLast(2) + if (stored.last() == 'A') "B" else "A"
        assertFalse(PinHasher.verify("9876".toCharArray(), flipped))
    }
}
