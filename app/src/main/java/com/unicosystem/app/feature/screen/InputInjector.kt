package com.unicosystem.app.feature.screen

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.net.PacketReader
import com.unicosystem.app.core.shizuku.Priv
import com.unicosystem.app.service.UniAccessibilityService

/**
 * Host side of "control the screen from the tablet".
 *
 * Tier 1 (Shizuku): real multi-touch MotionEvents are injected -> live dragging, pinch, 120 Hz.
 * Tier 2 (Accessibility): single finger strokes are replayed when the finger lifts (taps, swipes, scrolls).
 */
object InputInjector {
    const val KIND_TOUCH = 0
    const val KIND_NAV = 1

    const val NAV_BACK = 1
    const val NAV_HOME = 2
    const val NAV_RECENTS = 3
    const val NAV_NOTIFICATIONS = 4

    private var downTime = 0L
    private var strokeStart = 0L
    private val stroke = ArrayList<FloatArray>()
    private var lastMoveMs = 0L

    fun handle(ctx: Context, body: ByteArray) {
        val r = PacketReader(body)
        when (r.byte()) {
            KIND_TOUCH -> touch(ctx, r)
            KIND_NAV -> nav(ctx, r.byte())
        }
    }

    private fun realSize(ctx: Context): IntArray {
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val b = wm.maximumWindowMetrics.bounds
        return intArrayOf(b.width(), b.height())
    }

    private fun touch(ctx: Context, r: PacketReader) {
        val action = r.int()
        val n = r.byte()
        val ids = IntArray(n)
        val xs = FloatArray(n)
        val ys = FloatArray(n)
        val s = realSize(ctx)
        for (i in 0 until n) {
            ids[i] = r.byte()
            xs[i] = (r.float() * s[0]).coerceIn(0f, s[0] - 1f)
            ys[i] = (r.float() * s[1]).coerceIn(0f, s[1] - 1f)
        }
        val masked = action and MotionEvent.ACTION_MASK
        if (masked == MotionEvent.ACTION_DOWN) downTime = android.os.SystemClock.uptimeMillis()

        if (Priv.isReady) {
            if (Priv.touch(action, ids, xs, ys, downTime)) return
        }
        accessibilityFallback(masked, xs, ys)
    }

    private fun accessibilityFallback(masked: Int, xs: FloatArray, ys: FloatArray) {
        val svc = UniAccessibilityService.instance ?: return
        if (xs.isEmpty()) return
        val now = System.currentTimeMillis()
        when (masked) {
            MotionEvent.ACTION_DOWN -> {
                stroke.clear(); stroke.add(floatArrayOf(xs[0], ys[0])); strokeStart = now; lastMoveMs = now
            }
            MotionEvent.ACTION_MOVE -> {
                if (now - lastMoveMs >= 16 && stroke.size < 120) { stroke.add(floatArrayOf(xs[0], ys[0])); lastMoveMs = now }
            }
            MotionEvent.ACTION_UP -> {
                stroke.add(floatArrayOf(xs[0], ys[0]))
                val dur = (now - strokeStart).coerceIn(40, 1500)
                if (!svc.stroke(ArrayList(stroke), dur)) Diag.log("input", "gesture dispatch refused")
                stroke.clear()
            }
            MotionEvent.ACTION_CANCEL -> stroke.clear()
        }
    }

    private fun nav(ctx: Context, which: Int) {
        val (keyCode, global) = when (which) {
            NAV_BACK -> KeyEvent.KEYCODE_BACK to AccessibilityService.GLOBAL_ACTION_BACK
            NAV_HOME -> KeyEvent.KEYCODE_HOME to AccessibilityService.GLOBAL_ACTION_HOME
            NAV_RECENTS -> KeyEvent.KEYCODE_APP_SWITCH to AccessibilityService.GLOBAL_ACTION_RECENTS
            NAV_NOTIFICATIONS -> -1 to AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            else -> return
        }
        if (keyCode > 0 && Priv.isReady && Priv.key(keyCode)) return
        UniAccessibilityService.global(global)
    }
}
