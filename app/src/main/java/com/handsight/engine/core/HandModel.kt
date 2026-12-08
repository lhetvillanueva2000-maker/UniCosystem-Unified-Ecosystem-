package com.handsight.engine.core

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** Mutable 3D point. Image landmarks are normalized display-space coordinates (0..1, mirrored for the front camera). */
class Pt(@JvmField var x: Float = 0f, @JvmField var y: Float = 0f, @JvmField var z: Float = 0f) {
    fun set(o: Pt): Pt { x = o.x; y = o.y; z = o.z; return this }
    fun set(x: Float, y: Float, z: Float): Pt { this.x = x; this.y = y; this.z = z; return this }
    fun copy() = Pt(x, y, z)
    override fun toString() = "Pt(%.3f, %.3f, %.3f)".format(x, y, z)
}

object HandTopology {
    /** MediaPipe 21-point hand skeleton. */
    @JvmField val CONNECTIONS: Array<IntArray> = arrayOf(
        intArrayOf(0, 1), intArrayOf(1, 2), intArrayOf(2, 3), intArrayOf(3, 4),
        intArrayOf(0, 5), intArrayOf(5, 6), intArrayOf(6, 7), intArrayOf(7, 8),
        intArrayOf(5, 9), intArrayOf(9, 10), intArrayOf(10, 11), intArrayOf(11, 12),
        intArrayOf(9, 13), intArrayOf(13, 14), intArrayOf(14, 15), intArrayOf(15, 16),
        intArrayOf(13, 17), intArrayOf(0, 17), intArrayOf(17, 18), intArrayOf(18, 19), intArrayOf(19, 20)
    )
    @JvmField val TIPS = intArrayOf(4, 8, 12, 16, 20)
    @JvmField val PALM = intArrayOf(0, 5, 9, 13, 17)
    /** Points that lie on skin (used for hand-priority exposure metering). */
    @JvmField val METER_POINTS = intArrayOf(0, 1, 2, 5, 9, 13, 17, 6, 10, 14)
    const val COUNT = 21
}

enum class Handedness { LEFT, RIGHT, UNKNOWN }

/** Static hand poses (continuous state). Order matters: it indexes the score array. */
enum class HandPose(val label: String, val emoji: String) {
    NONE("Tracking…", "🖐️"),
    OPEN("Open Palm", "✋"),
    FOUR("Four", "4️⃣"),
    FIST("Fist", "✊"),
    THUMBS_UP("Thumbs Up", "👍"),
    THUMBS_DOWN("Thumbs Down", "👎"),
    POINT("Point", "☝️"),
    L_SHAPE("L-Shape", "👆"),
    PEACE("Peace", "✌️"),
    THREE("Three", "3️⃣"),
    ROCK("Rock On", "🤘"),
    ILY("I Love You", "🤟"),
    SHAKA("Call Me", "🤙"),
    OK("OK", "👌"),
    PINCH("Pinch", "🤏");
}

/** One-shot motion gestures (events). */
enum class MotionGesture(val label: String, val emoji: String) {
    SWIPE_LEFT("Swipe Left", "⬅️"),
    SWIPE_RIGHT("Swipe Right", "➡️"),
    SWIPE_UP("Swipe Up", "⬆️"),
    SWIPE_DOWN("Swipe Down", "⬇️"),
    WAVE("Wave", "👋"),
    GRAB("Grab", "🫳"),
    RELEASE("Release", "🖐"),
    PINCH_TAP("Pinch Tap", "👆"),
    DOUBLE_PINCH("Double Pinch", "✨"),
    ZOOM_IN("Two-hand Zoom In", "🔎"),
    ZOOM_OUT("Two-hand Zoom Out", "🔍");
}

/** Crop of display space fed to the detector (smart zoom / rescue search). Square in normalized units. */
data class Crop(@JvmField var x: Float = 0f, @JvmField var y: Float = 0f, @JvmField var s: Float = 1f) {
    fun set(o: Crop): Crop { x = o.x; y = o.y; s = o.s; return this }
    companion object { val FULL get() = Crop(0f, 0f, 1f) }
}

internal object M {
    fun clamp(v: Float, a: Float, b: Float) = if (v < a) a else if (v > b) b else v
    fun clamp(v: Double, a: Double, b: Double) = if (v < a) a else if (v > b) b else v
    fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    fun ramp(v: Float, a: Float, b: Float) = clamp((v - a) / (b - a), 0f, 1f)
    /** frame-rate independent smoothing factor for time constant tc (seconds) */
    fun expK(dt: Double, tc: Double): Float = (1.0 - exp(-dt / max(1e-4, tc))).toFloat()
    fun min3(a: Float, b: Float, c: Float) = min(a, min(b, c))
    fun max3(a: Float, b: Float, c: Float) = max(a, max(b, c))
}
