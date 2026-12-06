package com.unicosystem.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.Choreographer
import android.view.View
import com.unicosystem.app.R
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.sp
import com.unicosystem.app.ui.kit.Theme
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** Opening animation: the logo blooms out of a glow, a glass ring ripples out and the orbit dot circles it. */
class SplashView(ctx: Context, private val onDone: () -> Unit) : View(ctx), Choreographer.FrameCallback {
    private val total = 2100L
    private var start = 0L
    private var logo: Bitmap? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Theme.light; textSize = 22f.sp; letterSpacing = 0.32f }
    private val rect = RectF()
    private var finished = false
    private var prog = 0f

    init {
        logo = try { BitmapFactory.decodeResource(resources, R.drawable.uni_logo) } catch (_: Throwable) { null }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onDetachedFromWindow() { Choreographer.getInstance().removeFrameCallback(this); super.onDetachedFromWindow() }

    override fun doFrame(ns: Long) {
        if (start == 0L) start = ns
        val t = ((ns - start) / 1_000_000L).toFloat() / total
        prog = t.coerceIn(0f, 1f)
        invalidate()
        if (t >= 1f) {
            if (!finished) { finished = true; onDone() }
            return
        }
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun easeOut(x: Float) = 1f - (1f - x.coerceIn(0f, 1f)).pow(3)
    private fun easeBack(x: Float): Float {
        val c1 = 1.70158f; val c3 = c1 + 1f
        val v = x.coerceIn(0f, 1f) - 1f
        return 1f + c3 * v * v * v + c1 * v * v
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val tt = prog
        val cx = w / 2f
        val cy = h * 0.43f
        val fadeOut = ((tt - 0.82f) / 0.18f).coerceIn(0f, 1f)
        val alpha = 1f - fadeOut
        c.drawColor(Theme.withAlpha(Theme.BG0, alpha))

        // glow
        val g = easeOut(tt / 0.6f)
        p.shader = RadialGradient(cx, cy, 340f.dp * (0.4f + 0.6f * g), Theme.withAlpha(Theme.accent, 0.42f * g * alpha), 0, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, 340f.dp, p)
        p.shader = null

        // ripple rings
        for (i in 0..1) {
            val k = ((tt - 0.18f - i * 0.12f) / 0.6f).coerceIn(0f, 1f)
            if (k <= 0f) continue
            ring.strokeWidth = (2.4f - 1.4f * k).dp
            ring.color = Theme.withAlpha(Theme.WHITE, (1f - k) * 0.45f * alpha)
            c.drawCircle(cx, cy, 70f.dp + 250f.dp * easeOut(k), ring)
        }

        // logo
        val lg = logo
        val s = (0.62f + 0.38f * easeBack(tt / 0.5f)) * (1f + 0.05f * fadeOut)
        val size = 150f.dp * s
        if (lg != null) {
            rect.set(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2)
            p.alpha = (255 * (tt / 0.22f).coerceIn(0f, 1f) * alpha).toInt()
            c.drawBitmap(lg, null, rect, p)
            p.alpha = 255
        }

        // orbit dot with a short tail
        if (tt > 0.15f) {
            val ang = (tt - 0.15f) * 7.4f
            for (i in 0 until 7) {
                val a = ang - i * 0.11f
                p.color = Theme.withAlpha(Theme.WHITE, (1f - i / 7f) * 0.9f * alpha * (tt / 0.35f).coerceIn(0f, 1f))
                val r = 104f.dp * s
                c.drawCircle(cx + r * cos(a), cy + r * 0.42f * sin(a), (5.2f - i * 0.5f).dp, p)
            }
        }

        // name
        val ta = ((tt - 0.38f) / 0.3f).coerceIn(0f, 1f)
        txt.color = Theme.withAlpha(Theme.WHITE, 0.92f * ta * alpha)
        c.drawText("UNICOSYSTEM", cx, cy + 150f.dp + (1f - ta) * 12f.dp, txt)
    }
}
