package com.unicosystem.app.ui.kit

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import com.unicosystem.app.core.dp

/** Hand-drawn line icons (no vector assets, no icon library). All drawn inside a [s]-sized square. */
enum class Icon {
    HOME, DEVICES, DISPLAY, ISLAND, MENU, RADAR, MODULES, CLIPBOARD, SCREEN, FILES, HAND, FINGERPRINT,
    SHARE, BOLT, SLIDERS, CHECK, CLOSE, BACK, SQUARE, RECENTS, CHEVRON, PLUS, PHONE, TABLET, SHIELD,
    SPARK, SPEAKER, MOON, BELL, LINK, CAMERA, CHIP, GRID, TRASH, PLAY, PAUSE, NEXT, PREV
}

object Icons {
    private val rect = RectF()
    private val path = Path()

    fun paint(color: Int, width: Float): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        this.color = color
    }

    /** Draw [icon] centred at (cx, cy) inside a square of side [s]. [p] must be a stroke paint. */
    fun draw(c: Canvas, icon: Icon, cx: Float, cy: Float, s: Float, p: Paint) {
        val u = s / 24f
        c.save()
        c.translate(cx - s / 2f, cy - s / 2f)
        c.scale(u, u)
        val sw = p.strokeWidth
        p.strokeWidth = sw / u
        val fill = p.style
        when (icon) {
            Icon.HOME -> {
                path.reset(); path.moveTo(3.5f, 11f); path.lineTo(12f, 3.8f); path.lineTo(20.5f, 11f)
                c.drawPath(path, p)
                path.reset(); path.moveTo(5.5f, 9.5f); path.lineTo(5.5f, 20f); path.lineTo(10f, 20f); path.lineTo(10f, 14f)
                path.lineTo(14f, 14f); path.lineTo(14f, 20f); path.lineTo(18.5f, 20f); path.lineTo(18.5f, 9.5f)
                c.drawPath(path, p)
            }
            Icon.DEVICES -> {
                rect.set(2.5f, 5f, 16f, 15.5f); c.drawRoundRect(rect, 2.2f, 2.2f, p)
                rect.set(15f, 9f, 21.5f, 20.5f); c.drawRoundRect(rect, 1.8f, 1.8f, p)
                c.drawLine(6f, 19f, 12.5f, 19f, p)
            }
            Icon.DISPLAY -> {
                rect.set(6f, 2.5f, 18f, 21.5f); c.drawRoundRect(rect, 3f, 3f, p)
                c.drawCircle(12f, 8f, 1.2f, p)
                c.drawLine(9.5f, 13f, 14.5f, 13f, p)
                c.drawLine(10.5f, 16f, 13.5f, 16f, p)
            }
            Icon.ISLAND -> {
                rect.set(2.5f, 8f, 21.5f, 16f); c.drawRoundRect(rect, 4f, 4f, p)
                c.drawCircle(8f, 12f, 1.3f, p)
                c.drawLine(12f, 12f, 18f, 12f, p)
            }
            Icon.MENU -> {
                c.drawLine(4f, 7f, 20f, 7f, p); c.drawLine(4f, 12f, 20f, 12f, p); c.drawLine(4f, 17f, 20f, 17f, p)
            }
            Icon.RADAR -> {
                c.drawCircle(12f, 12f, 9f, p); c.drawCircle(12f, 12f, 5.2f, p)
                val f = p.style; p.style = Paint.Style.FILL; c.drawCircle(12f, 12f, 1.6f, p); p.style = f
                c.drawLine(12f, 12f, 18.4f, 5.6f, p)
            }
            Icon.MODULES -> {
                rect.set(3.5f, 3.5f, 10.5f, 10.5f); c.drawRoundRect(rect, 2f, 2f, p)
                rect.set(13.5f, 3.5f, 20.5f, 10.5f); c.drawRoundRect(rect, 2f, 2f, p)
                rect.set(3.5f, 13.5f, 10.5f, 20.5f); c.drawRoundRect(rect, 2f, 2f, p)
                rect.set(13.5f, 13.5f, 20.5f, 20.5f); c.drawRoundRect(rect, 2f, 2f, p)
            }
            Icon.CLIPBOARD -> {
                rect.set(5f, 4.5f, 19f, 21f); c.drawRoundRect(rect, 2.5f, 2.5f, p)
                rect.set(8.5f, 2.5f, 15.5f, 6.5f); c.drawRoundRect(rect, 1.6f, 1.6f, p)
                c.drawLine(8.5f, 11.5f, 15.5f, 11.5f, p); c.drawLine(8.5f, 15.5f, 13f, 15.5f, p)
            }
            Icon.SCREEN -> {
                rect.set(2.5f, 4f, 21.5f, 16f); c.drawRoundRect(rect, 2.4f, 2.4f, p)
                c.drawLine(8f, 20f, 16f, 20f, p); c.drawLine(12f, 16f, 12f, 20f, p)
            }
            Icon.FILES -> {
                path.reset(); path.moveTo(3.5f, 6.5f); path.lineTo(9f, 6.5f); path.lineTo(11f, 9f); path.lineTo(20.5f, 9f)
                path.lineTo(20.5f, 19f); path.lineTo(3.5f, 19f); path.close(); c.drawPath(path, p)
            }
            Icon.HAND -> {
                path.reset(); path.moveTo(8f, 12.5f); path.lineTo(8f, 5f)
                c.drawPath(path, p)
                c.drawLine(11f, 11f, 11f, 3.8f, p); c.drawLine(14f, 11f, 14f, 4.8f, p); c.drawLine(17f, 12f, 17f, 7f, p)
                path.reset(); path.moveTo(8f, 12.5f); path.lineTo(5.5f, 10.5f)
                path.cubicTo(4.5f, 10f, 3.8f, 11.4f, 4.7f, 12.4f); path.lineTo(8.4f, 18.4f)
                path.cubicTo(9.4f, 20.2f, 11f, 21f, 12.6f, 21f); path.lineTo(14f, 21f)
                path.cubicTo(16.8f, 21f, 17f, 18.6f, 17f, 17f); path.lineTo(17f, 12f)
                c.drawPath(path, p)
            }
            Icon.FINGERPRINT -> {
                c.drawArc(RectF(4f, 4f, 20f, 20f), 200f, 250f, false, p)
                c.drawArc(RectF(7f, 7f, 17f, 17f), 190f, 240f, false, p)
                c.drawArc(RectF(9.8f, 9.8f, 14.2f, 14.2f), 180f, 260f, false, p)
                c.drawLine(12f, 12f, 12f, 17.5f, p)
            }
            Icon.SHARE -> {
                c.drawLine(12f, 15f, 12f, 3.5f, p); c.drawLine(8f, 7.5f, 12f, 3.5f, p); c.drawLine(16f, 7.5f, 12f, 3.5f, p)
                path.reset(); path.moveTo(5f, 11f); path.lineTo(5f, 20f); path.lineTo(19f, 20f); path.lineTo(19f, 11f); c.drawPath(path, p)
            }
            Icon.BOLT -> {
                path.reset(); path.moveTo(13.5f, 2.5f); path.lineTo(5.5f, 13.5f); path.lineTo(11.5f, 13.5f)
                path.lineTo(10.5f, 21.5f); path.lineTo(18.5f, 10.5f); path.lineTo(12.5f, 10.5f); path.close(); c.drawPath(path, p)
            }
            Icon.SLIDERS -> {
                c.drawLine(4f, 7f, 20f, 7f, p); c.drawLine(4f, 17f, 20f, 17f, p)
                val f = p.style; p.style = Paint.Style.FILL
                c.drawCircle(9f, 7f, 2.4f, p); c.drawCircle(15f, 17f, 2.4f, p); p.style = f
            }
            Icon.CHECK -> { path.reset(); path.moveTo(5f, 12.5f); path.lineTo(10f, 17.5f); path.lineTo(19f, 7f); c.drawPath(path, p) }
            Icon.CLOSE -> { c.drawLine(6f, 6f, 18f, 18f, p); c.drawLine(18f, 6f, 6f, 18f, p) }
            Icon.BACK -> { path.reset(); path.moveTo(15.5f, 5f); path.lineTo(8.5f, 12f); path.lineTo(15.5f, 19f); c.drawPath(path, p) }
            Icon.SQUARE -> { c.drawCircle(12f, 12f, 8f, p) }
            Icon.RECENTS -> { rect.set(5f, 5f, 19f, 19f); c.drawRoundRect(rect, 3f, 3f, p) }
            Icon.CHEVRON -> { path.reset(); path.moveTo(9f, 5f); path.lineTo(16f, 12f); path.lineTo(9f, 19f); c.drawPath(path, p) }
            Icon.PLUS -> { c.drawLine(12f, 5f, 12f, 19f, p); c.drawLine(5f, 12f, 19f, 12f, p) }
            Icon.PHONE -> {
                rect.set(7f, 2.5f, 17f, 21.5f); c.drawRoundRect(rect, 2.6f, 2.6f, p)
                c.drawLine(10.5f, 18.5f, 13.5f, 18.5f, p)
            }
            Icon.TABLET -> {
                rect.set(3f, 4f, 21f, 20f); c.drawRoundRect(rect, 2.6f, 2.6f, p)
                c.drawLine(10.5f, 17f, 13.5f, 17f, p)
            }
            Icon.SHIELD -> {
                path.reset(); path.moveTo(12f, 3f); path.lineTo(19.5f, 6f); path.lineTo(19.5f, 12f)
                path.cubicTo(19.5f, 16.5f, 16f, 19.8f, 12f, 21f); path.cubicTo(8f, 19.8f, 4.5f, 16.5f, 4.5f, 12f)
                path.lineTo(4.5f, 6f); path.close(); c.drawPath(path, p)
                path.reset(); path.moveTo(8.8f, 12f); path.lineTo(11f, 14.2f); path.lineTo(15.4f, 9.6f); c.drawPath(path, p)
            }
            Icon.SPARK -> {
                path.reset(); path.moveTo(12f, 3f); path.cubicTo(12.6f, 8.5f, 15.5f, 11.4f, 21f, 12f)
                path.cubicTo(15.5f, 12.6f, 12.6f, 15.5f, 12f, 21f); path.cubicTo(11.4f, 15.5f, 8.5f, 12.6f, 3f, 12f)
                path.cubicTo(8.5f, 11.4f, 11.4f, 8.5f, 12f, 3f); c.drawPath(path, p)
            }
            Icon.SPEAKER -> {
                rect.set(6f, 2.5f, 18f, 21.5f); c.drawRoundRect(rect, 3f, 3f, p)
                c.drawCircle(12f, 14.5f, 3.4f, p); c.drawCircle(12f, 7.2f, 1.1f, p)
            }
            Icon.MOON -> {
                path.reset(); path.moveTo(19.5f, 14.5f)
                path.cubicTo(18.2f, 15f, 16.9f, 15.3f, 15.5f, 15.3f); path.cubicTo(10.8f, 15.3f, 7.2f, 11.7f, 7.2f, 7f)
                path.cubicTo(7.2f, 5.6f, 7.5f, 4.3f, 8f, 3.2f); path.cubicTo(4.8f, 4.4f, 2.5f, 7.6f, 2.5f, 11.3f)
                path.cubicTo(2.5f, 16.2f, 6.5f, 20.2f, 11.4f, 20.2f); path.cubicTo(15.1f, 20.2f, 18.3f, 17.9f, 19.5f, 14.5f); c.drawPath(path, p)
            }
            Icon.BELL -> {
                path.reset(); path.moveTo(5.5f, 17f); path.lineTo(18.5f, 17f); path.lineTo(17f, 15f); path.lineTo(17f, 10.5f)
                path.cubicTo(17f, 7.5f, 14.8f, 5.5f, 12f, 5.5f); path.cubicTo(9.2f, 5.5f, 7f, 7.5f, 7f, 10.5f); path.lineTo(7f, 15f); path.close()
                c.drawPath(path, p); c.drawArc(RectF(9.8f, 17.6f, 14.2f, 21.6f), 0f, 180f, false, p)
            }
            Icon.LINK -> {
                rect.set(2.5f, 8.5f, 12.5f, 15.5f); c.drawRoundRect(rect, 3.5f, 3.5f, p)
                rect.set(11.5f, 8.5f, 21.5f, 15.5f); c.drawRoundRect(rect, 3.5f, 3.5f, p)
            }
            Icon.CAMERA -> {
                rect.set(2.5f, 7f, 21.5f, 19.5f); c.drawRoundRect(rect, 3f, 3f, p)
                c.drawCircle(12f, 13.2f, 3.6f, p); c.drawLine(8f, 7f, 9.5f, 4.5f, p); c.drawLine(9.5f, 4.5f, 14.5f, 4.5f, p); c.drawLine(14.5f, 4.5f, 16f, 7f, p)
            }
            Icon.CHIP -> {
                rect.set(6f, 6f, 18f, 18f); c.drawRoundRect(rect, 2.4f, 2.4f, p)
                for (t in floatArrayOf(9.5f, 14.5f)) {
                    c.drawLine(t, 2.8f, t, 6f, p); c.drawLine(t, 18f, t, 21.2f, p)
                    c.drawLine(2.8f, t, 6f, t, p); c.drawLine(18f, t, 21.2f, t, p)
                }
            }
            Icon.GRID -> {
                for (i in 0..2) for (j in 0..2) {
                    val f = p.style; p.style = Paint.Style.FILL
                    c.drawCircle(6f + i * 6f, 6f + j * 6f, 1.5f, p); p.style = f
                }
            }
            Icon.TRASH -> {
                c.drawLine(4.5f, 6.5f, 19.5f, 6.5f, p); c.drawLine(9.5f, 6.5f, 9.5f, 4f, p); c.drawLine(9.5f, 4f, 14.5f, 4f, p); c.drawLine(14.5f, 4f, 14.5f, 6.5f, p)
                path.reset(); path.moveTo(6.5f, 6.5f); path.lineTo(7.5f, 20f); path.lineTo(16.5f, 20f); path.lineTo(17.5f, 6.5f); c.drawPath(path, p)
            }
            Icon.PLAY -> { path.reset(); path.moveTo(8f, 5f); path.lineTo(19f, 12f); path.lineTo(8f, 19f); path.close(); c.drawPath(path, p) }
            Icon.PAUSE -> { c.drawLine(9f, 5f, 9f, 19f, p); c.drawLine(15f, 5f, 15f, 19f, p) }
            Icon.NEXT -> { path.reset(); path.moveTo(6f, 5f); path.lineTo(15f, 12f); path.lineTo(6f, 19f); path.close(); c.drawPath(path, p); c.drawLine(18.5f, 5f, 18.5f, 19f, p) }
            Icon.PREV -> { path.reset(); path.moveTo(18f, 5f); path.lineTo(9f, 12f); path.lineTo(18f, 19f); path.close(); c.drawPath(path, p); c.drawLine(5.5f, 5f, 5.5f, 19f, p) }
        }
        p.strokeWidth = sw
        p.style = fill
        c.restore()
    }
}

/** A plain view that shows one [Icon]. */
class IconView(ctx: Context, icon: Icon = Icon.SPARK, color: Int = Theme.TEXT, sizeDp: Float = 22f) : View(ctx) {
    var icon: Icon = icon
        set(v) { field = v; invalidate() }
    var tint: Int = color
        set(v) { field = v; p.color = v; invalidate() }
    var sizeDp: Float = sizeDp
    private val p = Icons.paint(color, 1.8f.dp)

    override fun onMeasure(w: Int, h: Int) {
        val s = (sizeDp + 6f).dp.toInt()
        setMeasuredDimension(resolveSize(s, w), resolveSize(s, h))
    }

    override fun onDraw(c: Canvas) {
        Icons.draw(c, icon, width / 2f, height / 2f, sizeDp.dp, p)
    }
}
