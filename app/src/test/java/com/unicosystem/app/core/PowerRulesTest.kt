package com.unicosystem.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerRulesTest {
    private val gb = 1_073_741_824L

    @Test fun oldPhones() {
        assertTrue(PowerRules.isOldPhone(true, 8 * gb, 8))
        assertTrue(PowerRules.isOldPhone(false, 3 * gb, 8))
        assertTrue(PowerRules.isOldPhone(false, 6 * gb, 4))
        assertFalse(PowerRules.isOldPhone(false, 6 * gb, 8))
        assertFalse(PowerRules.isOldPhone(false, 0, 0)) // unknown is not "old"
    }

    @Test fun modes() {
        // Automatic
        assertFalse(PowerRules.saver(PowerRules.AUTO, false, false, 80, false))
        assertTrue(PowerRules.saver(PowerRules.AUTO, true, false, 80, true))
        assertTrue(PowerRules.saver(PowerRules.AUTO, false, true, 80, true))
        assertTrue(PowerRules.saver(PowerRules.AUTO, false, false, 20, false))
        assertFalse(PowerRules.saver(PowerRules.AUTO, false, false, 20, true))
        // the user's choice wins
        assertFalse(PowerRules.saver(PowerRules.FULL, true, true, 5, false))
        assertTrue(PowerRules.saver(PowerRules.SAVER, false, false, 100, true))
    }

    @Test fun pacing() {
        assertEquals(1, PowerRules.beaconEvery(false, true, true))
        assertEquals(2, PowerRules.beaconEvery(true, false, false))
        assertEquals(10, PowerRules.beaconEvery(false, false, false))
        assertEquals(20, PowerRules.beaconEvery(false, true, false))
        assertTrue(PowerRules.stateEvery(false, false) > PowerRules.stateEvery(true, false))
        // keep-alives must stay well inside the 20 s read timeout on the other side
        assertTrue(PowerRules.pingEvery(false) * 2 < 20)
    }
}
