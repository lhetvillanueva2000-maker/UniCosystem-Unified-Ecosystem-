package com.unicosystem.app.ui.kit

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import com.unicosystem.app.core.dp

/** A small still picture of a theme pack: its background, one card and its dock with the selection. */
class ThemePreview(ctx: Context, private val p: ThemePack, var chosen: Boolean) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val r = RectF()

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, (width * 0.78f).toInt())
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val outer = 16f.dp * p.corner.coerceAtLeast(0.4f)
        c.save()
        val clip = android.graphics.Path().apply { addRoundRect(0f, 0f, w, h, outer, outer, android.graphics.Path.Direction.CW) }
        c.clipPath(clip)
        paint.shader = LinearGradient(0f, 0f, 0f, h, p.bg1, p.bg0, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, paint)
        when (p.scenery) {
            Scenery.BLOBS, Scenery.CURTAINS -> for (i in 0 until 3) {
                val col = p.glow[i]; if (col == 0) continue
                val cx = w * (0.2f + i * 0.35f); val cy = h * (0.25f + (i % 2) * 0.25f)
                val rad = if (p.scenery == Scenery.CURTAINS) w * 0.30f else w * 0.45f
                paint.shader = RadialGradient(cx, cy, rad, Theme.withAlpha(col, 0.55f), Color.TRANSPARENT, Shader.TileMode.CLAMP)
                if (p.scenery == Scenery.CURTAINS) c.drawRect(cx - rad * 0.4f, 0f, cx + rad * 0.4f, h, paint) else c.drawCircle(cx, cy, rad, paint)
            }
            Scenery.GRID -> {
                val hz = h * 0.58f
                paint.shader = RadialGradient(w / 2f, hz, w * 0.4f, Theme.withAlpha(p.glow[0], 0.45f), Color.TRANSPARENT, Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, w, h, paint)
                paint.shader = null
                stroke.strokeWidth = 1f; stroke.color = Theme.withAlpha(p.glow[0], 0.45f)
                for (k in -5..5) c.drawLine(w / 2f + k * w * 0.02f, hz, w / 2f + k * w * 0.22f, h, stroke)
                for (n in 1..5) { val z = n / 5f; val y = hz + (h - hz) * z * z; c.drawLine(0f, y, w, y, stroke) }
            }
            Scenery.STARS -> {
                paint.shader = null
                val rnd = java.util.Random(p.id.hashCode().toLong())
                for (i in 0 until 26) { paint.color = Theme.withAlpha(Color.WHITE, 0.3f + rnd.nextFloat() * 0.6f); c.drawCircle(rnd.nextFloat() * w, rnd.nextFloat() * h * 0.8f, 0.6f.dp + rnd.nextFloat() * 0.8f.dp, paint) }
            }
            Scenery.FLAT -> {}
        }
        paint.shader = null

        // one card
        val cr = 10f.dp * p.corner
        r.set(w * 0.10f, h * 0.14f, w * 0.90f, h * 0.48f)
        surface(c, r, cr, 0)
        paint.color = Theme.withAlpha(Color.WHITE, 0.85f)
        c.drawRoundRect(r.left + 10f.dp, r.top + 9f.dp, r.left + w * 0.42f, r.top + 13f.dp, 2f.dp, 2f.dp, paint)
        paint.color = Theme.withAlpha(Color.WHITE, 0.35f)
        c.drawRoundRect(r.left + 10f.dp, r.top + 18f.dp, r.left + w * 0.56f, r.top + 21f.dp, 2f.dp, 2f.dp, paint)

        // the dock
        val dh = h * 0.22f
        r.set(w * 0.08f, h - dh - 8f.dp, w * 0.92f, h - 8f.dp)
        val dr = dh / 2f * (p.corner * 1.6f).coerceAtMost(1f)
        surface(c, r, dr, 0)
        val slot = r.width() / 4f
        val sel = 1
        val sx = r.left + slot * (sel + 0.5f)
        when (p.dock) {
            DockMotion.UNDERLINE -> { paint.color = p.accent; c.drawRect(sx - slot * 0.2f, r.bottom - 5f.dp, sx + slot * 0.2f, r.bottom - 3.5f.dp, paint) }
            DockMotion.DOT -> { paint.color = p.accent; c.drawCircle(sx, r.bottom - 5f.dp, 2f.dp, paint) }
            DockMotion.GLOW -> {
                paint.shader = RadialGradient(sx, r.centerY(), slot * 0.6f, Theme.withAlpha(p.accent, 0.6f), Color.TRANSPARENT, Shader.TileMode.CLAMP)
                c.drawCircle(sx, r.centerY(), slot * 0.6f, paint); paint.shader = null
            }
            DockMotion.ORBIT -> { stroke.strokeWidth = 1.2f.dp; stroke.color = p.accent; c.drawCircle(sx, r.centerY(), dh * 0.34f, stroke) }
            else -> {
                val inset = 3f.dp
                val pr = RectF(sx - slot * 0.46f, r.top + inset, sx + slot * 0.46f, r.bottom - inset)
                val rr = minOf(pr.height() / 2f, dr)
                paint.color = when (p.surface) {
                    Surface.NEON -> Theme.withAlpha(p.accent, 0.25f)
                    else -> Theme.withAlpha(Color.WHITE, 0.20f)
                }
                c.drawRoundRect(pr, rr, rr, paint)
                if (p.surface == Surface.NEON || p.surface == Surface.OUTLINE) {
                    stroke.strokeWidth = 1f.dp; stroke.color = if (p.surface == Surface.NEON) p.accent else Theme.withAlpha(Color.WHITE, 0.6f)
                    c.drawRoundRect(pr, rr, rr, stroke)
                }
            }
        }
        for (i in 0 until 4) {
            paint.color = if (i == sel) Color.WHITE else Theme.withAlpha(Color.WHITE, 0.55f)
            c.drawCircle(r.left + slot * (i + 0.5f), r.centerY(), 2.6f.dp, paint)
        }
        c.restore()
        stroke.strokeWidth = if (chosen) 2.4f.dp else 1f.dp
        stroke.color = if (chosen) p.accent else Theme.withAlpha(Color.WHITE, 0.14f)
        c.drawRoundRect(1f.dp, 1f.dp, w - 1f.dp, h - 1f.dp, outer, outer, stroke)
    }

    private fun surface(c: Canvas, rr: RectF, rad: Float, tint: Int) {
        paint.shader = null
        when (p.surface) {
            Surface.LIQUID -> {
                paint.shader = LinearGradient(rr.left, rr.top, rr.right, rr.bottom, Theme.withAlpha(Color.WHITE, 0.20f), Theme.withAlpha(Color.WHITE, 0.06f), Shader.TileMode.CLAMP)
                c.drawRoundRect(rr, rad, rad, paint); paint.shader = null
                stroke.strokeWidth = 1f.dp; stroke.color = Theme.withAlpha(Color.WHITE, 0.45f)
                c.drawRoundRect(rr, rad, rad, stroke)
            }
            Surface.FROSTED -> {
                paint.color = Theme.withAlpha(Color.WHITE, 0.10f); c.drawRoundRect(rr, rad, rad, paint)
                stroke.strokeWidth = 1f.dp; stroke.color = Theme.withAlpha(Color.WHITE, 0.18f); c.drawRoundRect(rr, rad, rad, stroke)
            }
            Surface.SOLID -> { paint.color = p.surfaceColor; c.drawRoundRect(rr, rad, rad, paint) }
            Surface.OUTLINE -> { stroke.strokeWidth = 1f.dp; stroke.color = Theme.mix(p.surfaceColor, Color.WHITE, 0.3f); c.drawRoundRect(rr, rad, rad, stroke) }
            Surface.NEON -> {
                paint.color = Theme.withAlpha(p.bg1, 0.7f); c.drawRoundRect(rr, rad, rad, paint)
                stroke.strokeWidth = 1.2f.dp; stroke.color = p.accent; c.drawRoundRect(rr, rad, rad, stroke)
            }
        }
        if (tint != 0) { paint.color = Theme.withAlpha(tint, 0.1f); c.drawRoundRect(rr, rad, rad, paint) }
    }
}
