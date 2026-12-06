package com.unicosystem.app.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.unicosystem.app.core.Diag

/**
 * Tier-2 input path: used for remote control, air gestures and the lock-screen helpers when
 * Shizuku is not running. It only performs gestures / global actions, it never reads screen content.
 */
class UniAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
        Diag.log("a11y", "connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun screenSize(): IntArray {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val b = wm.currentWindowMetrics.bounds
        return intArrayOf(b.width(), b.height())
    }

    /** Plays a stroke through the given absolute pixel points over [durationMs]. */
    fun stroke(points: List<FloatArray>, durationMs: Long): Boolean {
        if (points.isEmpty()) return false
        val p = Path()
        p.moveTo(points[0][0], points[0][1])
        if (points.size == 1) p.lineTo(points[0][0] + 0.5f, points[0][1] + 0.5f)
        else for (i in 1 until points.size) p.lineTo(points[i][0], points[i][1])
        return try {
            val g = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(p, 0, durationMs.coerceIn(20, 3000)))
                .build()
            dispatchGesture(g, null, null)
        } catch (t: Throwable) {
            false
        }
    }

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long = 260): Boolean =
        stroke(listOf(floatArrayOf(x1, y1), floatArrayOf(x2, y2)), ms)

    fun scroll(up: Boolean): Boolean {
        val s = screenSize()
        val x = s[0] / 2f
        return if (up) swipe(x, s[1] * 0.35f, x, s[1] * 0.70f, 220) else swipe(x, s[1] * 0.70f, x, s[1] * 0.35f, 220)
    }

    fun pageSwipe(left: Boolean): Boolean {
        val s = screenSize()
        val y = s[1] / 2f
        return if (left) swipe(s[0] * 0.80f, y, s[0] * 0.20f, y, 220) else swipe(s[0] * 0.20f, y, s[0] * 0.80f, y, 220)
    }

    companion object {
        @Volatile var instance: UniAccessibilityService? = null
        val available: Boolean get() = instance != null

        fun global(action: Int): Boolean = instance?.performGlobalAction(action) ?: false
    }
}
