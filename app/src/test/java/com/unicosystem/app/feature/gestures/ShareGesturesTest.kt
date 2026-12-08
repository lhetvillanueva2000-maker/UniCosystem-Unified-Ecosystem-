package com.unicosystem.app.feature.gestures

import com.unicosystem.app.feature.gestures.ShareGestures.Mode
import com.unicosystem.app.feature.gestures.ShareGestures.Shape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareGesturesTest {
    private fun run(mode: Mode, arm: Boolean, vararg steps: Pair<Shape, Int>): List<String> {
        val out = ArrayList<String>()
        val m = ShareGestures(mode) { out.add(it) }
        var t = 1000L
        if (arm) m.arm(t)
        for ((shape, frames) in steps) repeat(frames) { t += 40; m.feed(shape, t) }
        return out
    }

    @Test fun nothingFiresBeforeArm() {
        assertTrue(run(Mode.GRAB, false, Shape.OPEN to 5, Shape.CLOSED to 5).isEmpty())
    }

    @Test fun openThenCloseGrabs() {
        val ev = run(Mode.GRAB, true, Shape.OPEN to 4, Shape.CLOSED to 4)
        assertEquals(listOf("OPEN", "GRAB"), ev)
    }

    @Test fun closedWithoutOpenDoesNotGrab() {
        assertEquals(listOf("NONE"), run(Mode.GRAB, true, Shape.CLOSED to 4))
    }

    @Test fun singleNoisyFrameIsIgnored() {
        assertEquals(listOf("OPEN"), run(Mode.SEND, true, Shape.OPEN to 4, Shape.CLOSED to 1, Shape.OPEN to 4))
    }

    @Test fun threePumpsThenOpenReleasesToQuickShare() {
        val ev = run(Mode.GRAB, true,
            Shape.OPEN to 4, Shape.CLOSED to 4,            // grab
            Shape.OPEN to 12, Shape.CLOSED to 4,           // pump 1
            Shape.OPEN to 12, Shape.CLOSED to 4,           // pump 2
            Shape.OPEN to 12, Shape.CLOSED to 4,           // pump 3
            Shape.OPEN to 20)                              // hold open > 600 ms
        assertEquals(listOf("OPEN", "GRAB", "PUMP:1", "PUMP:2", "PUMP:3", "RELEASE"), ev)
    }

    @Test fun catchIsFistThenOpen() {
        assertEquals(listOf("FIST", "CATCH"), run(Mode.CATCH, true, Shape.CLOSED to 4, Shape.OPEN to 4))
    }
}
