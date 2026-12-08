package com.unicosystem.app

import com.unicosystem.app.feature.shortcuts.UsageScores
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageScoresTest {
    private val day = 24 * 3600_000L

    @Test fun mostUsedComesFirst() {
        val u = UsageScores()
        repeat(5) { u.bump("b:lock", 1000L + it) }
        repeat(2) { u.bump("a:grab", 1000L + it) }
        u.bump("s:ring@tab", 1000L)
        assertEquals(listOf("b:lock", "a:grab", "s:ring@tab"), u.top(8, 2000L))
    }

    @Test fun oldUseFades() {
        val u = UsageScores()
        repeat(4) { u.bump("old", 0L) }          // 4 uses, three weeks ago
        repeat(2) { u.bump("new", 21 * day) }    // 2 uses today
        assertEquals("new", u.top(1, 21 * day).first())
        assertEquals(0.5, u.score("old", 21 * day), 0.01)
    }

    @Test fun survivesSavingAndSkipsRemovedItems() {
        val u = UsageScores()
        u.bump("c:x", 5L); u.bump("c:x", 6L); u.bump("c:gone", 7L)
        val back = UsageScores.parse(u.serialize())
        assertTrue(back.score("c:x", 6L) > 1.9)
        assertEquals(listOf("c:x"), back.top(8, 10L) { it != "c:gone" })
    }
}
