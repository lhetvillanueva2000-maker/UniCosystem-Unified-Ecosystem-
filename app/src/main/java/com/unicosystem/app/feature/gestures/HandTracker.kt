package com.unicosystem.app.feature.gestures

import android.content.Context
import android.os.PowerManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.handsight.engine.HandSightEngine
import com.handsight.engine.core.AiDelegate
import com.handsight.engine.core.FitMode
import com.handsight.engine.core.GestureEvent
import com.handsight.engine.core.HandPose
import com.handsight.engine.core.HandSightConfig
import com.handsight.engine.core.HandSightListener
import com.handsight.engine.core.HandState
import com.handsight.engine.core.MotionGesture
import com.handsight.engine.core.QualityMode
import com.handsight.engine.ui.HandSightView
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Prefs

/**
 * The app's single doorway to the HandSight hand-tracking engine. It picks battery-aware settings for
 * where the camera is used, owns the camera lifecycle (the share screens and the gesture service are
 * not androidx lifecycle owners) and turns the engine's callbacks into simple lambdas.
 *
 * All callbacks arrive on the main thread.
 */
class HandTracker(ctx: Context, use: Use, withView: Boolean) : HandSightListener {

    enum class Use { SHARE, OFFSCREEN }

    private val app = ctx.applicationContext
    private val life = ManualLifecycle()
    val engine = HandSightEngine(app, configFor(app, use))
    /** The camera picture with the hand skeleton, when one was asked for. */
    val view: HandSightView? = if (withView) HandSightView(ctx) else null

    var onHands: ((List<HandState>) -> Unit)? = null
    var onMotion: ((MotionGesture, HandState?) -> Unit)? = null
    var onPose: ((HandState, HandPose) -> Unit)? = null

    private var running = false
    private var released = false
    @Volatile private var lastHands: List<HandState> = emptyList()

    init {
        engine.listener = this
        view?.let { engine.attachView(it) }
    }

    fun start() {
        if (running || released) return
        running = true
        life.resume()
        try { engine.start(life) } catch (t: Throwable) { Diag.err("air", "hand tracking start", t); running = false }
    }

    /** Turns the camera off; [start] turns it on again. */
    fun stop() {
        if (!running) return
        running = false
        runCatching { engine.stop() }
    }

    /** Frees the camera, GPU and AI thread for good. */
    fun release() {
        if (released) return
        released = true
        running = false
        engine.listener = null
        runCatching { engine.detachView() }
        runCatching { engine.release() }
        life.destroy()
    }

    override fun onHands(hands: List<HandState>) {
        lastHands = hands
        onHands?.invoke(hands)
    }

    override fun onGesture(event: GestureEvent) {
        val h = event.handId?.let { id -> lastHands.firstOrNull { it.id == id } }
        onMotion?.invoke(event.gesture, h)
    }

    override fun onPoseChanged(hand: HandState, previous: HandPose) { onPose?.invoke(hand, previous) }

    override fun onMessage(message: String, isError: Boolean) {
        if (isError) Diag.log("air", "hand tracking: $message")
    }

    companion object {
        /** Coarse hand shape for the share flows: the steadiest hand that is really seen (not predicted). */
        fun shapeOf(hands: List<HandState>): ShareGestures.Shape {
            val h = hands.filter { !it.predicted }.maxByOrNull { it.poseConfidence } ?: return ShareGestures.Shape.NONE
            return when (h.pose) {
                HandPose.OPEN, HandPose.FOUR -> ShareGestures.Shape.OPEN
                HandPose.FIST -> ShareGestures.Shape.CLOSED
                else -> ShareGestures.Shape.NONE
            }
        }

        /**
         * Settings per use. The share screens get a sharp picture for a few seconds; the background
         * service watches with one hand, a small frame and a low frame rate, and drops further when the
         * phone is in battery saver.
         */
        fun configFor(ctx: Context, use: Use): HandSightConfig {
            val c = HandSightConfig()
            // Android's battery saver, or UniCosystem's Saver (older phones, low battery: see Power)
            val saver = (ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true || com.unicosystem.app.core.Power.saver
            // 0 Balanced, 1 Fastest, 2 Battery saver (the existing Gestures setting)
            val speed = Prefs.int("air_latency", 0)
            c.fit = FitMode.COVER
            c.showLabels = false
            when (use) {
                Use.SHARE -> {
                    c.numHands = 1
                    c.resolution = if (speed == 2 || saver) 640 else 1280
                    c.targetFps = if (speed == 1 && !saver) 60 else 30
                    c.quality = if (speed == 2 || saver) QualityMode.SPEED else QualityMode.AUTO
                }
                Use.OFFSCREEN -> {
                    c.numHands = 1
                    c.resolution = 640
                    c.targetFps = when { saver || speed == 2 -> 15; speed == 1 -> 30; else -> 24 }
                    c.quality = QualityMode.SPEED
                    c.denoiseView = false
                    c.showSkeleton = false
                    c.backgroundTame = 0f
                    // the zoomed search tiles cost extra inferences while no hand is in view
                    c.rescueSearch = !(saver || speed == 2)
                    c.smartZoom = !(saver || speed == 2)
                }
            }
            if (Prefs.bool("air_cpu_only", false)) c.aiDelegate = AiDelegate.CPU
            return c
        }
    }
}

/** A lifecycle the camera can follow, driven by hand. */
class ManualLifecycle : LifecycleOwner {
    private val reg = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = reg

    fun resume() {
        if (reg.currentState == Lifecycle.State.DESTROYED) return
        reg.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        // a registry can't step down from INITIALIZED
        if (reg.currentState == Lifecycle.State.INITIALIZED || reg.currentState == Lifecycle.State.DESTROYED) return
        reg.currentState = Lifecycle.State.DESTROYED
    }
}
