package com.unicosystem.app.feature.udf

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.sp
import com.unicosystem.app.ui.kit.Icons
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.Theme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Look names (index = value stored in settings). */
val FP_STYLES = listOf("Classic", "Orbit", "Pulse", "Dots", "Minimal", "Neon")
val FP_ANIMS = listOf("Ripple", "Scan line", "Glow pulse", "Spin", "Burst")

/**
 * The on-screen fingerprint target. States:
 *  IDLE (breathing), SCAN (finger down, animation of choice), OK (unlock sweep + check), FAIL (shake, red).
 * [locked] dims it and means "face scan has not unlocked the phone yet".
 */
class FingerprintView(ctx: Context) : View(ctx), Choreographer.FrameCallback {
    enum class State { IDLE, SCAN, OK, FAIL }

    var style = 0
        set(v) { field = v; invalidate() }
    var anim = 0
    var color = Theme.accent
        set(v) { field = v; invalidate() }
    var locked = false
        set(v) { field = v; invalidate() }
    var breathing = true
        set(v) { field = v; kick() }
    var fpsCap = 40
    var opacity = 1f
        set(v) { field = v; invalidate() }
    var haptics = true
    var message: String? = null

    var onTap: (() -> Unit)? = null
    var onFingerDown: (() -> Unit)? = null
    var onFingerUp: (() -> Unit)? = null

    private var state = State.IDLE
    private var t0 = SystemClock.uptimeMillis()
    private var running = false
    private var lastDraw = 0L
    private val p = Icons.paint(Theme.WHITE, 2f.dp)
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 12f.sp; typeface = Theme.medium }
    private val rect = RectF()

    private fun elapsed(): Float = (SystemClock.uptimeMillis() - t0) / 1000f

    fun setState(s: State) {
        state = s
        t0 = SystemClock.uptimeMillis()
        kick()
    }

    fun playOk() { setState(State.OK); if (haptics) performHapticFeedback(HapticFeedbackConstants.CONFIRM) }
    fun playFail(msg: String?) {
        message = msg
        setState(State.FAIL)
        if (haptics) performHapticFeedback(HapticFeedbackConstants.REJECT)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); kick() }
    override fun onDetachedFromWindow() { running = false; Choreographer.getInstance().removeFrameCallback(this); super.onDetachedFromWindow() }

    private fun kick() {
        if (running || !isAttachedToWindow) return
        running = true
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun doFrame(ns: Long) {
        if (!running) return
        val now = SystemClock.uptimeMillis()
        val minGap = 1000L / fpsCap.coerceIn(5, 120)
        if (now - lastDraw >= minGap - 2) { lastDraw = now; invalidate() }
        val e = elapsed()
        val idleStatic = state == State.IDLE && !breathing
        val finished = (state == State.OK && e > 1.4f) || (state == State.FAIL && e > 1.6f)
        if (finished) { state = State.IDLE; message = null; t0 = now }
        if (idleStatic) { running = false; invalidate(); return }
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onMeasure(w: Int, h: Int) {
        val s = resolveSize(96f.dp.toInt(), w)
        setMeasuredDimension(s, resolveSize(s + 22f.dp.toInt(), h))
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                if (state != State.OK) setState(State.SCAN)
                if (haptics) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onFingerDown?.invoke()
                return true
            }
            MotionEvent.ACTION_UP -> {
                onFingerUp?.invoke()
                if (state == State.SCAN) setState(State.IDLE)
                onTap?.invoke()
                return true
            }
            MotionEvent.ACTION_CANCEL -> { if (state == State.SCAN) setState(State.IDLE); return true }
        }
        return super.onTouchEvent(e)
    }

    override fun onDraw(c: Canvas) {
        val size = minOf(width.toFloat(), height.toFloat() - 20f.dp).coerceAtLeast(10f)
        val cx0 = width / 2f
        val cy = size / 2f
        val e = elapsed()
        var cx = cx0
        var col = color
        var a = opacity * (if (locked) 0.55f else 1f)
        var tint = col
        if (state == State.FAIL) {
            cx += sin(e * 38f) * 7f.dp * (1f - (e / 1.2f).coerceIn(0f, 1f))
            tint = Theme.BAD
        }
        if (state == State.OK) tint = Theme.GOOD
        col = tint

        val r = size / 2f - 4f.dp
        val breathe = if (breathing && state == State.IDLE) 0.5f + 0.5f * sin(e * 2.2f) else 0f

        // soft glow behind
        val glowA = when (state) {
            State.SCAN -> 0.55f
            State.OK -> 0.7f * (1f - (e / 1.4f).coerceIn(0f, 1f)) + 0.15f
            State.FAIL -> 0.4f
            else -> 0.10f + 0.12f * breathe
        }
        glow.shader = RadialGradient(cx, cy, r * 1.7f, Theme.withAlpha(col, glowA * a), 0, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r * 1.7f, glow)

        // button disc
        fillP.style = Paint.Style.FILL
        fillP.color = Theme.withAlpha(0xFF0B1230.toInt(), 0.55f * a)
        c.drawCircle(cx, cy, r, fillP)
        p.color = Theme.withAlpha(col, (0.85f) * a)
        p.strokeWidth = 1.6f.dp
        c.drawCircle(cx, cy, r, p)

        p.color = Theme.withAlpha(col, a)
        p.strokeWidth = 2.1f.dp
        drawStyle(c, cx, cy, r * 0.72f, e, breathe)

        // press / state animation on top
        if (state == State.SCAN) drawScanAnim(c, cx, cy, r, e, col, a)
        if (state == State.OK) {
            val k = (e / 0.45f).coerceIn(0f, 1f)
            p.color = Theme.withAlpha(Theme.GOOD, a)
            p.strokeWidth = 3.2f.dp
            rect.set(cx - r, cy - r, cx + r, cy + r)
            c.drawArc(rect, -90f, 360f * k, false, p)
            if (k > 0.55f) {
                val kk = ((k - 0.55f) / 0.45f)
                val x1 = cx - r * 0.34f; val y1 = cy + r * 0.02f
                val x2 = cx - r * 0.08f; val y2 = cy + r * 0.28f
                val x3 = cx + r * 0.38f; val y3 = cy - r * 0.26f
                c.drawLine(x1, y1, x1 + (x2 - x1) * kk.coerceAtMost(1f), y1 + (y2 - y1) * kk.coerceAtMost(1f), p)
                if (kk > 0.5f) { val k3 = ((kk - 0.5f) * 2f).coerceAtMost(1f); c.drawLine(x2, y2, x2 + (x3 - x2) * k3, y2 + (y3 - y2) * k3, p) }
            }
        }
        val msg = message
        if (state == State.FAIL && msg != null) {
            txt.color = Theme.withAlpha(Theme.BAD, a)
            c.drawText(msg, cx0, size + 16f.dp, txt)
        }
    }

    private fun drawStyle(c: Canvas, cx: Float, cy: Float, r: Float, e: Float, breathe: Float) {
        when (style) {
            0 -> { // classic arcs
                for (i in 0..4) {
                    val rr = r * (0.24f + i * 0.19f)
                    rect.set(cx - rr, cy - rr, cx + rr, cy + rr)
                    c.drawArc(rect, 205f + i * 7f, 255f - i * 14f, false, p)
                }
                c.drawLine(cx, cy - r * 0.05f, cx, cy + r * 0.62f, p)
            }
            1 -> { // orbit
                rect.set(cx - r * 0.9f, cy - r * 0.34f, cx + r * 0.9f, cy + r * 0.34f)
                c.save(); c.rotate(-24f, cx, cy)
                c.drawOval(rect, p)
                val ang = e * 1.6f
                fillP.color = p.color
                c.drawCircle(cx + r * 0.9f * cos(ang), cy + r * 0.34f * sin(ang), 3.6f.dp, fillP)
                c.restore()
                fillP.color = p.color
                c.drawCircle(cx, cy, r * 0.26f + breathe * 2f.dp, p)
            }
            2 -> { // pulse rings
                for (i in 0..2) {
                    val k = ((e * 0.5f + i / 3f) % 1f)
                    val rr = r * (0.2f + 0.8f * k)
                    val old = p.alpha
                    p.alpha = (old * (1f - k)).toInt()
                    c.drawCircle(cx, cy, rr, p)
                    p.alpha = old
                }
                fillP.color = p.color
                c.drawCircle(cx, cy, 3.4f.dp, fillP)
            }
            3 -> { // dot grid
                fillP.color = p.color
                val step = r * 0.30f
                var gy = -3
                while (gy <= 3) {
                    var gx = -3
                    while (gx <= 3) {
                        val x = gx * step + (if (abs(gy) % 2 == 1) step / 2 else 0f)
                        val y = gy * step * 0.87f
                        if (x * x + y * y <= r * r * 0.95f) c.drawCircle(cx + x, cy + y, 2.1f.dp + breathe * 0.8f.dp, fillP)
                        gx++
                    }
                    gy++
                }
            }
            4 -> { // minimal
                c.drawCircle(cx, cy, r * 0.46f, p)
                fillP.color = p.color
                c.drawCircle(cx, cy, 3.6f.dp + breathe * 2f.dp, fillP)
            }
            else -> { // neon print
                p.strokeWidth = 3f.dp
                for (i in 0..3) {
                    val rr = r * (0.3f + i * 0.22f)
                    rect.set(cx - rr, cy - rr, cx + rr, cy + rr)
                    c.drawArc(rect, 210f + i * 10f + e * 12f * (if (i % 2 == 0) 1 else -1), 220f - i * 20f, false, p)
                }
            }
        }
    }

    private fun drawScanAnim(c: Canvas, cx: Float, cy: Float, r: Float, e: Float, col: Int, a: Float) {
        when (anim) {
            0 -> for (i in 0..2) { // ripple
                val k = ((e * 1.1f + i / 3f) % 1f)
                p.color = Theme.withAlpha(col, (1f - k) * 0.8f * a); p.strokeWidth = 2f.dp
                c.drawCircle(cx, cy, r * (0.5f + 0.9f * k), p)
            }
            1 -> { // scan line
                val k = (e * 1.3f) % 1f
                val y = cy - r + 2 * r * (if (((e * 1.3f).toInt()) % 2 == 0) k else 1f - k)
                p.color = Theme.withAlpha(col, 0.9f * a); p.strokeWidth = 2.6f.dp
                val half = Math.sqrt(maxOf(0.0, (r * r - (y - cy) * (y - cy)).toDouble())).toFloat()
                c.drawLine(cx - half, y, cx + half, y, p)
            }
            2 -> { // glow pulse
                val k = 0.5f + 0.5f * sin(e * 9f)
                glow.shader = RadialGradient(cx, cy, r, Theme.withAlpha(col, (0.25f + 0.45f * k) * a), 0, Shader.TileMode.CLAMP)
                c.drawCircle(cx, cy, r, glow)
            }
            3 -> { // spin
                p.color = Theme.withAlpha(col, a); p.strokeWidth = 3.2f.dp
                rect.set(cx - r, cy - r, cx + r, cy + r)
                c.drawArc(rect, e * 420f, 90f, false, p)
                c.drawArc(rect, e * 420f + 180f, 90f, false, p)
            }
            else -> { // burst particles
                fillP.color = Theme.withAlpha(col, a)
                for (i in 0 until 14) {
                    val ang = i * (2 * PI / 14).toFloat() + (i % 3) * 0.2f
                    val k = ((e * 0.9f + (i % 5) * 0.17f) % 1f)
                    val rr = r * (0.55f + 0.65f * k)
                    fillP.alpha = ((1f - k) * 255 * a).toInt()
                    c.drawCircle(cx + rr * cos(ang), cy + rr * sin(ang), 2.4f.dp, fillP)
                }
            }
        }
    }
}
