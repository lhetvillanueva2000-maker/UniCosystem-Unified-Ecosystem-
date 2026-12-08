package com.unicosystem.app.feature.gestures

import android.content.Context
import android.os.SystemClock
import android.view.View

/**
 * The live camera used by the share and catch screens: a [HandTracker] with its picture, feeding a
 * [ShareGestures] state machine. Events arrive on the main thread.
 */
class HandCam(ctx: Context, mode: ShareGestures.Mode, onEvent: (String) -> Unit) {
    private val tracker = HandTracker(ctx, HandTracker.Use.SHARE, withView = true)
    private val machine = ShareGestures(mode, onEvent)
    private var stopped = false

    val view: View get() = tracker.view!!

    init {
        tracker.onHands = { hands -> if (!stopped) machine.feed(HandTracker.shapeOf(hands), SystemClock.uptimeMillis()) }
        tracker.start()
    }

    /** Ends the warm-up: from now on the hand drives the events. */
    fun arm() = machine.arm(SystemClock.uptimeMillis())

    /** Back to the first step (open your hand…). */
    fun reset() = machine.reset()

    /** No more events; the camera goes off. */
    fun stop() { stopped = true; tracker.stop() }

    fun release() { stopped = true; tracker.release() }
}
