package com.unicosystem.app.core.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

class PairCodesTest {
    @Test
    fun codesHaveEveryKindOfCharacter() {
        val r = SecureRandom()
        val seen = HashSet<String>()
        repeat(300) {
            val c = PairCodes.newCode(r)
            assertEquals(7, c.length)
            assertTrue(c.any { it.isUpperCase() })
            assertTrue(c.any { it.isLowerCase() })
            assertTrue(c.any { it.isDigit() })
            assertTrue(c.any { !it.isLetterOrDigit() })
            assertTrue(PairCodes.looksLikeCode(c))
            // no characters that are easy to mix up
            assertFalse(c.any { it in "0O1lI" })
            seen.add(c)
        }
        assertTrue("codes repeat too often", seen.size > 295)
    }

    @Test
    fun proofOnlyMatchesTheSameCodeHostAndSession() {
        val t1 = ByteArray(32) { it.toByte() }
        val t2 = ByteArray(32) { (it + 1).toByte() }
        val k = PairCodes.key("Hb4#kP9", "host-a")
        assertArrayEquals(k, PairCodes.key("Hb4#kP9", "host-a"))
        val p = PairCodes.joinerProof(k, t1)
        assertArrayEquals(p, PairCodes.joinerProof(PairCodes.key("Hb4#kP9", "host-a"), t1))
        // other session (a device in the middle), other code, other host, wrong case
        assertFalse(p.contentEquals(PairCodes.joinerProof(k, t2)))
        assertFalse(p.contentEquals(PairCodes.joinerProof(PairCodes.key("Hb4#kP8", "host-a"), t1)))
        assertFalse(p.contentEquals(PairCodes.joinerProof(PairCodes.key("Hb4#kP9", "host-b"), t1)))
        assertFalse(p.contentEquals(PairCodes.joinerProof(PairCodes.key("hb4#kP9", "host-a"), t1)))
        // host and joiner proofs differ, so one can't be replayed as the other
        assertFalse(p.contentEquals(PairCodes.hostProof(k, t1)))
    }

    @Test
    fun qrRoundTrip() {
        val q = PairCodes.parseQr("UNIPAIR2|id-123|Galaxy Tab|abcdefghijklmnopqrstuvwx|192.168.1.5,10.0.0.2|47820")
        assertNotNull(q)
        assertEquals("id-123", q!!.id)
        assertEquals("Galaxy Tab", q.name)
        assertEquals(listOf("192.168.1.5", "10.0.0.2"), q.ips)
        assertEquals(47820, q.port)
        assertNull(PairCodes.parseQr("https://example.com"))
        assertNull(PairCodes.parseQr("UNIPAIR2|id|name|short|1.2.3.4|47820"))
    }
}
