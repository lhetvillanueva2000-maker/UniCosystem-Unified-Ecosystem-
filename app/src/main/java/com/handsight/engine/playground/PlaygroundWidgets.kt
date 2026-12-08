package com.handsight.engine.playground

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import com.handsight.engine.core.HandPose
import com.handsight.engine.core.HandState
import com.handsight.engine.core.Handedness
import kotlin.math.min

internal object Ui {
    const val BG = 0xFF05070B.toInt()
    const val PANEL = 0xDB0A0E15.toInt()
    const val PANEL2 = 0xEB121823.toInt()
    const val LINE = 0x17FFFFFF
    const val TXT = 0xFFEAF0F8.toInt()
    const val MUT = 0xFF8A96AA.toInt()
    const val ACC = 0xFF3EF0FF.toInt()
    const val ACC2 = 0xFFFF4FD8.toInt()
    const val OK = 0xFF45F59A.toInt()
    const val WARN = 0xFFFFC24B.toInt()
    const val BAD = 0xFFFF5D6C.toInt()

    fun bg(ctx: Context, color: Int, radiusDp: Float, stroke: Int = LINE): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = radiusDp * ctx.resources.displayMetrics.density; setStroke((ctx.resources.displayMetrics.density).toInt().coerceAtLeast(1), stroke) }
}

/** Gesture card: emoji, pose name, hand + confidence, confidence bar, 5 finger-extension bars. Drawn in one pass. */
internal class GestureCardView(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private var hand: HandState? = null
    private var hint: String? = null
    private var hint2: String = ""
    private val emoji = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val name = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.TXT; typeface = Typeface.DEFAULT_BOLD }
    private val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.MUT }
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    init { minimumHeight = (96 * d).toInt() }

    private var bgKey = -1
    private fun setBg(key: Int, stroke: Int) { if (key != bgKey) { bgKey = key; background = Ui.bg(context, Ui.PANEL, 18f, stroke) } }
    fun showHand(h: HandState) { hand = h; hint = null; setBg(h.handedness.ordinal, accent(h, 0x73)); alpha = if (h.predicted) 0.6f else 1f; invalidate() }
    fun showHint(title: String, line1: String, line2: String) {
        val t2 = "$line1\n$line2"
        if (hand == null && hint == title && hint2 == t2) return
        hand = null; hint = title; hint2 = t2; setBg(99, Ui.LINE); alpha = 1f; invalidate()
    }

    private fun accent(h: HandState?, a: Int) = when (h?.handedness) { Handedness.RIGHT -> (a shl 24) or 0x3EF0FF; Handedness.LEFT -> (a shl 24) or 0xFF4FD8; else -> Ui.LINE }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (96 * d).toInt())
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val pad = 12 * d
        emoji.textSize = 36 * d; name.textSize = 16 * d; sub.textSize = 11.5f * d
        val h = hand
        if (h == null) {
            c.drawText("🖐️", pad + 22 * d, 50 * d, emoji)
            c.drawText(hint ?: "", pad + 52 * d, 34 * d, name)
            var y = 54 * d
            for (line in hint2.split("\n")) { c.drawText(line, pad + 52 * d, y, sub); y += 16 * d }
            return
        }
        val col = accent(h, 0xFF)
        c.drawText(h.pose.emoji, pad + 22 * d, 50 * d, emoji)
        val tx = pad + 52 * d
        c.drawText(if (h.pose == HandPose.NONE) "Relaxed / unknown" else h.pose.label, tx, 26 * d, name)
        val extra = if (h.pinching) " · pinching" else if (h.pinch > 0.3f) " · pinch ${(h.pinch * 100).toInt()}%" else ""
        val side = when (h.handedness) { Handedness.RIGHT -> "Right"; Handedness.LEFT -> "Left"; else -> "?" }
        c.drawText("$side hand · ${if (h.predicted) "predicting" else "${(h.poseConfidence * 100).toInt()}%"}$extra", tx, 44 * d, sub)
        val bw = w - tx - pad
        bar.color = 0x14FFFFFF; r.set(tx, 52 * d, tx + bw, 57 * d); c.drawRoundRect(r, 3 * d, 3 * d, bar)
        bar.color = col; r.set(tx, 52 * d, tx + bw * h.poseConfidence.coerceIn(0f, 1f), 57 * d); c.drawRoundRect(r, 3 * d, 3 * d, bar)
        val labels = arrayOf("T", "I", "M", "R", "P")
        val gap = 4 * d; val fw = (w - 2 * pad - 4 * gap) / 5
        sub.textAlign = Paint.Align.CENTER
        for (i in 0 until 5) {
            val x = pad + i * (fw + gap)
            bar.color = 0x12FFFFFF; r.set(x, 64 * d, x + fw, 80 * d); c.drawRoundRect(r, 4 * d, 4 * d, bar)
            val e = h.fingerExtension[i].coerceIn(0f, 1f)
            bar.color = (0xCC shl 24) or (col and 0xFFFFFF); r.set(x, 80 * d - 16 * d * e, x + fw, 80 * d); c.drawRoundRect(r, 4 * d, 4 * d, bar)
            c.drawText(labels[i], x + fw / 2, 91 * d, sub)
        }
        sub.textAlign = Paint.Align.LEFT
    }
}

/** Track-lock ring with percentage. */
internal class LockRingView(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    var value: Float? = null; set(v) { field = v; invalidate() }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x1AFFFFFF }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.TXT; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    private val r = RectF()
    override fun onDraw(c: Canvas) {
        val s = min(width, height).toFloat(); val sw = 4 * d
        track.strokeWidth = sw; arc.strokeWidth = sw
        r.set(sw, sw, s - sw, s - sw)
        c.drawOval(r, track)
        val v = value
        txt.textSize = 11 * d
        if (v == null) { c.drawText("—", s / 2, s / 2 + 4 * d, txt); return }
        arc.color = if (v > 0.95f) Ui.OK else if (v > 0.85f) Ui.WARN else Ui.BAD
        c.drawArc(r, -90f, 360f * v, false, arc)
        c.drawText("${(v * 100).toInt()}%", s / 2, s / 2 + 4 * d, txt)
    }
}
