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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class DockItem(val label: String, val icon: Icon)

/**
 * The floating bottom dock. Its finish follows the theme pack's surface (only the glass finishes
 * blur live behind it) and the selection moves with the pack's own [DockMotion]: a stretching blob,
 * a glide, an underline, a hopping dot, a cross-fade, a pop, a caterpillar stretch, a glow, a glitch,
 * an orbiting ring, a ripple or a snap. You can also drag along the dock to scrub between tabs.
 */
open class DockView(ctx: Context, private val items: List<DockItem>, private val onSelect: (Int) -> Unit) : View(ctx), Choreographer.FrameCallback {
    var selected = 0
        private set
    val backdrop = Backdrop(this)

    private val pack = Theme.pack
    private val motion = pack.dock
    private val glass = pack.surface == Surface.LIQUID || pack.surface == Surface.FROSTED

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
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var radius = 0f

    // spring state (in item units)
    private var pos = 0f
    private var vel = 0f
    private var target = 0f
    private var startPos = 0f
    // ELASTIC: a quick front edge and a slow back edge
    private var lead = 0f
    private var leadV = 0f
    private var trail = 0f
    private var trailV = 0f
    // time-based motions: from one tab to another over a fixed time
    private var from = 0
    private var to = 0
    private var changeT = 1f
    private var hover = -1

    private var dragging = false
    private var dragX = 0f
    private var running = false
    private var lastNs = 0L
    private var bounce = 0f
    private var bounceV = 0f
    private var frame = 0
    private val custom = arrayOfNulls<android.graphics.drawable.Drawable>(items.size)
    private var customVersion = -1

    override fun verifyDrawable(who: android.graphics.drawable.Drawable): Boolean = custom.any { it === who } || super.verifyDrawable(who)

    /** The background moved: only glass needs to redraw (it blurs what is behind it). */
    fun onBackdropFrame() { if (glass) invalidate() }

    override fun onMeasure(w: Int, h: Int) {
        // fill the width on phones, but never wider than DOCK_MAX_W (tablets / landscape)
        val maxW = Metrics.DOCK_MAX_W.dp.toInt()
        setMeasuredDimension(minOf(MeasureSpec.getSize(w), maxW), Metrics.DOCK_H.dp.toInt())
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        rect.set(0f, 0f, w.toFloat(), h.toFloat())
        radius = h / 2f * (pack.corner * 1.6f).coerceAtMost(1f)
        // narrower slots (7 tabs on a small phone) get slightly smaller labels so they never collide
        val slot = w.toFloat() / items.size
        text.textSize = if (slot < 50f.dp) 9.5f.sp else 10.5f.sp
        pill.reset()
        pill.addRoundRect(rect, radius, radius, Path.Direction.CW)
        fill.shader = null
        edge.shader = null
        edge.strokeWidth = 1.2f.dp
        when (pack.surface) {
            Surface.LIQUID, Surface.FROSTED -> {
                fill.shader = LinearGradient(0f, 0f, 0f, h.toFloat(),
                    intArrayOf(Theme.withAlpha(Theme.WHITE, 0.16f), Theme.withAlpha(Theme.WHITE, 0.05f)), null, Shader.TileMode.CLAMP)
                edge.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(),
                    intArrayOf(Theme.withAlpha(Theme.WHITE, 0.55f), Theme.withAlpha(Theme.WHITE, 0.07f), Theme.withAlpha(Theme.WHITE, 0.40f)),
                    floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            }
            Surface.SOLID -> { fill.color = Theme.mix(pack.surfaceColor, Theme.WHITE, 0.03f); edge.color = Theme.withAlpha(Theme.WHITE, 0.07f) }
            Surface.OUTLINE -> { fill.color = Theme.withAlpha(pack.bg0, 0.85f); edge.strokeWidth = 1f.dp; edge.color = Theme.mix(pack.surfaceColor, Theme.WHITE, 0.25f) }
            Surface.NEON -> {
                fill.color = Theme.withAlpha(pack.bg1, 0.92f)
                edge.shader = LinearGradient(0f, 0f, w.toFloat(), 0f,
                    intArrayOf(Theme.withAlpha(pack.glow[0].takeIf { it != 0 } ?: Theme.accent, 0.9f), Theme.withAlpha(Theme.accent, 0.9f)),
                    null, Shader.TileMode.CLAMP)
            }
        }
    }

    fun select(i: Int, animate: Boolean = true) {
        val n = i.coerceIn(0, items.size - 1)
        val prev = selected
        selected = n
        target = n.toFloat()
        if (!animate || !Theme.animated) {
            pos = target; vel = 0f; lead = target; trail = target; leadV = 0f; trailV = 0f
            from = n; to = n; changeT = 1f; hover = n
            invalidate(); return
        }
        startPos = pos
        if (to != n || changeT >= 1f) startChange(if (changeT < 1f) to else prev, n)
        bounceV = 6f
        kick()
    }

    private fun startChange(a: Int, b: Int) {
        if (a == b) return
        from = a; to = b; changeT = 0f; hover = b
    }

    private fun changeMs(): Float = when (motion) {
        DockMotion.POP -> 460f
        DockMotion.FADE -> 300f
        DockMotion.GLOW -> 420f
        DockMotion.GLITCH -> 280f
        DockMotion.RIPPLE -> 520f
        DockMotion.SNAP -> 240f
        else -> 1f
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
        frame++
        val bouncy = pack.bouncy
        val k = if (bouncy) 260f else 320f
        val c = if (bouncy) 17f else 32f
        val tgt = if (dragging) (dragX / itemW() - 0.5f).coerceIn(0f, items.size - 1f) else target
        val a = k * (tgt - pos) - c * vel
        vel += a * dt
        pos += vel * dt
        // ELASTIC: front edge stiff, back edge soft
        val leadTo = tgt
        leadV += (620f * (leadTo - lead) - 40f * leadV) * dt
        lead += leadV * dt
        trailV += (150f * (leadTo - trail) - 21f * trailV) * dt
        trail += trailV * dt
        if (changeT < 1f) changeT = (changeT + dt * 1000f / changeMs()).coerceAtMost(1f)
        if (dragging) {
            val h = tgt.roundToInt()
            if (h != hover) { startChange(if (hover < 0) selected else hover, h) }
        }
        // icon bounce on selection
        val ba = 260f * (0f - bounce) - 14f * bounceV
        bounceV += ba * dt
        bounce += bounceV * dt
        invalidate()
        val settled = abs(tgt - pos) < 0.0015f && abs(vel) < 0.02f && abs(bounce) < 0.002f && abs(bounceV) < 0.02f &&
            abs(tgt - lead) < 0.002f && abs(tgt - trail) < 0.002f && abs(leadV) + abs(trailV) < 0.04f && changeT >= 1f
        if (settled && !dragging) {
            pos = target; vel = 0f; bounce = 0f; bounceV = 0f; lead = target; trail = target; leadV = 0f; trailV = 0f
            running = false
            invalidate()
        } else Choreographer.getInstance().postFrameCallback(this)
    }

    private fun itemW(): Float = width.toFloat() / items.size

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { dragging = true; dragX = e.x; hover = selected; kick(); parent?.requestDisallowInterceptTouchEvent(true); return true }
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

    // ---- drawing ------------------------------------------------------------------------------

    private fun ease(t: Float) = 1f - (1f - t) * (1f - t) * (1f - t)
    private fun overshoot(t: Float): Float { val s = 2.2f; val x = t - 1f; return x * x * ((s + 1) * x + s) + 1f }

    /** The selection pill centred on [cx] (pixels), in the pack's finish. */
    private fun drawPill(c: Canvas, cx: Float, wScale: Float, hScale: Float, alpha: Float, stretchDown: Float = 0f) {
        if (alpha <= 0.01f || wScale <= 0.01f) return
        val iw = itemW()
        val h = height.toFloat()
        val inset = 5f.dp
        val bw = iw * 0.94f * wScale
        val fullH = h - 2 * inset - stretchDown
        val bh = fullH * hScale
        val bl = cx - bw / 2f
        val br = cx + bw / 2f
        val bt = inset + (fullH - bh) / 2f
        val bb = bt + bh
        val rr = minOf((bb - bt) / 2f, radius)
        val boost = if (dragging) 0.10f else 0f
        blob.shader = null
        blobEdge.shader = null
        when (pack.surface) {
            Surface.LIQUID, Surface.FROSTED -> {
                blob.shader = LinearGradient(0f, bt, 0f, bb,
                    intArrayOf(Theme.withAlpha(Theme.WHITE, (0.26f + boost) * alpha), Theme.withAlpha(Theme.WHITE, (0.11f + boost) * alpha)), null, Shader.TileMode.CLAMP)
                c.drawRoundRect(bl, bt, br, bb, rr, rr, blob)
                if (pack.surface == Surface.LIQUID) {
                    blobEdge.strokeWidth = 1.1f.dp
                    blobEdge.shader = LinearGradient(bl, bt, br, bb,
                        intArrayOf(Theme.withAlpha(Theme.WHITE, 0.65f * alpha), Theme.withAlpha(Theme.WHITE, 0.05f * alpha), Theme.withAlpha(Theme.WHITE, 0.4f * alpha)),
                        floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
                    c.drawRoundRect(bl, bt, br, bb, rr, rr, blobEdge)
                    glow.shader = RadialGradient(cx, bb, iw, Theme.withAlpha(Theme.accent, 0.35f * alpha), 0, Shader.TileMode.CLAMP)
                    c.drawRoundRect(bl, bt, br, bb, rr, rr, glow)
                }
            }
            Surface.SOLID -> {
                blob.color = Theme.withAlpha(Theme.WHITE, (0.10f + boost) * alpha)
                c.drawRoundRect(bl, bt, br, bb, rr, rr, blob)
            }
            Surface.OUTLINE -> {
                blob.color = Theme.withAlpha(Theme.WHITE, (0.06f + boost) * alpha)
                c.drawRoundRect(bl, bt, br, bb, rr, rr, blob)
                blobEdge.strokeWidth = 1f.dp
                blobEdge.color = Theme.withAlpha(Theme.WHITE, 0.55f * alpha)
                c.drawRoundRect(bl, bt, br, bb, rr, rr, blobEdge)
            }
            Surface.NEON -> {
                blob.color = Theme.withAlpha(Theme.accent, (0.16f + boost) * alpha)
                c.drawRoundRect(bl, bt, br, bb, rr, rr, blob)
                blobEdge.strokeWidth = 1.3f.dp
                blobEdge.color = Theme.withAlpha(Theme.accent, 0.9f * alpha)
                c.drawRoundRect(bl, bt, br, bb, rr, rr, blobEdge)
            }
        }
    }

    private fun cxOf(i: Float) = (i + 0.5f) * itemW()

    /** How strongly each tab looks selected (0..1), so icons and labels follow the motion. */
    private fun selAmount(i: Int): Float = when (motion) {
        DockMotion.FADE, DockMotion.POP, DockMotion.GLOW, DockMotion.RIPPLE, DockMotion.SNAP, DockMotion.GLITCH -> {
            val e = ease(changeT)
            when (i) { to -> e; from -> 1f - e; else -> 0f }.let { if (changeT >= 1f && i == to) 1f else it }
        }
        DockMotion.ELASTIC -> {
            val lo = minOf(lead, trail) - 0.5f; val hi = maxOf(lead, trail) + 0.5f
            val near = (1f - abs(lead - i)).coerceIn(0f, 1f)
            if (i + 0.5f in lo..hi) maxOf(near, 0.35f) else near
        }
        else -> (1f - abs(pos - i)).coerceIn(0f, 1f)
    }

    private fun drawSelection(c: Canvas) {
        val iw = itemW()
        val h = height.toFloat()
        when (motion) {
            DockMotion.MORPH -> {
                val stretch = (abs(vel) * 0.10f).coerceAtMost(0.45f)
                drawPill(c, cxOf(pos), 1f + stretch, 1f, 1f, stretch * 4f.dp)
            }
            DockMotion.SLIDE -> drawPill(c, cxOf(pos), 1f, 1f, 1f)
            DockMotion.UNDERLINE -> {
                val w = iw * 0.34f * (1f + (abs(vel) * 0.12f).coerceAtMost(0.8f))
                val cx = cxOf(pos)
                mark.color = Theme.accent
                c.drawRoundRect(cx - w / 2f, h - 7f.dp, cx + w / 2f, h - 4.5f.dp, 2f.dp, 2f.dp, mark)
            }
            DockMotion.DOT -> {
                val span = target - startPos
                val p = if (abs(span) < 0.001f) 1f else ((pos - startPos) / span).coerceIn(0f, 1f)
                val lift = sin(p * PI.toFloat()) * 11f.dp * (abs(span).coerceAtMost(2f) / 2f + 0.5f)
                mark.color = Theme.accent
                c.drawCircle(cxOf(pos), h - 6.5f.dp - lift, 3f.dp, mark)
            }
            DockMotion.FADE -> {
                val e = ease(changeT)
                if (changeT < 1f) drawPill(c, cxOf(from.toFloat()), 1f, 1f, 1f - e)
                drawPill(c, cxOf(to.toFloat()), 0.92f + 0.08f * e, 0.92f + 0.08f * e, if (changeT < 1f) e else 1f)
            }
            DockMotion.POP -> {
                if (changeT < 1f) {
                    val out = (1f - changeT / 0.45f).coerceIn(0f, 1f)
                    drawPill(c, cxOf(from.toFloat()), out, out, out)
                    val tin = ((changeT - 0.2f) / 0.8f).coerceIn(0f, 1f)
                    val s = overshoot(tin)
                    drawPill(c, cxOf(to.toFloat()), s, s, tin.coerceAtMost(1f))
                } else drawPill(c, cxOf(to.toFloat()), 1f, 1f, 1f)
            }
            DockMotion.ELASTIC -> {
                val lo = minOf(lead, trail); val hi = maxOf(lead, trail)
                val span = hi - lo
                drawPill(c, cxOf((lo + hi) / 2f), 1f + span, 1f - (span * 0.08f).coerceAtMost(0.18f), 1f)
            }
            DockMotion.GLOW -> {
                val e = ease(changeT)
                fun glowAt(i: Int, a: Float) {
                    if (a <= 0.01f) return
                    val cx = cxOf(i.toFloat())
                    glow.shader = RadialGradient(cx, h * 0.42f, iw * 0.62f, Theme.withAlpha(Theme.accent, 0.55f * a), 0, Shader.TileMode.CLAMP)
                    c.drawCircle(cx, h * 0.42f, iw * 0.62f, glow)
                    mark.color = Theme.withAlpha(Theme.accent, 0.9f * a)
                    c.drawRoundRect(cx - 9f.dp, h - 6f.dp, cx + 9f.dp, h - 4f.dp, 1f.dp, 1f.dp, mark)
                }
                if (changeT < 1f) glowAt(from, 1f - e)
                glowAt(to, if (changeT < 1f) e else 1f)
            }
            DockMotion.GLITCH -> {
                val cx = cxOf(to.toFloat())
                if (changeT < 1f) {
                    val j = 1f - changeT
                    val seed = (frame * 7919) % 13 - 6
                    val dx = seed * 0.8f.dp * j
                    val pink = pack.glow[0].takeIf { it != 0 } ?: 0xFFFF3EA5.toInt()
                    val cyan = pack.glow[1].takeIf { it != 0 } ?: Theme.accent
                    blob.shader = null
                    val inset = 5f.dp
                    val bw = iw * 0.94f
                    blob.color = Theme.withAlpha(pink, 0.35f * j)
                    c.drawRect(cx - bw / 2f - dx - 3f.dp * j, inset, cx + bw / 2f - dx - 3f.dp * j, h - inset, blob)
                    blob.color = Theme.withAlpha(cyan, 0.35f * j)
                    c.drawRect(cx - bw / 2f + dx + 3f.dp * j, inset, cx + bw / 2f + dx + 3f.dp * j, h - inset, blob)
                    // a scanline through the new tab
                    mark.color = Theme.withAlpha(Theme.WHITE, 0.5f * j)
                    val y = inset + (h - 2 * inset) * ((frame % 9) / 9f)
                    c.drawRect(cx - bw / 2f, y, cx + bw / 2f, y + 1f.dp, mark)
                    if (changeT < 0.35f) drawPill(c, cxOf(from.toFloat()), 1f, 1f, 1f - changeT / 0.35f)
                }
                drawPill(c, cx, 1f, 1f, 1f)
            }
            DockMotion.ORBIT -> {
                val span = target - startPos
                val p = if (abs(span) < 0.001f) 1f else ((pos - startPos) / span).coerceIn(0f, 1f)
                val cx = cxOf(pos)
                val cy = h * 0.37f - sin(p * PI.toFloat()) * 10f.dp * (abs(span).coerceAtMost(2f) / 2f + 0.4f)
                val r = 17f.dp
                ring.strokeWidth = 1.4f.dp
                ring.color = Theme.withAlpha(Theme.accent, 0.85f)
                c.drawCircle(cx, cy, r, ring)
                val ang = (p * 2f * PI.toFloat()) - PI.toFloat() / 2f
                mark.color = Theme.accent
                c.drawCircle(cx + r * cos(ang), cy + r * sin(ang), 2.6f.dp, mark)
            }
            DockMotion.RIPPLE -> {
                val e = ease(changeT)
                if (changeT < 1f) {
                    drawPill(c, cxOf(from.toFloat()), 1f, 1f, 1f - e)
                    ring.strokeWidth = 2f.dp
                    ring.color = Theme.withAlpha(Theme.accent, 0.55f * (1f - e))
                    c.save(); c.clipPath(pill)
                    c.drawCircle(cxOf(to.toFloat()), h / 2f, iw * 1.4f * e, ring)
                    c.restore()
                }
                drawPill(c, cxOf(to.toFloat()), 0.6f + 0.4f * e, 0.6f + 0.4f * e, if (changeT < 1f) e else 1f)
            }
            DockMotion.SNAP -> {
                val q = (1f - changeT).let { it * it }
                drawPill(c, cxOf(to.toFloat()), 1f + 0.12f * q, 1f - 0.22f * q, 1f)
            }
        }
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val ok = glass && backdrop.draw(c, width, height, pill, 20f.dp, pack.surface == Surface.LIQUID, radius, 15f.dp)
        if (glass) {
            base.color = Theme.withAlpha(Theme.mix(0xFF050A1C.toInt(), pack.bg0, 0.6f), if (ok) 0.34f else 0.80f)
            c.drawRoundRect(rect, radius, radius, base)
        }
        c.drawRoundRect(rect, radius, radius, fill)

        if (customVersion != CustomIcons.version) {
            customVersion = CustomIcons.version
            for (k in items.indices) {
                (custom[k] as? android.graphics.drawable.Animatable)?.stop()
                custom[k] = CustomIcons.load(context, items[k].icon)?.also { d -> d.callback = this }
            }
        }
        drawSelection(c)

        val iw = itemW()
        for (i in items.indices) {
            val it = items[i]
            val x = (i + 0.5f) * iw
            val sel = selAmount(i)
            val scale = 1f + 0.10f * sel + (if (i == selected) bounce * 0.05f else 0f)
            val col = Theme.mix(0xB8DCE2F5.toInt(), if (pack.surface == Surface.NEON || motion == DockMotion.UNDERLINE) Theme.mix(Theme.WHITE, Theme.accent, 0.35f) else Theme.WHITE, sel)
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
        c.drawRoundRect(0.5f, 0.5f, w - 0.5f, h - 0.5f, radius, radius, edge)
    }
}
