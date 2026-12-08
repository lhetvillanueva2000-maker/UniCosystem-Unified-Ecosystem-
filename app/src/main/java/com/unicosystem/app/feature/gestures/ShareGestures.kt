package com.unicosystem.app.feature.gestures

/**
 * The grab / send / catch hand flows used when sharing, as a plain state machine.
 * It is fed one coarse hand shape per tracking result and emits the same short event strings the
 * share and catch screens have always understood:
 *
 *  - GRAB mode: "OPEN", "NONE", "GRAB", "PUMP:n", "RELEASE"
 *  - SEND mode: "OPEN", "NONE", "CLOSED"
 *  - CATCH mode: "FIST", "OPEN", "CATCH"
 *
 * No Android imports, so it is unit-tested on the JVM.
 */
class ShareGestures(private val mode: Mode, private val emit: (String) -> Unit) {

    enum class Mode { GRAB, SEND, CATCH }
    enum class Shape { OPEN, CLOSED, NONE }

    /** True until [arm] is called: shapes are tracked (the camera warms up) but nothing fires. */
    var hold = true
        private set

    private var shown = Shape.NONE
    private var candidate = Shape.NONE
    private var candCount = 0

    private var armed = false
    private var armedAt = 0L
    private var grabbed = false
    private var released = false
    private var pumps = 0
    private var lastPump = 0L
    private var openSince = 0L
    private var fistAt = 0L

    fun arm(now: Long) {
        if (!hold) return
        hold = false
        // React straight away to whatever the hand is already doing.
        if (shown != Shape.NONE) step(shown, now)
    }

    fun reset() {
        grabbed = false; released = false; pumps = 0; armed = false; fistAt = 0; openSince = 0
    }

    /** One tracking result. [now] is in milliseconds. */
    fun feed(shape: Shape, now: Long) {
        if (shape == candidate) candCount++ else { candidate = shape; candCount = 1 }
        if (hold) { if (candCount >= STABLE) shown = candidate; return }

        if (mode == Mode.GRAB && grabbed && !released && shown == Shape.OPEN && openSince != 0L) {
            if (pumps >= 3 && now - openSince > 600) {
                released = true; grabbed = false
                emit("RELEASE")
            } else if (pumps in 1..2 && now - openSince > 1600) {
                pumps = 0
                emit("PUMP:0")
            }
        }
        if (candCount >= STABLE && candidate != shown) {
            shown = candidate
            step(shown, now)
        }
    }

    private fun step(st: Shape, now: Long) {
        when (mode) {
            Mode.GRAB -> grabStep(st, now)
            Mode.CATCH -> catchStep(st, now)
            Mode.SEND -> sendStep(st, now)
        }
    }

    private fun sendStep(st: Shape, now: Long) {
        when (st) {
            Shape.OPEN -> { armed = true; armedAt = now; emit("OPEN") }
            Shape.CLOSED -> if (armed && now - armedAt < ARM_WINDOW_MS) { armed = false; emit("CLOSED") } else emit("NONE")
            Shape.NONE -> { if (armed && now - armedAt > ARM_WINDOW_MS) armed = false; emit("NONE") }
        }
    }

    private fun grabStep(st: Shape, now: Long) {
        if (released) return
        if (!grabbed) {
            when (st) {
                Shape.OPEN -> { armed = true; armedAt = now; emit("OPEN") }
                Shape.CLOSED -> if (armed && now - armedAt < ARM_WINDOW_MS) {
                    grabbed = true; armed = false; pumps = 0; lastPump = now
                    emit("GRAB")
                } else emit("NONE")
                Shape.NONE -> emit("NONE")
            }
            return
        }
        when (st) {
            Shape.CLOSED -> { openSince = 0; addPump(now) }
            Shape.OPEN -> openSince = now
            Shape.NONE -> openSince = 0
        }
    }

    private fun addPump(now: Long) {
        if (now - lastPump > 6000) pumps = 0
        if (now - lastPump < 350) return
        lastPump = now; pumps++
        emit("PUMP:$pumps")
    }

    private fun catchStep(st: Shape, now: Long) {
        when (st) {
            Shape.CLOSED -> { fistAt = now; emit("FIST") }
            Shape.OPEN -> if (fistAt != 0L && now - fistAt < 5000) { fistAt = 0; emit("CATCH") } else emit("OPEN")
            Shape.NONE -> {}
        }
    }

    companion object {
        /** Consistent results needed before a change of shape counts (noise guard). */
        const val STABLE = 2
        const val ARM_WINDOW_MS = 8000L
    }
}
