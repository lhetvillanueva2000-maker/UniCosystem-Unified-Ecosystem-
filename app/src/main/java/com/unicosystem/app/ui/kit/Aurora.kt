package com.unicosystem.app.ui.kit

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.Choreographer
import android.view.View
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.dp
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.cos
import kotlin.math.sin

/**
 * The living background: deep navy, four slow colour blobs and a faint orbit ring that echoes the
 * logo. Runs at ~30 fps and stops completely when the window is not visible.
 */
class AuroraView(ctx: Context) : View(ctx), Choreographer.FrameCallback {
    private val bg = Paint()
    private val blobPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f.dp }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val m = Matrix()
    private var t = 0f
    private var last = 0L
    private var frame = 0
    private var running = false
    private var shaders: Array<RadialGradient> = emptyArray()
    private var radiusPx = 1f
    private val rect = RectF()
    private var unlisten: (() -> Unit)? = null

    /** Called after every drawn frame (the dock re-blurs what is behind it). */
    val frameListeners = CopyOnWriteArrayList<() -> Unit>()

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        bg.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(Theme.BG1, Theme.BG0, Theme.BG0), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        rebuild()
    }

    private fun rebuild() {
        if (width == 0) return
        radiusPx = maxOf(width, height) * 0.62f
        val a = Theme.accent
        val cols = intArrayOf(
            Theme.withAlpha(a, 0.50f),
            Theme.withAlpha(Theme.mix(a, 0xFF9B7BFF.toInt(), 0.6f), 0.38f),
            Theme.withAlpha(0xFF2447C8.toInt(), 0.55f),
            Theme.withAlpha(Theme.mix(a, 0xFF3CCBE8.toInt(), 0.7f), 0.30f)
        )
        shaders = Array(4) { RadialGradient(0f, 0f, radiusPx, cols[it], Color.TRANSPARENT, Shader.TileMode.CLAMP) }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        unlisten = Prefs.listen { k -> if (k == "accent") post { rebuild(); invalidate() } }
        start()
    }

    override fun onDetachedFromWindow() {
        unlisten?.invoke()
        stop()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(v: Int) {
        super.onWindowVisibilityChanged(v)
        if (v == VISIBLE) start() else stop()
    }

    private fun start() {
        if (running || !isAttachedToWindow) return
        running = true
        last = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun stop() {
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
    }

    override fun doFrame(nanos: Long) {
        if (!running) return
        if (last != 0L) t += (nanos - last) / 1_000_000_000f
        last = nanos
        frame++
        val animate = Prefs.auroraOn && Prefs.animationsOn
        if (animate && frame % 2 == 0) {
            invalidate()
            for (l in frameListeners) l()
        }
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        c.drawRect(0f, 0f, w, h, bg)
        if (shaders.isEmpty()) return
        val on = Prefs.auroraOn
        val tt = if (Prefs.animationsOn) t else 0f
        val alpha = if (on) 255 else 120
        for (i in 0 until 4) {
            val cx = w * (0.5f + 0.42f * sin(tt * (0.10f + i * 0.021f) + i * 1.9f))
            val cy = h * (0.5f + 0.40f * cos(tt * (0.085f + i * 0.017f) + i * 2.4f))
            m.reset()
            m.setTranslate(cx, cy)
            shaders[i].setLocalMatrix(m)
            blobPaint.shader = shaders[i]
            blobPaint.alpha = alpha
            c.drawCircle(cx, cy, radiusPx, blobPaint)
        }
        // orbit ring (logo motif)
        c.save()
        c.rotate(-24f, w / 2f, h * 0.42f)
        rect.set(-w * 0.15f, h * 0.42f - w * 0.34f, w * 1.15f, h * 0.42f + w * 0.34f)
        ring.color = Theme.withAlpha(Theme.WHITE, 0.045f)
        c.drawOval(rect, ring)
        val ang = tt * 0.12f
        val ox = rect.centerX() + rect.width() / 2f * cos(ang)
        val oy = rect.centerY() + rect.height() / 2f * sin(ang)
        dot.color = Theme.withAlpha(Theme.WHITE, 0.30f)
        c.drawCircle(ox, oy, 3.2f.dp, dot)
        c.restore()
    }
}
