package com.unicosystem.app.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.unicosystem.app.core.Diag

/**
 * Tier-2 input path: used for remote control, air gestures, the remote keyboard, remote
 * screenshots and the island's "scroll to top". It performs gestures / global actions, reads only
 * the focused text box (to type into it) and scrollable containers (to scroll them), and never
 * stores or sends screen content anywhere except a screenshot that the user asked for.
 */
class UniAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
        Diag.log("a11y", "connected")
        for (l in listeners) try { l() } catch (_: Throwable) {}
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val t = event?.eventType ?: return
        if (t == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || t == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            shadeHandler.removeCallbacks(shadeCheck)
            shadeHandler.postDelayed(shadeCheck, 120)
        }
    }

    // ---- island: hide while the notification shade is down ---------------------------------

    private val shadeHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val shadeCheck = Runnable { com.unicosystem.app.feature.island.IslandController.setShadeOpen(shadeOpen()) }

    /** True while System UI shows the pulled-down notification shade / quick settings. */
    private fun shadeOpen(): Boolean = try {
        val screenH = resources.displayMetrics.heightPixels
        val r = android.graphics.Rect()
        windows.any { w ->
            if (w.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM) return@any false
            w.getBoundsInScreen(r)
            val title = w.title?.toString()?.lowercase() ?: ""
            r.height() > screenH * 0.3f && (title.contains("shade") || title.contains("quick settings") || title.contains("notification"))
        }
    } catch (_: Throwable) { false }
    override fun onInterrupt() {}

    override fun onDestroy() {
        shadeHandler.removeCallbacksAndMessages(null)
        com.unicosystem.app.feature.island.IslandController.setShadeOpen(false)
        if (instance === this) instance = null
        for (l in listeners) try { l() } catch (_: Throwable) {}
        super.onDestroy()
    }

    // ---- v2 helpers -------------------------------------------------------------------------

    fun tap(x: Float, y: Float, long: Boolean = false): Boolean = stroke(listOf(floatArrayOf(x, y)), if (long) 650 else 40)

    /** The text box that has keyboard focus, if any. */
    private fun focusedInput(): android.view.accessibility.AccessibilityNodeInfo? = try {
        findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
    } catch (_: Throwable) { null }

    /** Appends [text] to the focused text box. */
    fun typeText(text: String): Boolean {
        val n = focusedInput() ?: return false
        val cur = if (n.isShowingHintText) "" else (n.text?.toString() ?: "")
        return setText(n, cur + text)
    }

    fun backspace(): Boolean {
        val n = focusedInput() ?: return false
        val cur = if (n.isShowingHintText) "" else (n.text?.toString() ?: "")
        if (cur.isEmpty()) return true
        return setText(n, cur.substring(0, cur.offsetByCodePoints(cur.length, -1)))
    }

    fun imeEnter(): Boolean {
        val n = focusedInput() ?: return false
        return n.performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    private fun setText(n: android.view.accessibility.AccessibilityNodeInfo, t: String): Boolean {
        val b = android.os.Bundle()
        b.putCharSequence(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, t)
        val ok = n.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT, b)
        val sel = android.os.Bundle()
        sel.putInt(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, t.length)
        sel.putInt(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, t.length)
        n.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
        return ok
    }

    /** Captures the screen (Android 11+). [done] gets null on failure. Runs on the main thread. */
    fun takeShot(done: (android.graphics.Bitmap?) -> Unit) {
        try {
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(r: ScreenshotResult) {
                    val hb = r.hardwareBuffer
                    val bmp = try { android.graphics.Bitmap.wrapHardwareBuffer(hb, r.colorSpace)?.copy(android.graphics.Bitmap.Config.ARGB_8888, false) } catch (_: Throwable) { null }
                    hb.close()
                    done(bmp)
                }
                override fun onFailure(code: Int) { Diag.log("a11y", "screenshot failed $code"); done(null) }
            })
        } catch (t: Throwable) { Diag.err("a11y", "screenshot", t); done(null) }
    }

    /**
     * Scrolls the app in front back to its top: scrolls every scrollable container backwards a
     * few times, then falls back to a few fast downward swipes.
     */
    fun scrollToTop(): Boolean {
        var did = false
        try {
            val root = rootInActiveWindow
            if (root != null) {
                val stack = ArrayDeque<android.view.accessibility.AccessibilityNodeInfo>()
                stack.add(root)
                var visited = 0
                while (stack.isNotEmpty() && visited < 400) {
                    val n = stack.removeFirst(); visited++
                    if (n.isScrollable && n.isVisibleToUser) {
                        repeat(12) { if (n.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) did = true }
                    }
                    for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it) }
                }
            }
        } catch (_: Throwable) {}
        if (!did) {
            val s = screenSize()
            val x = s[0] / 2f
            val h = android.os.Handler(mainLooper)
            for (i in 0 until 4) h.postDelayed({ swipe(x, s[1] * 0.25f, x, s[1] * 0.90f, 120) }, i * 170L)
            did = true
        }
        return did
    }

    fun screenSize(): IntArray {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val b = wm.currentWindowMetrics.bounds
        return intArrayOf(b.width(), b.height())
    }

    /** Plays a stroke through the given absolute pixel points over [durationMs]. */
    fun stroke(points: List<FloatArray>, durationMs: Long, maxMs: Long = 3000L): Boolean {
        if (points.isEmpty()) return false
        val p = Path()
        p.moveTo(points[0][0], points[0][1])
        if (points.size == 1) p.lineTo(points[0][0] + 0.5f, points[0][1] + 0.5f)
        else for (i in 1 until points.size) p.lineTo(points[i][0], points[i][1])
        return try {
            val g = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(p, 0, durationMs.coerceIn(20L, maxMs.coerceAtMost(GestureDescription.getMaxGestureDuration()))))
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
        /** Called when the service connects or goes away (the island switches window type). */
        val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

        fun global(action: Int): Boolean = instance?.performGlobalAction(action) ?: false
    }
}
