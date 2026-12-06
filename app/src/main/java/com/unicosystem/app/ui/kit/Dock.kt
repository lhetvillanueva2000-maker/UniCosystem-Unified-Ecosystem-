package com.unicosystem.app.ui.kit

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import com.unicosystem.app.core.Metrics
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.sp
import kotlin.math.abs

class DockItem(val label: String, val icon: Icon)

/**
 * The floating bottom dock. It blurs whatever is behind it (live), has a draggable highlight
 * "blob" that snaps to the selected tab with spring physics, and in Liquid mode the blob stretches
 * with its speed and the rim refracts the content underneath.
 */
open class DockView(ctx: Context, private val items: List<DockItem>, private val onSelect: (Int) -> Unit) : View(ctx), Choreographer.FrameCallback {
    var selected = 0
        private set
    val backdrop = Backdrop(this)

    private val pill = Path()
    private val rect = RectF()
    private val base = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val blob = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blobEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Theme.medium; textSize = 10.5f.sp }
    private val iconPaint = Icons.paint(Theme.TEXT, 1.8f.dp)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)

    // spring state (in item units)
    private var pos = 0f
    private var vel = 0f
    private var target = 0f
    private var dragging = false
    private var dragX = 0f
    private var running = false
    private var lastNs = 0L
    private var bounce = 0f
    private var bounceV = 0f
    private val custom = arrayOfNulls<android.graphics.drawable.Drawable>(items.size)
    private var customVersion = -1

    override fun verifyDrawable(who: android.graphics.drawable.Drawable): Boolean = custom.any { it === who } || super.verifyDrawable(who)

    override fun onMeasure(w: Int, h: Int) {
        // fill the width on phones, but never wider than DOCK_MAX_W (tablets / landscape)
        val maxW = Metrics.DOCK_MAX_W.dp.toInt()
        setMeasuredDimension(minOf(MeasureSpec.getSize(w), maxW), Metrics.DOCK_H.dp.toInt())
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        rect.set(0f, 0f, w.toFloat(), h.toFloat())
        // narrower slots (7 tabs on a small phone) get slightly smaller labels so they never collide
        val slot = w.toFloat() / items.size
        text.textSize = if (slot < 50f.dp) 9.5f.sp else 10.5f.sp
        pill.reset()
        pill.addRoundRect(rect, h / 2f, h / 2f, Path.Direction.CW)
        fill.shader = LinearGradient(0f, 0f, 0f, h.toFloat(),
            intArrayOf(Theme.withAlpha(Theme.WHITE, 0.16f), Theme.withAlpha(Theme.WHITE, 0.05f)), null, Shader.TileMode.CLAMP)
        edge.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(),
            intArrayOf(Theme.withAlpha(Theme.WHITE, 0.55f), Theme.withAlpha(Theme.WHITE, 0.07f), Theme.withAlpha(Theme.WHITE, 0.40f)),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        edge.strokeWidth = 1.2f.dp
    }

    fun select(i: Int, animate: Boolean = true) {
        val n = i.coerceIn(0, items.size - 1)
        selected = n
        target = n.toFloat()
        if (!animate || !Theme.animated) { pos = target; vel = 0f; invalidate() }
        else { bounceV = 6f; kick() }
    }

    private fun kick() {
        if (running) return
        running = true
        lastNs = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun doFrame(ns: Long) {
        if (!running) return
        val dt = if (lastNs == 0L) 0.016f else ((ns - lastNs) / 1e9f).coerceAtMost(0.05f)
        lastNs = ns
        val liquid = Theme.liquid
        val k = if (liquid) 260f else 320f
        val c = if (liquid) 17f else 32f
        val tgt = if (dragging) (dragX / itemW() - 0.5f).coerceIn(0f, items.size - 1f) else target
        val a = k * (tgt - pos) - c * vel
        vel += a * dt
        pos += vel * dt
        // icon bounce on selection
        val ba = 260f * (0f - bounce) - 14f * bounceV
        bounceV += ba * dt
        bounce += bounceV * dt
        invalidate()
        val settled = abs(tgt - pos) < 0.0015f && abs(vel) < 0.02f && abs(bounce) < 0.002f && abs(bounceV) < 0.02f
        if (settled && !dragging) {
            pos = target; vel = 0f; bounce = 0f; bounceV = 0f; running = false
            invalidate()
        } else Choreographer.getInstance().postFrameCallback(this)
    }

    private fun itemW(): Float = width.toFloat() / items.size

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { dragging = true; dragX = e.x; kick(); parent?.requestDisallowInterceptTouchEvent(true); return true }
            MotionEvent.ACTION_MOVE -> { dragX = e.x; return true }
            MotionEvent.ACTION_UP -> {
                dragging = false
                val idx = (e.x / itemW()).toInt().coerceIn(0, items.size - 1)
                val changed = idx != selected
                select(idx)
                if (changed) onSelect(idx)
                return true
            }
            MotionEvent.ACTION_CANCEL -> { dragging = false; select(selected); return true }
        }
        return super.onTouchEvent(e)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val liquid = Theme.liquid
        val ok = backdrop.draw(c, width, height, pill, 20f.dp, liquid, h / 2f, 15f.dp)
        base.color = Theme.withAlpha(0xFF050A1C.toInt(), if (ok) 0.34f else 0.80f)
        c.drawRoundRect(rect, h / 2f, h / 2f, base)
        c.drawRoundRect(rect, h / 2f, h / 2f, fill)

        if (customVersion != CustomIcons.version) {
            customVersion = CustomIcons.version
            for (k in items.indices) {
                (custom[k] as? android.graphics.drawable.Animatable)?.stop()
                custom[k] = CustomIcons.load(context, items[k].icon)?.also { d -> d.callback = this }
            }
        }
        val iw = itemW()
        // highlight blob
        val stretch = if (liquid) (abs(vel) * 0.10f).coerceAtMost(0.45f) else 0f
        val bw = iw * (0.94f + stretch)
        val cx = (pos + 0.5f) * iw
        val inset = 5f.dp
        val bl = cx - bw / 2f
        val br = cx + bw / 2f
        val bt = inset
        val bb = h - inset - stretch * 4f.dp
        val rr = (bb - bt) / 2f
        val pressBoost = if (dragging) 0.10f else 0f
        blob.shader = LinearGradient(0f, bt, 0f, bb,
            intArrayOf(Theme.withAlpha(Theme.WHITE, 0.26f + pressBoost), Theme.withAlpha(Theme.WHITE, 0.11f + pressBoost)), null, Shader.TileMode.CLAMP)
        c.drawRoundRect(bl, bt, br, bb, rr, rr, blob)
        if (liquid) {
            blobEdge.strokeWidth = 1.1f.dp
            blobEdge.shader = LinearGradient(bl, bt, br, bb,
                intArrayOf(Theme.withAlpha(Theme.WHITE, 0.65f), Theme.withAlpha(Theme.WHITE, 0.05f), Theme.withAlpha(Theme.WHITE, 0.4f)),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            c.drawRoundRect(bl, bt, br, bb, rr, rr, blobEdge)
            // accent glow follows the pill's rounded shape (v1 drew a clipped rectangle -> square corners)
            glow.shader = RadialGradient(cx, bb, iw, Theme.withAlpha(Theme.accent, 0.35f), 0, Shader.TileMode.CLAMP)
            c.drawRoundRect(bl, bt, br, bb, rr, rr, glow)
        }

        // items
        for (i in items.indices) {
            val it = items[i]
            val x = (i + 0.5f) * iw
            val near = (1f - abs(pos - i)).coerceIn(0f, 1f)
            val sel = near
            val scale = 1f + 0.10f * sel + (if (i == selected) bounce * 0.05f else 0f)
            val col = Theme.mix(0xB8DCE2F5.toInt(), Theme.WHITE, sel)
            iconPaint.color = col
            c.save()
            c.translate(x, h * 0.37f)
            c.scale(scale, scale)
            val d = custom[i]
            if (d != null) {
                val half = 13f.dp.toInt()
                d.setBounds(-half, -half, half, half); d.draw(c)
                (d as? android.graphics.drawable.Animatable)?.let { a -> if (!a.isRunning) a.start() }
            } else Icons.draw(c, it.icon, 0f, 0f, 22f.dp, iconPaint)
            c.restore()
            text.color = col
            text.isFakeBoldText = sel > 0.5f
            c.drawText(it.label, x, h * 0.80f, text)
        }
        c.drawRoundRect(0.5f, 0.5f, w - 0.5f, h - 0.5f, h / 2f, h / 2f, edge)
    }
}
