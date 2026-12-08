package com.handsight.engine.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.Choreographer
import android.view.View
import com.handsight.engine.HandSightEngine
import com.handsight.engine.core.HandPose
import com.handsight.engine.core.HandTopology
import com.handsight.engine.core.Handedness
import kotlin.math.max
import kotlin.math.min

/**
 * Draws the tracked hands every vsync (60/90/120 Hz) with landmarks *predicted* to the moment the frame
 * is shown, so the skeleton glides between AI updates instead of stepping.
 */
class HandOverlayView(context: Context) : View(context) {

    var engine: HandSightEngine? = null
    private val frame = HandSightEngine.DrawFrame()
    private var frameTimeNs = 0L
    private var running = false
    private var wasEmpty = false
    private val density = resources.displayMetrics.density

    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val bone = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xB8060A10.toInt() }
    private val pillStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    private val debug = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xD8FFD64F.toInt() }
    private val path = Path()
    private val rect = RectF()

    private val tick = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            frameTimeNs = frameTimeNanos
            engine?.onScreenFrame(frameTimeNanos)
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); running = true; Choreographer.getInstance().postFrameCallback(tick) }
    override fun onDetachedFromWindow() { running = false; Choreographer.getInstance().removeFrameCallback(tick); super.onDetachedFromWindow() }

    private fun color(h: Handedness) = when (h) { Handedness.RIGHT -> 0x3EF0FF; Handedness.LEFT -> 0xFF4FD8; else -> 0xFFD84F }
    private fun argb(rgb: Int, a: Float) = (min(255f, a * 255f).toInt() shl 24) or rgb

    override fun onDraw(canvas: Canvas) {
        val e = engine ?: return
        val cfg = e.config
        e.fillDrawFrame(if (frameTimeNs != 0L) frameTimeNs else System.nanoTime(), frame)
        if (frame.hands.isEmpty() && !cfg.debugOverlay) { wasEmpty = true; return }
        wasEmpty = false
        val w = width.toFloat(); val h = height.toFloat()
        if (cfg.debugOverlay) {
            val c = frame.crop
            debug.strokeWidth = 2 * density; debug.pathEffect = DashPathEffect(floatArrayOf(8 * density, 6 * density), 0f)
            canvas.drawRect(c.x * w, c.y * h, (c.x + c.s) * w, (c.y + c.s) * h, debug)
            debug.pathEffect = null
            small.textSize = 11 * density; small.color = 0xE6FFD64F.toInt(); small.textAlign = Paint.Align.LEFT
            canvas.drawText("AI crop %.2f×  %s%s".format(1f / max(c.s, 0.01f), if (frame.searching) "SEARCH · " else "", frame.profile), c.x * w + 6 * density, c.y * h + 14 * density, small)
            small.textAlign = Paint.Align.CENTER
            debug.color = 0x40FFFFFF
            for (i in 0 until frame.ellipseCount) {
                val o = i * 4
                rect.set((frame.ellipses[o] - frame.ellipses[o + 2]) * w, (frame.ellipses[o + 1] - frame.ellipses[o + 3]) * h, (frame.ellipses[o] + frame.ellipses[o + 2]) * w, (frame.ellipses[o + 1] + frame.ellipses[o + 3]) * h)
                canvas.drawOval(rect, debug)
            }
            debug.color = 0xD8FFD64F.toInt()
        }
        for (d in frame.hands) {
            val p = d.pts
            val rgb = color(d.label)
            val al = if (d.coast) 0.45f else 1f
            val sizePx = d.size * w
            val lw = max(2 * density, min(sizePx * 0.05f, 7 * density))
            if (cfg.showSkeleton) {
                path.reset()
                for (cn in HandTopology.CONNECTIONS) { path.moveTo(p[cn[0] * 2] * w, p[cn[0] * 2 + 1] * h); path.lineTo(p[cn[1] * 2] * w, p[cn[1] * 2 + 1] * h) }
                val dash = if (d.coast) DashPathEffect(floatArrayOf(lw * 1.5f, lw * 1.8f), 0f) else null
                glow.color = argb(rgb, 0.22f * al); glow.strokeWidth = lw * 3.2f; glow.pathEffect = dash
                bone.color = argb(rgb, 0.95f * al); bone.strokeWidth = lw; bone.pathEffect = dash
                canvas.drawPath(path, glow); canvas.drawPath(path, bone)
                for (i in 0 until 21) {
                    val tip = HandTopology.TIPS.indexOf(i)
                    val x = p[i * 2] * w; val y = p[i * 2 + 1] * h
                    if (tip >= 0) {
                        fill.color = if (d.ext[tip] > 0.55f) argb(0xFFFFFF, al) else argb(rgb, 0.35f * al)
                        canvas.drawCircle(x, y, lw * 1.35f, fill)
                        ring.color = argb(rgb, al); ring.strokeWidth = lw * 0.55f
                        canvas.drawCircle(x, y, lw * 1.35f, ring)
                    } else { fill.color = argb(0xFFFFFF, 0.85f * al); canvas.drawCircle(x, y, lw * 0.8f, fill) }
                }
                if (d.pinch > 0.25f) {
                    val ax = p[8] * w; val ay = p[9] * h; val bx = p[16] * w; val by = p[17] * h
                    bone.pathEffect = null
                    bone.color = if (d.pinchOn) argb(0x45F59A, al) else argb(0xFFFFFF, 0.5f * d.pinch * al)
                    bone.strokeWidth = lw * (0.6f + d.pinch)
                    canvas.drawLine(ax, ay, bx, by, bone)
                    if (d.pinchOn) { ring.color = argb(0x45F59A, 0.8f * al); ring.strokeWidth = lw * 0.6f; canvas.drawCircle((ax + bx) / 2, (ay + by) / 2, lw * 2.6f, ring) }
                }
            }
            if (cfg.showLabels) {
                var x0 = 1f; var y0 = 1f; var x1 = 0f
                for (i in 0 until 21) { x0 = min(x0, p[i * 2]); y0 = min(y0, p[i * 2 + 1]); x1 = max(x1, p[i * 2]) }
                val cx = (x0 + x1) / 2 * w
                val fs = max(14 * density, min(sizePx * 0.26f, 22 * density))
                val ty = max(y0 * h - 14 * density, 64 * density)
                val label = if (d.pose == HandPose.NONE) d.pose.emoji else "${d.pose.emoji} ${d.pose.label}"
                text.textSize = fs; text.alpha = (al * 255).toInt()
                val tw = text.measureText(label) + fs * 0.9f
                rect.set(cx - tw / 2, ty - fs * 1.05f, cx + tw / 2, ty + fs * 0.35f)
                pill.alpha = (al * 184).toInt(); canvas.drawRoundRect(rect, fs * 0.5f, fs * 0.5f, pill)
                pillStroke.color = argb(rgb, 0.6f * al); pillStroke.strokeWidth = 1.2f * density
                canvas.drawRoundRect(rect, fs * 0.5f, fs * 0.5f, pillStroke)
                canvas.drawText(label, cx, ty, text)
                small.textSize = 11 * density; small.color = argb(rgb, al)
                val side = when (d.label) { Handedness.RIGHT -> "Right · "; Handedness.LEFT -> "Left · "; else -> "" }
                canvas.drawText("$side#${d.id}${if (d.coast) " · predicting" else ""}", cx, ty - fs * 1.25f, small)
            }
        }
    }
}
