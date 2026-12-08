package com.unicosystem.app.ui.lock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.unicosystem.app.core.dp
import com.unicosystem.app.ui.kit.Theme
import kotlin.math.hypot
import kotlin.math.min

/**
 * A 3×3 pattern pad. Draw through the dots; when you lift your finger [onDone] gets the dots in
 * order as "0-4-8-…". Dots skipped over in a straight line are filled in, like Android's own pad.
 * The line is never drawn in [secretMode] (nobody looking over your shoulder sees the shape).
 */
class PatternView(ctx: Context, var secretMode: Boolean = false, val onDone: (String) -> Unit) : View(ctx) {
    private val dots = ArrayList<Int>()
    private var fx = 0f
    private var fy = 0f
    private var drawing = false
    private var errorUntil = 0L
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f.dp }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = 4f.dp }

    override fun onMeasure(w: Int, h: Int) {
        val s = min(MeasureSpec.getSize(w), 300f.dp.toInt())
        setMeasuredDimension(s, s)
    }

    private fun cell() = width / 3f
    private fun cx(i: Int) = cell() * (i % 3 + 0.5f)
    private fun cy(i: Int) = cell() * (i / 3 + 0.5f)

    fun clear() { dots.clear(); drawing = false; invalidate() }

    /** Flash the pattern red and clear it. */
    fun showError() {
        errorUntil = System.currentTimeMillis() + 700
        invalidate()
        postDelayed({ clear() }, 700)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { dots.clear(); errorUntil = 0; drawing = true; parent?.requestDisallowInterceptTouchEvent(true); hit(e.x, e.y) }
            MotionEvent.ACTION_MOVE -> hit(e.x, e.y)
            MotionEvent.ACTION_UP -> {
                drawing = false
                invalidate()
                if (dots.isNotEmpty()) onDone(dots.joinToString("-"))
            }
            MotionEvent.ACTION_CANCEL -> clear()
        }
        fx = e.x; fy = e.y
        invalidate()
        return true
    }

    private fun hit(x: Float, y: Float) {
        val r = cell() * 0.32f
        for (i in 0 until 9) {
            if (i in dots) continue
            if (hypot(x - cx(i), y - cy(i)) <= r) {
                // a dot jumped over in a straight line counts too
                if (dots.isNotEmpty()) {
                    val a = dots.last()
                    val mid = midpoint(a, i)
                    if (mid >= 0 && mid !in dots) dots.add(mid)
                }
                dots.add(i)
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }
    }

    private fun midpoint(a: Int, b: Int): Int {
        val ar = a / 3; val ac = a % 3; val br = b / 3; val bc = b % 3
        if ((ar + br) % 2 != 0 || (ac + bc) % 2 != 0) return -1
        return (ar + br) / 2 * 3 + (ac + bc) / 2
    }

    override fun onDraw(c: Canvas) {
        val err = System.currentTimeMillis() < errorUntil
        val col = if (err) Theme.BAD else Theme.accent
        if (!secretMode || err) {
            line.color = Theme.withAlpha(col, 0.8f)
            for (k in 1 until dots.size) c.drawLine(cx(dots[k - 1]), cy(dots[k - 1]), cx(dots[k]), cy(dots[k]), line)
            if (drawing && dots.isNotEmpty()) c.drawLine(cx(dots.last()), cy(dots.last()), fx, fy, line)
        }
        for (i in 0 until 9) {
            val on = i in dots
            dot.color = if (on && (!secretMode || err)) col else Theme.withAlpha(Theme.WHITE, if (on) 0.95f else 0.55f)
            c.drawCircle(cx(i), cy(i), if (on) 7f.dp else 5f.dp, dot)
            if (on && !secretMode) { ring.color = Theme.withAlpha(col, 0.5f); c.drawCircle(cx(i), cy(i), 16f.dp, ring) }
        }
    }
}
