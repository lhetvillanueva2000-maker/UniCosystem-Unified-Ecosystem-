package com.unicosystem.app.feature.aod

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.format.DateFormat
import android.view.View
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.sp
import com.unicosystem.app.ui.kit.Theme
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

val CLOCK_STYLES = listOf("Thin", "Stacked", "Analog", "Neon", "Dot matrix", "Orbit")

/** Six always-on clock faces. [tickMs] is applied by the owner; this view only draws "now". */
class ClockView(ctx: Context) : View(ctx) {
    var style = 0
        set(v) { field = v; requestLayout(); invalidate() }
    var showSeconds = false
        set(v) { field = v; invalidate() }
    var color = Theme.WHITE
        set(v) { field = v; invalidate() }
    var dim = 1f
        set(v) { field = v; invalidate() }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val rect = RectF()
    private val is24 = DateFormat.is24HourFormat(ctx)

    private val digits: Array<Array<String>> = arrayOf(
        arrayOf("01110", "10001", "10011", "10101", "11001", "10001", "01110"),
        arrayOf("00100", "01100", "00100", "00100", "00100", "00100", "01110"),
        arrayOf("01110", "10001", "00001", "00010", "00100", "01000", "11111"),
        arrayOf("11110", "00001", "00001", "01110", "00001", "00001", "11110"),
        arrayOf("00010", "00110", "01010", "10010", "11111", "00010", "00010"),
        arrayOf("11111", "10000", "11110", "00001", "00001", "10001", "01110"),
        arrayOf("00110", "01000", "10000", "11110", "10001", "10001", "01110"),
        arrayOf("11111", "00001", "00010", "00100", "01000", "01000", "01000"),
        arrayOf("01110", "10001", "10001", "01110", "10001", "10001", "01110"),
        arrayOf("01110", "10001", "10001", "01111", "00001", "00010", "01100")
    )

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        val hh = when (style) {
            1 -> (width * 0.78f).toInt()
            2, 5 -> (width * 0.70f).toInt()
            4 -> (width * 0.34f).toInt()
            else -> (width * 0.38f).toInt()
        }
        setMeasuredDimension(width, hh)
    }

    private fun hourText(c: Calendar): String {
        var h = c.get(Calendar.HOUR_OF_DAY)
        if (!is24) { h %= 12; if (h == 0) h = 12 }
        return if (is24) String.format("%02d", h) else h.toString()
    }

    override fun onDraw(cv: Canvas) {
        val c = Calendar.getInstance()
        val hh = hourText(c)
        val mm = String.format("%02d", c.get(Calendar.MINUTE))
        val ss = c.get(Calendar.SECOND) + c.get(Calendar.MILLISECOND) / 1000f
        val col = Theme.withAlpha(color, dim)
        val w = width.toFloat()
        val h = height.toFloat()
        when (style) {
            0 -> thin(cv, hh, mm, c.get(Calendar.SECOND), col, w, h)
            1 -> stacked(cv, hh, mm, col, w, h)
            2 -> analog(cv, c, ss, col, w, h)
            3 -> neon(cv, hh, mm, col, w, h)
            4 -> dots(cv, hh, mm, col, w, h)
            else -> orbit(cv, hh, mm, ss, c, col, w, h)
        }
    }

    private fun thin(c: Canvas, hh: String, mm: String, sec: Int, col: Int, w: Float, h: Float) {
        p.style = Paint.Style.FILL
        p.typeface = Theme.light
        p.color = col
        p.textAlign = Paint.Align.CENTER
        p.textSize = h * 0.92f
        val txt = "$hh:$mm"
        c.drawText(txt, w / 2f, h * 0.80f, p)
        if (showSeconds) {
            p.textSize = h * 0.20f
            p.color = Theme.withAlpha(col, 0.6f)
            c.drawText(String.format("%02d", sec), w / 2f, h * 0.99f, p)
        }
    }

    private fun stacked(c: Canvas, hh: String, mm: String, col: Int, w: Float, h: Float) {
        p.style = Paint.Style.FILL
        p.typeface = Theme.bold
        p.textAlign = Paint.Align.CENTER
        p.textSize = h * 0.52f
        p.color = col
        c.drawText(hh, w / 2f, h * 0.46f, p)
        p.color = Theme.withAlpha(col, 0.55f)
        c.drawText(mm, w / 2f, h * 0.98f, p)
    }

    private fun neon(c: Canvas, hh: String, mm: String, col: Int, w: Float, h: Float) {
        p.typeface = Theme.bold
        p.textAlign = Paint.Align.CENTER
        p.textSize = h * 0.88f
        val txt = "$hh:$mm"
        p.style = Paint.Style.STROKE
        for (i in 4 downTo 1) {
            p.strokeWidth = (1.6f + i * 2.4f).dp
            p.color = Theme.withAlpha(Theme.accent, 0.05f * dim)
            c.drawText(txt, w / 2f, h * 0.80f, p)
        }
        p.strokeWidth = 2f.dp
        p.color = Theme.withAlpha(Theme.mix(Theme.accent, Theme.WHITE, 0.55f), dim)
        c.drawText(txt, w / 2f, h * 0.80f, p)
        p.style = Paint.Style.FILL
    }

    private fun dots(c: Canvas, hh: String, mm: String, col: Int, w: Float, h: Float) {
        val s = "$hh:$mm"
        val cols = s.length * 6 - 1
        val cell = minOf(w * 0.92f / cols, h / 8f)
        val total = cols * cell
        var x0 = (w - total) / 2f
        val y0 = (h - 7 * cell) / 2f
        p.style = Paint.Style.FILL
        for (ch in s) {
            if (ch == ':') {
                p.color = col
                c.drawCircle(x0 + cell * 0.5f, y0 + 2.5f * cell, cell * 0.30f, p)
                c.drawCircle(x0 + cell * 0.5f, y0 + 4.5f * cell, cell * 0.30f, p)
                x0 += cell * 2f
                continue
            }
            val g = digits[(ch - '0').coerceIn(0, 9)]
            for (r in 0 until 7) for (k in 0 until 5) {
                val on = g[r][k] == '1'
                p.color = if (on) col else Theme.withAlpha(color, 0.07f * dim)
                c.drawCircle(x0 + (k + 0.5f) * cell, y0 + (r + 0.5f) * cell, cell * 0.36f, p)
            }
            x0 += cell * 6f
        }
    }

    private fun analog(c: Canvas, cal: Calendar, ss: Float, col: Int, w: Float, h: Float) {
        val r = minOf(w, h) / 2f - 6f.dp
        val cx = w / 2f
        val cy = h / 2f
        line.color = Theme.withAlpha(color, 0.18f * dim)
        line.strokeWidth = 1.5f.dp
        c.drawCircle(cx, cy, r, line)
        for (i in 0 until 12) {
            val a = i * PI / 6
            val long = i % 3 == 0
            line.color = Theme.withAlpha(color, (if (long) 0.9f else 0.35f) * dim)
            line.strokeWidth = (if (long) 3f else 1.6f).dp
            val r1 = r - (if (long) 14f else 8f).dp
            c.drawLine((cx + r1 * sin(a)).toFloat(), (cy - r1 * cos(a)).toFloat(), (cx + (r - 3f.dp) * sin(a)).toFloat(), (cy - (r - 3f.dp) * cos(a)).toFloat(), line)
        }
        val min = cal.get(Calendar.MINUTE) + ss / 60f
        val hour = (cal.get(Calendar.HOUR) % 12) + min / 60f
        hand(c, cx, cy, hour / 12f, r * 0.50f, 6f.dp, col)
        hand(c, cx, cy, min / 60f, r * 0.78f, 4f.dp, col)
        if (showSeconds) hand(c, cx, cy, ss / 60f, r * 0.86f, 1.8f.dp, Theme.withAlpha(Theme.accent, dim))
        p.style = Paint.Style.FILL
        p.color = col
        c.drawCircle(cx, cy, 5f.dp, p)
    }

    private fun hand(c: Canvas, cx: Float, cy: Float, f: Float, len: Float, wd: Float, col: Int) {
        val a = f * 2 * PI
        line.color = col
        line.strokeWidth = wd
        c.drawLine(cx, cy, (cx + len * sin(a)).toFloat(), (cy - len * cos(a)).toFloat(), line)
    }

    private fun orbit(c: Canvas, hh: String, mm: String, ss: Float, cal: Calendar, col: Int, w: Float, h: Float) {
        val r = minOf(w, h) / 2f - 10f.dp
        val cx = w / 2f
        val cy = h / 2f
        line.strokeWidth = 2f.dp
        line.color = Theme.withAlpha(color, 0.14f * dim)
        c.drawCircle(cx, cy, r, line)
        rect.set(cx - r, cy - r, cx + r, cy + r)
        val min = cal.get(Calendar.MINUTE) + ss / 60f
        line.color = Theme.withAlpha(Theme.accent, 0.9f * dim)
        line.strokeWidth = 4f.dp
        c.drawArc(rect, -90f, min / 60f * 360f, false, line)
        val a = (min / 60f) * 2 * PI
        p.style = Paint.Style.FILL
        p.color = col
        c.drawCircle((cx + r * sin(a)).toFloat(), (cy - r * cos(a)).toFloat(), 7f.dp, p)
        if (showSeconds) {
            val a2 = (ss / 60f) * 2 * PI
            p.color = Theme.withAlpha(Theme.accent, dim)
            c.drawCircle((cx + (r - 14f.dp) * sin(a2)).toFloat(), (cy - (r - 14f.dp) * cos(a2)).toFloat(), 3.5f.dp, p)
        }
        p.typeface = Theme.light
        p.textAlign = Paint.Align.CENTER
        p.color = col
        p.textSize = r * 0.62f
        c.drawText("$hh:$mm", cx, cy + r * 0.20f, p)
    }
}
