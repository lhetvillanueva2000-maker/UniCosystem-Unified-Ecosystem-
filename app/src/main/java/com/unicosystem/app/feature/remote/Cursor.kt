package com.unicosystem.app.feature.remote

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.dpRaw
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.core.shizuku.Priv
import com.unicosystem.app.service.UniAccessibilityService
import org.json.JSONObject

/**
 * Touchpad host: a mouse pointer drawn over everything on this device. Another device sends
 * relative moves ("tp" events); taps and scrolls are injected at the pointer with Shizuku or the
 * accessibility service. Only the device that opened the session can move it.
 */
object Cursor {
    private var view: View? = null
    private var lp: WindowManager.LayoutParams? = null
    private var wm: WindowManager? = null
    @Volatile private var session: String? = null
    private var x = 0f
    private var y = 0f
    private var sw = 1080
    private var sh = 2340
    private var lastEvent = 0L

    fun start(ctx: Context, link: PeerLink): Remote.Result {
        if (!Perms.canOverlay(ctx)) return Remote.Result(Remote.UNAVAILABLE, "Allow 'Display over other apps' on ${com.unicosystem.app.core.Prefs.deviceName}")
        session = link.peerId
        Ui.post { show(ctx.applicationContext) }
        val tapOk = Priv.isReady || UniAccessibilityService.available
        return Remote.Result(Remote.OK, if (tapOk) "Touchpad ready" else "Cursor moves, but taps need accessibility or Shizuku there")
    }

    fun stop(peerId: String) {
        if (session != peerId) return
        session = null
        Ui.post { hide() }
    }

    private fun show(ctx: Context) {
        if (view != null) return
        val w = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val b = w.maximumWindowMetrics.bounds
        sw = b.width(); sh = b.height()
        x = sw / 2f; y = sh / 2f
        val v = Pointer(ctx)
        val size = (30f.dpRaw).toInt()
        val p = WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT)
        p.gravity = Gravity.TOP or Gravity.START
        p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        try { w.addView(v, p) } catch (_: Throwable) { return }
        view = v; lp = p; wm = w
        place()
        lastEvent = SystemClock.uptimeMillis()
        Ui.postDelayed(30_000) { idleCheck() }
    }

    private fun idleCheck() {
        if (view == null) return
        if (SystemClock.uptimeMillis() - lastEvent > 120_000) { session = null; hide(); return }
        Ui.postDelayed(30_000) { idleCheck() }
    }

    private fun hide() {
        val v = view ?: return
        try { wm?.removeView(v) } catch (_: Throwable) {}
        view = null
    }

    private fun place() {
        val p = lp ?: return
        p.x = x.toInt(); p.y = y.toInt()
        try { wm?.updateViewLayout(view, p) } catch (_: Throwable) {}
    }

    fun onEvent(ctx: Context, link: PeerLink, d: JSONObject) {
        if (link.peerId != session || view == null) return
        lastEvent = SystemClock.uptimeMillis()
        when (d.optString("a")) {
            "move" -> {
                // the sender gives dp-like units; scale to this screen with a little acceleration
                val dx = d.optDouble("dx").toFloat(); val dy = d.optDouble("dy").toFloat()
                val speed = (sw / 400f) * (1f + kotlin.math.min(2.5f, kotlin.math.hypot(dx, dy) / 18f))
                x = (x + dx * speed).coerceIn(0f, sw - 2f)
                y = (y + dy * speed).coerceIn(0f, sh - 2f)
                place()
            }
            "tap" -> tap(false)
            "long" -> tap(true)
            "scroll" -> {
                val dy = (d.optDouble("dy").toFloat() * sh / 600f).coerceIn(-sh * 0.6f, sh * 0.6f)
                val y2 = (y + dy).coerceIn(10f, sh - 10f)
                if (Priv.isReady) Priv.execAsync("input swipe ${x.toInt()} ${y.toInt()} ${x.toInt()} ${y2.toInt()} 180")
                else UniAccessibilityService.instance?.swipe(x, y, x, y2, 180)
            }
            "back" -> nav(AccessibilityService.GLOBAL_ACTION_BACK, KeyEvent.KEYCODE_BACK)
            "home" -> nav(AccessibilityService.GLOBAL_ACTION_HOME, KeyEvent.KEYCODE_HOME)
            "recents" -> nav(AccessibilityService.GLOBAL_ACTION_RECENTS, KeyEvent.KEYCODE_APP_SWITCH)
        }
        (view as? Pointer)?.pulse()
    }

    private fun nav(a11y: Int, key: Int) {
        if (!UniAccessibilityService.global(a11y) && Priv.isReady) Priv.key(key)
    }

    private fun tap(long: Boolean) {
        if (Priv.isReady) {
            val down = SystemClock.uptimeMillis()
            val ids = intArrayOf(0); val xs = floatArrayOf(x); val ys = floatArrayOf(y)
            if (Priv.touch(MotionEvent.ACTION_DOWN, ids, xs, ys, down)) {
                Ui.postDelayed(if (long) 650 else 45) { Priv.touch(MotionEvent.ACTION_UP, ids, xs, ys, down) }
                return
            }
        }
        UniAccessibilityService.instance?.tap(x, y, long)
    }

    private class Pointer(c: Context) : View(c) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f.dpRaw; color = 0xFF101830.toInt(); strokeJoin = Paint.Join.ROUND }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f.dpRaw; color = 0xFF6E8BFF.toInt() }
        private var pulseAt = 0L
        fun pulse() { pulseAt = SystemClock.uptimeMillis(); invalidate() }
        override fun onDraw(cv: Canvas) {
            val u = width / 24f
            val p = Path()
            p.moveTo(2f * u, 1.5f * u); p.lineTo(2f * u, 19f * u); p.lineTo(6.5f * u, 15f * u); p.lineTo(9.5f * u, 21.5f * u)
            p.lineTo(12.5f * u, 20f * u); p.lineTo(9.5f * u, 13.8f * u); p.lineTo(15.5f * u, 13.8f * u); p.close()
            cv.drawPath(p, fill); cv.drawPath(p, edge)
            val age = SystemClock.uptimeMillis() - pulseAt
            if (age < 250) { ring.alpha = (255 * (1f - age / 250f)).toInt(); cv.drawCircle(2f * u, 1.5f * u, 4f * u * (1f + age / 250f), ring); postInvalidateOnAnimation() }
        }
    }
}
