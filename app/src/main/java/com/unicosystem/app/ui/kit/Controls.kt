package com.unicosystem.app.ui.kit

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.Choreographer
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.unicosystem.app.core.Metrics
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.sp
import kotlin.math.abs

/** iOS-style switch: the knob has spring physics and stretches while it travels (Liquid mode). */
class GlassSwitch(ctx: Context) : View(ctx), Choreographer.FrameCallback {
    var checked = false
        private set
    var onChange: ((Boolean) -> Unit)? = null

    private var pos = 0f
    private var vel = 0f
    private var running = false
    private var lastNs = 0L
    private var pressed2 = false
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    init { isClickable = true }

    fun set(on: Boolean, animate: Boolean = false) {
        checked = on
        if (!animate || !Theme.animated) { pos = if (on) 1f else 0f; vel = 0f; invalidate() } else kick()
    }

    override fun onMeasure(w: Int, h: Int) { setMeasuredDimension(Metrics.SWITCH_W.dpi, Metrics.SWITCH_H.dpi) }

    private fun kick() {
        if (running) return
        running = true; lastNs = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun doFrame(ns: Long) {
        if (!running) return
        val dt = if (lastNs == 0L) 0.016f else ((ns - lastNs) / 1e9f).coerceAtMost(0.05f)
        lastNs = ns
        val t = if (checked) 1f else 0f
        val k = 420f
        val c = if (Theme.liquid) 16f else 30f
        vel += (k * (t - pos) - c * vel) * dt
        pos += vel * dt
        invalidate()
        if (abs(t - pos) < 0.002f && abs(vel) < 0.02f) { pos = t; vel = 0f; running = false; invalidate() }
        else Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pressed2 = true; invalidate(); return true }
            MotionEvent.ACTION_UP -> {
                pressed2 = false
                if (e.x in 0f..width.toFloat() && e.y in 0f..height.toFloat()) {
                    checked = !checked
                    performHapticFeedback(if (checked) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.CLOCK_TICK)
                    kick()
                    onChange?.invoke(checked)
                }
                invalidate(); return true
            }
            MotionEvent.ACTION_CANCEL -> { pressed2 = false; invalidate(); return true }
        }
        return super.onTouchEvent(e)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val p = pos.coerceIn(0f, 1f)
        val tr = h / 2f
        track.color = Theme.mix(0x33FFFFFF, Theme.withAlpha(Theme.accent, 0.95f), p)
        c.drawRoundRect(0f, 0f, w, h, tr, tr, track)
        edge.strokeWidth = 1f.dp
        edge.color = Theme.withAlpha(Theme.WHITE, 0.18f + 0.12f * (1f - p))
        c.drawRoundRect(0.5f, 0.5f, w - 0.5f, h - 0.5f, tr, tr, edge)
        val kh = h - 6f.dp
        val stretch = if (Theme.liquid) (abs(vel) * 0.05f).coerceAtMost(0.5f) + (if (pressed2) 0.18f else 0f) else (if (pressed2) 0.10f else 0f)
        val kw = kh * (1f + stretch)
        val travel = w - 3f.dp * 2 - kh
        val left = 3f.dp + travel * p - (kw - kh) * p
        val r = RectF(left, 3f.dp, left + kw, 3f.dp + kh)
        knob.shader = LinearGradient(0f, r.top, 0f, r.bottom, intArrayOf(0xFFFFFFFF.toInt(), 0xFFDDE4FF.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRoundRect(r, kh / 2f, kh / 2f, knob)
    }
}

/** Horizontal slider with a fat glass thumb. [value] is in [min]..[max]. */
class GlassSlider(ctx: Context, val min: Float = 0f, val max: Float = 100f, private val step: Float = 0f) : View(ctx) {
    var value = min
        set(v) { field = clampStep(v); invalidate() }
    var onChange: ((Float, Boolean) -> Unit)? = null
    var format: (Float) -> String = { it.toInt().toString() }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 12f.sp; typeface = Theme.medium; color = 0xFF0B1230.toInt() }
    private var drag = false

    init { isClickable = true }

    private fun clampStep(v: Float): Float {
        var x = v.coerceIn(min, max)
        if (step > 0f) x = Math.round((x - min) / step) * step + min
        return x.coerceIn(min, max)
    }

    override fun onMeasure(w: Int, h: Int) { setMeasuredDimension(MeasureSpec.getSize(w), Metrics.SLIDER_H.dpi) }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { drag = true; parent?.requestDisallowInterceptTouchEvent(true); upd(e.x); invalidate(); return true }
            MotionEvent.ACTION_MOVE -> { upd(e.x); return true }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { drag = false; invalidate(); return true }
        }
        return super.onTouchEvent(e)
    }

    private fun upd(x: Float) {
        val pad = 18f.dp
        val f = ((x - pad) / (width - 2 * pad)).coerceIn(0f, 1f)
        val nv = clampStep(min + (max - min) * f)
        if (nv != value) {
            value = nv
            onChange?.invoke(nv, true)
        }
    }

    override fun onDraw(c: Canvas) {
        val pad = 18f.dp
        val cy = height / 2f
        val th = 6f.dp
        val w = width - 2 * pad
        val f = if (max > min) (value - min) / (max - min) else 0f
        track.color = Theme.withAlpha(Theme.WHITE, 0.16f)
        c.drawRoundRect(pad, cy - th / 2, pad + w, cy + th / 2, th, th, track)
        fillP.shader = LinearGradient(pad, 0f, pad + w, 0f, Theme.withAlpha(Theme.accent, 0.55f), Theme.accent, Shader.TileMode.CLAMP)
        c.drawRoundRect(pad, cy - th / 2, pad + w * f, cy + th / 2, th, th, fillP)
        val kx = pad + w * f
        val kw = if (drag) 46f.dp else 34f.dp
        val kh = 26f.dp
        val r = RectF(kx - kw / 2, cy - kh / 2, kx + kw / 2, cy + kh / 2)
        knob.shader = LinearGradient(0f, r.top, 0f, r.bottom, intArrayOf(0xFFFFFFFF.toInt(), 0xFFD9E1FF.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRoundRect(r, kh / 2, kh / 2, knob)
        if (drag) c.drawText(format(value), kx, cy + 4.2f.dp, txt)
    }
}

/** Segmented control with a sliding glass selector. */
class Segmented(ctx: Context, private val labels: List<String>) : View(ctx), Choreographer.FrameCallback {
    var selected = 0
        private set
    var onSelect: ((Int) -> Unit)? = null
    private var pos = 0f
    private var vel = 0f
    private var running = false
    private var lastNs = 0L
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sel = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 13f.sp; typeface = Theme.medium }

    init { isClickable = true }

    fun select(i: Int, animate: Boolean = true) {
        selected = i.coerceIn(0, labels.size - 1)
        if (!animate || !Theme.animated) { pos = selected.toFloat(); invalidate() } else kick()
    }

    private fun kick() {
        if (running) return
        running = true; lastNs = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun doFrame(ns: Long) {
        if (!running) return
        val dt = if (lastNs == 0L) 0.016f else ((ns - lastNs) / 1e9f).coerceAtMost(0.05f)
        lastNs = ns
        val t = selected.toFloat()
        vel += (360f * (t - pos) - (if (Theme.liquid) 19f else 30f) * vel) * dt
        pos += vel * dt
        invalidate()
        if (abs(t - pos) < 0.002f && abs(vel) < 0.02f) { pos = t; vel = 0f; running = false; invalidate() }
        else Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onMeasure(w: Int, h: Int) { setMeasuredDimension(MeasureSpec.getSize(w), Metrics.SEGMENT_H.dpi) }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            val i = (e.x / (width.toFloat() / labels.size)).toInt().coerceIn(0, labels.size - 1)
            if (i != selected) { select(i); performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); onSelect?.invoke(i) }
            return true
        }
        return e.actionMasked == MotionEvent.ACTION_DOWN || super.onTouchEvent(e)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = h / 2f
        bg.color = Theme.withAlpha(Theme.WHITE, 0.08f)
        c.drawRoundRect(0f, 0f, w, h, r, r, bg)
        edge.strokeWidth = 1f.dp
        edge.color = Theme.withAlpha(Theme.WHITE, 0.14f)
        c.drawRoundRect(0.5f, 0.5f, w - 0.5f, h - 0.5f, r, r, edge)
        val iw = w / labels.size
        val inset = 4f.dp
        val stretch = if (Theme.liquid) (abs(vel) * 0.06f).coerceAtMost(0.4f) else 0f
        val cx = (pos + 0.5f) * iw
        val bw = iw * (1f + stretch) - inset * 2
        sel.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(Theme.withAlpha(Theme.WHITE, 0.30f), Theme.withAlpha(Theme.WHITE, 0.14f)), null, Shader.TileMode.CLAMP)
        c.drawRoundRect(cx - bw / 2, inset, cx + bw / 2, h - inset, r - inset, r - inset, sel)
        for (i in labels.indices) {
            val near = (1f - abs(pos - i)).coerceIn(0f, 1f)
            text.color = Theme.mix(Theme.TEXT3, Theme.WHITE, near)
            c.drawText(labels[i], (i + 0.5f) * iw, h / 2f + 5f.dp, text)
        }
    }
}

/** Pressable glass button. */
class GlassButton(ctx: Context, text: String, primary: Boolean = false, onClick: () -> Unit = {}) : GlassPanel(ctx) {
    private val tv: TextView = ctx.label(text, 14.5f, Theme.WHITE, Theme.medium, Gravity.CENTER)

    init {
        cornerDp = 22f
        pressable = true
        if (primary) { tint = Theme.accent; density = 1.4f }
        val lp = LayoutParams(MATCH, MATCH)
        addView(tv, lp)
        tv.setPadding(18.dpi, 0, 18.dpi, 0)
        setOnClickListener { onClick() }
    }

    var text: CharSequence
        get() = tv.text
        set(v) { tv.text = v }

    override fun onMeasure(w: Int, h: Int) {
        val hh = Metrics.BUTTON_H.dpi
        super.onMeasure(w, MeasureSpec.makeMeasureSpec(hh, MeasureSpec.EXACTLY))
    }
}

/** Glass row with icon, title, subtitle and an optional trailing view (switch, chevron...). */
class GlassRow(ctx: Context, icon: Icon?, title: String, subtitle: String? = null, trailing: View? = null) : GlassPanel(ctx) {
    val titleView: TextView = ctx.label(title, 15f, Theme.TEXT, Theme.medium)
    val subtitleView: TextView = ctx.label(subtitle ?: "", 12.5f, Theme.TEXT2)
    val iconView: IconView? = icon?.let { IconView(ctx, it, Theme.TEXT, 19f) }
    private val trailingView: View? = trailing

    init {
        cornerDp = 20f
        val row = ctx.hbox()
        row.setPadding(14.dpi, 12.dpi, 12.dpi, 12.dpi)
        if (iconView != null) {
            val holder = GlassPanel(ctx).apply { cornerDp = 14f; density = 0.9f; tint = Theme.accent }
            holder.addView(iconView, LayoutParams(Metrics.ROW_ICON.dpi, Metrics.ROW_ICON.dpi, Gravity.CENTER))
            row.add(holder, w = Metrics.ROW_ICON.dpi, h = Metrics.ROW_ICON.dpi, right = 12)
        }
        val col = ctx.vbox()
        col.add(titleView)
        if (!subtitle.isNullOrEmpty()) col.add(subtitleView, top = 3)
        row.add(col, w = 0, weight = 1f)
        if (trailingView != null) row.add(trailingView, left = 10)
        addView(row, LayoutParams(MATCH, WRAP))
    }

    fun setSubtitle(s: String) {
        subtitleView.text = s
        if (subtitleView.parent == null) (titleView.parent as LinearLayout).add(subtitleView, top = 3)
    }
}

/** Thin read-only progress bar in the glass style. */
class GlassProgress(ctx: Context) : View(ctx) {
    var progress = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onMeasure(w: Int, h: Int) { setMeasuredDimension(MeasureSpec.getSize(w), 8.dpi) }
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        track.color = Theme.withAlpha(Theme.WHITE, 0.16f)
        c.drawRoundRect(0f, 0f, w, h, h, h, track)
        fillP.shader = LinearGradient(0f, 0f, w, 0f, Theme.withAlpha(Theme.accent, 0.6f), Theme.accent, Shader.TileMode.CLAMP)
        c.drawRoundRect(0f, 0f, maxOf(h, w * progress), h, h, h, fillP)
    }
}
