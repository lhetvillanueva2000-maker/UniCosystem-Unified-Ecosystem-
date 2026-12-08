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
import android.os.PowerManager
import android.view.Choreographer
import android.view.View
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.dp
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.cos
import kotlin.math.sin

/**
 * The living background, drawn the theme pack's way: slow colour blobs, northern-lights curtains,
 * a neon horizon grid, a starfield, or a still gradient. It animates at about 20 frames a second,
 * stops completely when the window is hidden, and holds still in battery saver or when the
 * background animation is switched off.
 */
class AuroraView(ctx: Context) : View(ctx), Choreographer.FrameCallback {
    private val pack = Theme.pack
    private val bg = Paint()
    private val blobPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f.dp }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val m = Matrix()
    private var t = 0f
    private var last = 0L
    private var frame = 0
    private var running = false
    private var shaders: Array<RadialGradient> = emptyArray()
    private var radiusPx = 1f
    private val rect = RectF()
    private var unlisten: (() -> Unit)? = null
    private val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
    // starfield: x, y (0..1), size, twinkle phase
    private val stars = FloatArray(4 * 110).also { a ->
        val r = java.util.Random(7)
        for (i in 0 until 110) { a[i * 4] = r.nextFloat(); a[i * 4 + 1] = r.nextFloat(); a[i * 4 + 2] = 0.5f + r.nextFloat() * 1.4f; a[i * 4 + 3] = r.nextFloat() * 6.28f }
    }

    /** Called after every drawn frame (the dock re-blurs what is behind it). */
    val frameListeners = CopyOnWriteArrayList<() -> Unit>()

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        bg.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(Theme.BG1, Theme.BG0, Theme.BG0), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        rebuild()
    }

    /** Colours: the pack's own, unless a different accent colour was picked. */
    private fun colours(): IntArray {
        if (Prefs.accent >= 0) {
            val a = Theme.accent
            return intArrayOf(
                Theme.withAlpha(a, 0.50f),
                Theme.withAlpha(Theme.mix(a, 0xFF9B7BFF.toInt(), 0.6f), 0.38f),
                Theme.withAlpha(Theme.mix(a, pack.bg1, 0.5f), 0.55f),
                Theme.withAlpha(Theme.mix(a, 0xFF3CCBE8.toInt(), 0.7f), 0.30f)
            )
        }
        val g = pack.glow
        val al = floatArrayOf(0.50f, 0.38f, 0.55f, 0.30f)
        return IntArray(4) { Theme.withAlpha(g[it], if (g[it] == 0) 0f else al[it]) }
    }

    private fun rebuild() {
        if (width == 0) return
        radiusPx = maxOf(width, height) * 0.62f
        val cols = colours()
        shaders = when (pack.scenery) {
            Scenery.BLOBS -> Array(4) { RadialGradient(0f, 0f, radiusPx, cols[it], Color.TRANSPARENT, Shader.TileMode.CLAMP) }
            Scenery.CURTAINS -> Array(4) { RadialGradient(0f, 0f, radiusPx * 0.55f, cols[it], Color.TRANSPARENT, Shader.TileMode.CLAMP) }
            Scenery.GRID, Scenery.STARS -> arrayOf(
                RadialGradient(0f, 0f, radiusPx * 0.7f, Theme.withAlpha(if (pack.glow[0] != 0) pack.glow[0] else Theme.accent, 0.28f), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            )
            Scenery.FLAT -> emptyArray()
        }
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

    private fun moving(): Boolean =
        pack.scenery != Scenery.FLAT && Prefs.auroraOn && Prefs.animationsOn && pm?.isPowerSaveMode != true && !com.unicosystem.app.core.Power.saver

    private val recheck = Runnable { if (running) Choreographer.getInstance().postFrameCallback(this) }

    private fun start() {
        if (running || !isAttachedToWindow) return
        running = true
        last = 0L
        removeCallbacks(recheck)
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun stop() {
        running = false
        removeCallbacks(recheck)
        Choreographer.getInstance().removeFrameCallback(this)
    }

    override fun doFrame(nanos: Long) {
        if (!running) return
        if (!moving()) {
            // nothing moves: check again in a second (the switch or battery saver may change)
            last = 0L
            removeCallbacks(recheck)
            postDelayed(recheck, 1000)
            return
        }
        if (last != 0L) t += (nanos - last) / 1_000_000_000f
        last = nanos
        frame++
        if (frame % 3 == 0) {
            invalidate()
            for (l in frameListeners) l()
        }
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        c.drawRect(0f, 0f, w, h, bg)
        val tt = if (moving()) t else 0f
        when (pack.scenery) {
            Scenery.FLAT -> {}
            Scenery.BLOBS -> drawBlobs(c, w, h, tt)
            Scenery.CURTAINS -> drawCurtains(c, w, h, tt)
            Scenery.GRID -> drawGrid(c, w, h, tt)
            Scenery.STARS -> drawStars(c, w, h, tt)
        }
    }

    private fun drawBlobs(c: Canvas, w: Float, h: Float, tt: Float) {
        if (shaders.size < 4) return
        val alpha = if (Prefs.auroraOn) 255 else 120
        for (i in 0 until 4) {
            val cx = w * (0.5f + 0.42f * sin(tt * (0.10f + i * 0.021f) + i * 1.9f))
            val cy = h * (0.5f + 0.40f * cos(tt * (0.085f + i * 0.017f) + i * 2.4f))
            m.reset(); m.setTranslate(cx, cy)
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
        dot.color = Theme.withAlpha(Theme.WHITE, 0.30f)
        c.drawCircle(rect.centerX() + rect.width() / 2f * cos(ang), rect.centerY() + rect.height() / 2f * sin(ang), 3.2f.dp, dot)
        c.restore()
    }

    /** Tall, soft light curtains that sway sideways and breathe, like the northern lights. */
    private fun drawCurtains(c: Canvas, w: Float, h: Float, tt: Float) {
        if (shaders.size < 4) return
        val alpha = if (Prefs.auroraOn) 255 else 120
        for (i in 0 until 4) {
            val cx = w * (0.15f + i * 0.24f + 0.10f * sin(tt * (0.13f + i * 0.03f) + i * 1.3f))
            val cy = h * (0.30f + 0.06f * cos(tt * 0.09f + i))
            val sx = 0.42f + 0.10f * sin(tt * 0.21f + i * 2f)
            val sy = 1.9f
            m.reset(); m.setScale(sx, sy); m.postTranslate(cx, cy)
            shaders[i].setLocalMatrix(m)
            blobPaint.shader = shaders[i]
            blobPaint.alpha = (alpha * (0.75f + 0.25f * sin(tt * 0.4f + i * 1.7f))).toInt()
            c.drawRect(0f, 0f, w, h, blobPaint)
        }
    }

    /** A neon horizon: a soft sun glow and a perspective grid gliding toward you. */
    private fun drawGrid(c: Canvas, w: Float, h: Float, tt: Float) {
        val horizon = h * 0.60f
        if (shaders.isNotEmpty()) {
            m.reset(); m.setScale(1.4f, 0.8f); m.postTranslate(w / 2f, horizon)
            shaders[0].setLocalMatrix(m)
            blobPaint.shader = shaders[0]; blobPaint.alpha = 255
            c.drawRect(0f, 0f, w, h, blobPaint)
        }
        val pink = if (pack.glow[0] != 0) pack.glow[0] else Theme.accent
        val cyan = if (pack.glow[1] != 0) pack.glow[1] else Theme.accent
        line.strokeWidth = 1f.dp
        line.color = Theme.withAlpha(cyan, 0.55f)
        c.drawLine(0f, horizon, w, horizon, line)
        // lines running to the vanishing point
        val vx = w / 2f
        for (k in -10..10) {
            val bx = vx + k * w * 0.16f
            line.color = Theme.withAlpha(pink, 0.22f)
            c.drawLine(vx + k * w * 0.012f, horizon, bx, h, line)
        }
        // cross lines, closer together near the horizon, scrolling toward the viewer
        val phase = (tt * 0.35f) % 1f
        for (n in 0 until 12) {
            val z = (n + phase) / 12f
            val y = horizon + (h - horizon) * z * z
            line.color = Theme.withAlpha(pink, 0.08f + 0.30f * z)
            c.drawLine(0f, y, w, y, line)
        }
    }

    /** A slow starfield with a faint nebula; stars twinkle gently. */
    private fun drawStars(c: Canvas, w: Float, h: Float, tt: Float) {
        if (shaders.isNotEmpty()) {
            val cx = w * (0.65f + 0.08f * sin(tt * 0.05f)); val cy = h * (0.30f + 0.05f * cos(tt * 0.04f))
            m.reset(); m.setScale(1.3f, 0.9f); m.postTranslate(cx, cy)
            shaders[0].setLocalMatrix(m)
            blobPaint.shader = shaders[0]; blobPaint.alpha = 255
            c.drawRect(0f, 0f, w, h, blobPaint)
        }
        val drift = tt * 0.004f
        val col = if (pack.glow[0] != 0) pack.glow[0] else Theme.WHITE
        for (i in 0 until stars.size / 4) {
            val x = (stars[i * 4] + drift * (0.5f + stars[i * 4 + 2] * 0.3f)) % 1f
            val y = stars[i * 4 + 1]
            val tw = 0.45f + 0.55f * (0.5f + 0.5f * sin(tt * 1.3f + stars[i * 4 + 3]))
            dot.color = Theme.withAlpha(col, 0.75f * tw)
            c.drawCircle(x * w, y * h, stars[i * 4 + 2].dp * 0.9f, dot)
        }
    }
}
