package com.unicosystem.app.ui.kit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import com.unicosystem.app.R
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.sp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class Blip(val id: String, val name: String, val state: Int, val icon: Icon, val sub: String) {
    companion object { const val OFFLINE = 0; const val NEARBY = 1; const val LINKED = 2 }
}

/** Nearby-devices radar: rings, a sweeping beam, expanding ripples and one blip per device. */
class RadarView(ctx: Context) : View(ctx), Choreographer.FrameCallback {
    var blips: List<Blip> = emptyList()
        set(v) { field = v; invalidate(); kick() }
    var onTap: ((Blip) -> Unit)? = null

    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f.dp }
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Theme.medium; textSize = 11.5f.sp }
    private val iconP = Icons.paint(Theme.TEXT, 1.8f.dp)
    private val sweepP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var t = 0f
    private var last = 0L
    private var running = false
    private var logo: Bitmap? = null
    private val radii = HashMap<String, Float>()
    private val hit = ArrayList<Triple<Blip, Float, Float>>()

    private fun kick() {
        if (running || !isAttachedToWindow) return
        running = true; last = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (logo == null) logo = try { BitmapFactory.decodeResource(resources, R.drawable.uni_logo)?.let { Bitmap.createScaledBitmap(it, 192, 192, true) } } catch (_: Throwable) { null }
        kick()
    }

    override fun onDetachedFromWindow() { running = false; Choreographer.getInstance().removeFrameCallback(this); super.onDetachedFromWindow() }

    override fun doFrame(ns: Long) {
        if (!running) return
        if (last != 0L) t += ((ns - last) / 1e9f).coerceAtMost(0.05f)
        last = ns
        invalidate()
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun fracFor(b: Blip) = when (b.state) { Blip.LINKED -> 0.40f; Blip.NEARBY -> 0.70f; else -> 0.92f }

    private fun angleFor(id: String): Float = ((id.hashCode() and 0x7fffffff) % 360) * (Math.PI.toFloat() / 180f)

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val r = minOf(w, h) / 2f - 34f.dp
        hit.clear()

        // rings
        for (i in 1..3) {
            ring.color = Theme.withAlpha(Theme.WHITE, 0.07f + 0.02f * i)
            c.drawCircle(cx, cy, r * i / 3f, ring)
        }
        // ripples
        for (i in 0 until 3) {
            val k = ((t * 0.32f + i / 3f) % 1f)
            ring.color = Theme.withAlpha(Theme.accent, (1f - k) * 0.35f)
            ring.strokeWidth = 1.6f.dp
            c.drawCircle(cx, cy, r * (0.12f + 0.9f * k), ring)
        }
        ring.strokeWidth = 1f.dp
        // sweep
        val ang = (t * 70f) % 360f
        c.save()
        c.rotate(ang, cx, cy)
        sweepP.shader = SweepGradient(cx, cy, intArrayOf(0, 0, Theme.withAlpha(Theme.accent, 0.0f), Theme.withAlpha(Theme.accent, 0.38f)), floatArrayOf(0f, 0.72f, 0.80f, 1f))
        c.drawCircle(cx, cy, r, sweepP)
        ring.color = Theme.withAlpha(Theme.accent, 0.7f)
        c.drawLine(cx, cy, cx + r, cy, ring)
        c.restore()

        // you
        fillP.shader = RadialGradient(cx, cy, 46f.dp, Theme.withAlpha(Theme.accent, 0.40f), 0, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, 46f.dp, fillP)
        fillP.shader = null
        val lg = logo
        if (lg != null) {
            rect.set(cx - 22f.dp, cy - 22f.dp, cx + 22f.dp, cy + 22f.dp)
            c.drawBitmap(lg, null, rect, null)
        }

        // devices
        for (b in blips) {
            val target = fracFor(b)
            val cur = radii[b.id] ?: (target * 0.4f)
            val next = cur + (target - cur) * 0.12f
            radii[b.id] = next
            val a = angleFor(b.id) + (if (b.state == Blip.LINKED) sin(t * 0.6f + b.id.length) * 0.05f else 0f)
            val x = cx + cos(a) * r * next
            val y = cy + sin(a) * r * next
            val alpha = when (b.state) { Blip.LINKED -> 1f; Blip.NEARBY -> 0.9f; else -> 0.42f }
            val rad = 25f.dp
            if (b.state == Blip.LINKED) {
                val k = (t * 0.9f) % 1f
                ring.color = Theme.withAlpha(Theme.GOOD, (1f - k) * 0.5f)
                c.drawCircle(x, y, rad + 14f.dp * k, ring)
            }
            fillP.color = Theme.withAlpha(0xFF0B1230.toInt(), 0.75f * alpha)
            c.drawCircle(x, y, rad, fillP)
            fillP.color = Theme.withAlpha(Theme.WHITE, 0.10f * alpha)
            c.drawCircle(x, y, rad, fillP)
            ring.color = Theme.withAlpha(if (b.state == Blip.LINKED) Theme.GOOD else Theme.WHITE, (if (b.state == Blip.LINKED) 0.9f else 0.35f) * alpha)
            c.drawCircle(x, y, rad, ring)
            iconP.color = Theme.withAlpha(Theme.WHITE, alpha)
            Icons.draw(c, b.icon, x, y, 24f.dp, iconP)
            txt.color = Theme.withAlpha(Theme.WHITE, 0.85f * alpha)
            val label = if (b.name.length > 14) b.name.substring(0, 13) + "…" else b.name
            c.drawText(label, x, y + rad + 15f.dp, txt)
            hit.add(Triple(b, x, y))
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            var best: Blip? = null
            var bd = 42f.dp
            for ((b, x, y) in hit) {
                val d = hypot(e.x - x, e.y - y)
                if (d < bd) { bd = d; best = b }
            }
            best?.let { performClick(); onTap?.invoke(it) }
            return true
        }
        return e.actionMasked == MotionEvent.ACTION_DOWN
    }

    override fun performClick(): Boolean = super.performClick()
}
