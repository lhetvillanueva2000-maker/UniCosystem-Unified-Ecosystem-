package com.unicosystem.app.ui.kit

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.unicosystem.app.core.Metrics
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.sp

/** Horizontally scrolling single-choice chips. */
class ChipRow(ctx: Context, private val options: List<String>, selected: Int, private val onSelect: (Int) -> Unit) : HorizontalScrollView(ctx) {
    var selected = selected
        private set
    private val row = LinearLayout(ctx)
    private val chips = ArrayList<GlassPanel>()
    private val labels = ArrayList<android.widget.TextView>()

    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        clipToPadding = false
        row.gravity = Gravity.CENTER_VERTICAL
        addView(row, LayoutParams(-2, -2))
        for (i in options.indices) {
            val chip = GlassPanel(ctx).apply { cornerDp = 17f; pressable = true; density = 0.9f }
            val t = ctx.label(options[i], 13f, Theme.TEXT2, Theme.medium, Gravity.CENTER)
            t.setPadding(14.dpi, 0, 14.dpi, 0)
            chip.addView(t, android.widget.FrameLayout.LayoutParams(-2, -1))
            chip.setOnClickListener { select(i, true) }
            row.addView(chip, LinearLayout.LayoutParams(-2, Metrics.CHIP_H.dpi).also { it.rightMargin = 7.dpi })
            chips.add(chip); labels.add(t)
        }
        paint()
    }

    fun select(i: Int, fire: Boolean) {
        selected = i
        paint()
        if (fire) onSelect(i)
    }

    private fun paint() {
        for (i in chips.indices) {
            val on = i == selected
            chips[i].tint = if (on) Theme.accent else 0
            chips[i].density = if (on) 1.7f else 0.9f
            labels[i].setTextColor(if (on) Theme.WHITE else Theme.TEXT2)
        }
    }
}

/** Row of colour dots; [allowWhite] adds a white choice at index -1 (mapped to position 0). */
class ColorDots(ctx: Context, private val allowWhite: Boolean, selected: Int, private val onSelect: (Int) -> Unit) : View(ctx) {
    var selected = selected
        set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.2f.dp; color = Theme.WHITE }

    private fun count() = Theme.accentCount + if (allowWhite) 1 else 0

    override fun onMeasure(w: Int, h: Int) { setMeasuredDimension(MeasureSpec.getSize(w), 42.dpi) }

    private fun colorAt(pos: Int): Int = if (allowWhite) { if (pos == 0) Theme.WHITE else Theme.accentAt(pos - 1) } else Theme.accentAt(pos)
    private fun valueAt(pos: Int): Int = if (allowWhite) pos - 1 else pos

    override fun onDraw(c: Canvas) {
        val n = count()
        val step = minOf(48f.dp, (width - 8f.dp) / n)
        val r = 14f.dp
        for (i in 0 until n) {
            val cx = 4f.dp + r + i * step
            p.color = colorAt(i)
            c.drawCircle(cx, height / 2f, r, p)
            if (valueAt(i) == selected) c.drawCircle(cx, height / 2f, r + 5f.dp, ring)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            val n = count()
            val step = minOf(48f.dp, (width - 8f.dp) / n)
            val i = ((e.x - 4f.dp) / step).toInt().coerceIn(0, n - 1)
            selected = valueAt(i)
            onSelect(selected)
            performClick()
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()
}
