package com.unicosystem.app.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GateTest {
    @Before fun setUp() { Gate.log = {}; Gate.reset() }

    @Test fun refusesWhenTooManyHandshakesAreInFlight() {
        assertTrue(Gate.admit("10.0.0.2", Gate.MAX_PENDING - 1, 0L))
        assertFalse(Gate.admit("10.0.0.3", Gate.MAX_PENDING, 0L))
    }

    @Test fun oneAddressGetsAFewTriesAMinuteThenWaits() {
        var ok = 0
        for (i in 0 until 30) if (Gate.admit("10.0.0.9", 0, 1_000L + i)) ok++
        assertEquals(Gate.PER_ADDRESS_PER_MINUTE, ok)
        // still blocked a minute later (5 minute cool-down)...
        assertFalse(Gate.admit("10.0.0.9", 0, 120_000L))
        // ...but other addresses are fine, and it is let back in after the cool-down
        assertTrue(Gate.admit("10.0.0.10", 0, 120_000L))
        assertTrue(Gate.admit("10.0.0.9", 0, 1_100L + 5 * 60_000L))
    }

    @Test fun slowReconnectsAreNeverBlocked() {
        for (i in 0 until 100) assertTrue(Gate.admit("10.0.0.4", 0, i * 10_000L))
    }
}
