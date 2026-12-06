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
    SPARK, SPEAKER, MOON, BELL, LINK, CAMERA, CHIP, GRID, TRASH, PLAY, PAUSE, NEXT, PREV,
    // v2
    EXPAND, SNAP, TIMER, MIC, VOLUME, BRIGHTNESS, TOOLS, CONTROL, LOCATION, LOCK, WIFI, BLUETOOTH,
    BATTERY, KEYBOARD, CURSOR, FLASHLIGHT, APPS, INFO, SEARCH, SCREENSHOT, DOWNLOAD, WAVE, PEN, SEND,
    MUSIC, HISTORY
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
            Icon.EXPAND -> {
                path.reset(); path.moveTo(14f, 4f); path.lineTo(20f, 4f); path.lineTo(20f, 10f); c.drawPath(path, p)
                c.drawLine(20f, 4f, 13.5f, 10.5f, p)
                path.reset(); path.moveTo(10f, 20f); path.lineTo(4f, 20f); path.lineTo(4f, 14f); c.drawPath(path, p)
                c.drawLine(4f, 20f, 10.5f, 13.5f, p)
            }
            Icon.SNAP -> {
                rect.set(3f, 4f, 21f, 20f); c.drawRoundRect(rect, 2.5f, 2.5f, p)
                rect.set(12f, 11f, 18.5f, 17f); c.drawRoundRect(rect, 1.5f, 1.5f, p)
            }
            Icon.TIMER -> {
                c.drawCircle(12f, 13.5f, 7.5f, p)
                c.drawLine(12f, 13.5f, 12f, 9.5f, p); c.drawLine(10f, 2.8f, 14f, 2.8f, p); c.drawLine(18f, 6.8f, 19.5f, 5.3f, p)
            }
            Icon.MIC -> {
                rect.set(9f, 3f, 15f, 14f); c.drawRoundRect(rect, 3f, 3f, p)
                rect.set(5.5f, 4.5f, 18.5f, 17.5f); c.drawArc(rect, 0f, 180f, false, p)
                c.drawLine(12f, 17.5f, 12f, 21f, p); c.drawLine(9f, 21f, 15f, 21f, p)
            }
            Icon.VOLUME -> {
                path.reset(); path.moveTo(3.5f, 9.5f); path.lineTo(7.5f, 9.5f); path.lineTo(12f, 5.5f); path.lineTo(12f, 18.5f)
                path.lineTo(7.5f, 14.5f); path.lineTo(3.5f, 14.5f); path.close(); c.drawPath(path, p)
                rect.set(10f, 8f, 18f, 16f); c.drawArc(rect, -50f, 100f, false, p)
                rect.set(9f, 4.5f, 22f, 19.5f); c.drawArc(rect, -50f, 100f, false, p)
            }
            Icon.BRIGHTNESS -> {
                c.drawCircle(12f, 12f, 4f, p)
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    val cs = Math.cos(a).toFloat(); val sn = Math.sin(a).toFloat()
                    c.drawLine(12f + cs * 6.8f, 12f + sn * 6.8f, 12f + cs * 9f, 12f + sn * 9f, p)
                }
            }
            Icon.TOOLS -> {
                rect.set(12.2f, 4.2f, 19.8f, 11.8f); c.drawArc(rect, 160f, 290f, false, p)
                c.drawLine(13.3f, 10.7f, 4.5f, 19.5f, p)
                c.drawLine(16f, 8f, 18.8f, 5.2f, p)
            }
            Icon.CONTROL -> {
                rect.set(2.5f, 7f, 21.5f, 17.5f); c.drawRoundRect(rect, 5f, 5f, p)
                c.drawLine(6.5f, 12.2f, 10.5f, 12.2f, p); c.drawLine(8.5f, 10.2f, 8.5f, 14.2f, p)
                c.drawCircle(15.5f, 11f, 0.9f, p); c.drawCircle(17.8f, 13.5f, 0.9f, p)
            }
            Icon.LOCATION -> {
                path.reset(); path.moveTo(12f, 21f); path.cubicTo(7f, 15.5f, 5f, 12.5f, 5f, 9.5f)
                path.cubicTo(5f, 5.5f, 8.2f, 2.8f, 12f, 2.8f); path.cubicTo(15.8f, 2.8f, 19f, 5.5f, 19f, 9.5f)
                path.cubicTo(19f, 12.5f, 17f, 15.5f, 12f, 21f); path.close(); c.drawPath(path, p)
                c.drawCircle(12f, 9.5f, 2.5f, p)
            }
            Icon.LOCK -> {
                rect.set(5f, 10.5f, 19f, 20.5f); c.drawRoundRect(rect, 2.5f, 2.5f, p)
                rect.set(8f, 3.5f, 16f, 11.5f); c.drawArc(rect, 180f, 180f, false, p)
                c.drawLine(8f, 7.5f, 8f, 10.5f, p); c.drawLine(16f, 7.5f, 16f, 10.5f, p); c.drawLine(12f, 14f, 12f, 17f, p)
            }
            Icon.WIFI -> {
                for (r in floatArrayOf(4f, 8f, 12f)) { rect.set(12f - r, 19f - r, 12f + r, 19f + r); c.drawArc(rect, 225f, 90f, false, p) }
                c.drawCircle(12f, 19f, 0.8f, p)
            }
            Icon.BLUETOOTH -> {
                path.reset(); path.moveTo(7f, 7f); path.lineTo(17f, 16.5f); path.lineTo(12f, 21f); path.lineTo(12f, 3f)
                path.lineTo(17f, 7.5f); path.lineTo(7f, 17f); c.drawPath(path, p)
            }
            Icon.BATTERY -> {
                rect.set(2.5f, 7.5f, 19f, 16.5f); c.drawRoundRect(rect, 2.2f, 2.2f, p)
                c.drawLine(21.3f, 10.5f, 21.3f, 13.5f, p)
                rect.set(5.3f, 10.3f, 11.5f, 13.7f); c.drawRoundRect(rect, 0.8f, 0.8f, p)
            }
            Icon.KEYBOARD -> {
                rect.set(2.5f, 6f, 21.5f, 18f); c.drawRoundRect(rect, 2.5f, 2.5f, p)
                for (x in floatArrayOf(6.5f, 10f, 13.5f, 17f)) { c.drawPoint(x, 9.8f, p) }
                for (x in floatArrayOf(8.2f, 11.8f, 15.4f)) { c.drawPoint(x, 12.2f, p) }
                c.drawLine(8f, 15f, 16f, 15f, p)
            }
            Icon.CURSOR -> {
                path.reset(); path.moveTo(6f, 3.5f); path.lineTo(6f, 19f); path.lineTo(10f, 15f); path.lineTo(13f, 21f)
                path.lineTo(15.5f, 20f); path.lineTo(12.5f, 14f); path.lineTo(18f, 14f); path.close(); c.drawPath(path, p)
            }
            Icon.FLASHLIGHT -> {
                path.reset(); path.moveTo(8f, 3f); path.lineTo(16f, 3f); path.lineTo(16f, 6f); path.lineTo(14f, 10f); path.lineTo(14f, 21f)
                path.lineTo(10f, 21f); path.lineTo(10f, 10f); path.lineTo(8f, 6f); path.close(); c.drawPath(path, p)
                c.drawLine(8f, 6f, 16f, 6f, p); c.drawLine(12f, 13f, 12f, 15.5f, p)
            }
            Icon.APPS -> {
                for (i in 0..1) for (j in 0..1) {
                    rect.set(4f + i * 9f, 4f + j * 9f, 11f + i * 9f, 11f + j * 9f); c.drawRoundRect(rect, 2f, 2f, p)
                }
            }
            Icon.INFO -> {
                c.drawCircle(12f, 12f, 9f, p); c.drawLine(12f, 11f, 12f, 16.5f, p)
                val f = p.style; p.style = Paint.Style.FILL; c.drawCircle(12f, 7.8f, 1.1f, p); p.style = f
            }
            Icon.SEARCH -> { c.drawCircle(10.5f, 10.5f, 6f, p); c.drawLine(15f, 15f, 20.5f, 20.5f, p) }
            Icon.SCREENSHOT -> {
                path.reset()
                path.moveTo(3.5f, 8f); path.lineTo(3.5f, 3.5f); path.lineTo(8f, 3.5f)
                path.moveTo(16f, 3.5f); path.lineTo(20.5f, 3.5f); path.lineTo(20.5f, 8f)
                path.moveTo(20.5f, 16f); path.lineTo(20.5f, 20.5f); path.lineTo(16f, 20.5f)
                path.moveTo(8f, 20.5f); path.lineTo(3.5f, 20.5f); path.lineTo(3.5f, 16f)
                c.drawPath(path, p); c.drawCircle(12f, 12f, 3.2f, p)
            }
            Icon.DOWNLOAD -> {
                c.drawLine(12f, 3.5f, 12f, 15f, p)
                path.reset(); path.moveTo(7f, 10.5f); path.lineTo(12f, 15.5f); path.lineTo(17f, 10.5f); c.drawPath(path, p)
                c.drawLine(4.5f, 20f, 19.5f, 20f, p)
            }
            Icon.WAVE -> {
                val hs = floatArrayOf(3f, 8f, 14f, 8f, 3f)
                for (i in 0 until 5) { val x = 4f + i * 4f; c.drawLine(x, 12f - hs[i] / 2f, x, 12f + hs[i] / 2f, p) }
            }
            Icon.PEN -> {
                path.reset(); path.moveTo(4f, 20f); path.lineTo(5f, 15.5f); path.lineTo(16f, 4.5f); path.lineTo(19.5f, 8f)
                path.lineTo(8.5f, 19f); path.close(); c.drawPath(path, p); c.drawLine(14f, 6.5f, 17.5f, 10f, p)
            }
            Icon.SEND -> {
                path.reset(); path.moveTo(3f, 11f); path.lineTo(21f, 3.5f); path.lineTo(13.5f, 21f); path.lineTo(11f, 13f); path.close()
                c.drawPath(path, p); c.drawLine(11f, 13f, 21f, 3.5f, p)
            }
            Icon.MUSIC -> {
                c.drawLine(9f, 17.5f, 9f, 5f, p); c.drawLine(9f, 5f, 19f, 3f, p); c.drawLine(19f, 3f, 19f, 15.5f, p)
                c.drawCircle(6.8f, 17.5f, 2.3f, p); c.drawCircle(16.8f, 15.5f, 2.3f, p)
            }
            Icon.HISTORY -> {
                rect.set(3.5f, 3.5f, 20.5f, 20.5f); c.drawArc(rect, 200f, 290f, false, p)
                c.drawLine(3.9f, 9.1f, 3.4f, 5.2f, p); c.drawLine(3.9f, 9.1f, 7.6f, 8.2f, p)
                c.drawLine(12f, 8f, 12f, 12f, p); c.drawLine(12f, 12f, 15f, 14f, p)
            }
        }
        p.strokeWidth = sw
        p.style = fill
        c.restore()
    }
}

/** How an animated [IconView] moves. Chosen per icon so it matches what the icon means. */
internal object IconMotion {
    const val FLOAT = 0; const val SPIN = 1; const val WIGGLE = 2; const val PULSE = 3

    fun of(i: Icon): Int = when (i) {
        Icon.RADAR, Icon.SPARK, Icon.BRIGHTNESS, Icon.CHIP, Icon.HISTORY -> SPIN
        Icon.BELL, Icon.SPEAKER, Icon.VOLUME, Icon.MIC, Icon.HAND, Icon.WAVE, Icon.MUSIC -> WIGGLE
        Icon.BOLT, Icon.LOCATION, Icon.CAMERA, Icon.FINGERPRINT, Icon.SHIELD, Icon.TIMER, Icon.FLASHLIGHT -> PULSE
        else -> FLOAT
    }

    /** Applies the transform for time [t] (seconds) around (cx, cy). */
    fun apply(c: Canvas, i: Icon, t: Float, cx: Float, cy: Float, s: Float) {
        when (of(i)) {
            SPIN -> c.rotate((t * 60f) % 360f, cx, cy)
            WIGGLE -> c.rotate(10f * kotlin.math.sin(t * 7f) * (0.5f + 0.5f * kotlin.math.sin(t * 1.3f)), cx, cy + s * 0.3f)
            PULSE -> { val k = 1f + 0.07f * kotlin.math.sin(t * 4.2f); c.scale(k, k, cx, cy) }
            else -> c.translate(0f, s * 0.05f * kotlin.math.sin(t * 2.4f))
        }
    }
}

/**
 * A plain view that shows one [Icon]. With [animated] the icon moves gently (spin / wiggle /
 * pulse / float, by icon). If the user picked a custom GIF or picture for this icon in
 * Settings -> Custom icons, that is shown instead (GIFs play).
 */
class IconView(ctx: Context, icon: Icon = Icon.SPARK, color: Int = Theme.TEXT, sizeDp: Float = 22f, animated: Boolean = false) : View(ctx) {
    var icon: Icon = icon
        set(v) { field = v; custom = null; customVersion = -1; invalidate() }
    var tint: Int = color
        set(v) { field = v; p.color = v; invalidate() }
    var sizeDp: Float = sizeDp
    var animated: Boolean = animated
        set(v) { field = v; invalidate() }
    private val p = Icons.paint(color, 1.8f.dp)
    private var custom: android.graphics.drawable.Drawable? = null
    private var customVersion = -1
    private val t0 = System.nanoTime()

    override fun onMeasure(w: Int, h: Int) {
        val s = (sizeDp + 6f).dp.toInt()
        setMeasuredDimension(resolveSize(s, w), resolveSize(s, h))
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        (custom as? android.graphics.drawable.Animatable)?.stop()
    }

    override fun verifyDrawable(who: android.graphics.drawable.Drawable): Boolean = who === custom || super.verifyDrawable(who)

    override fun onDraw(c: Canvas) {
        if (customVersion != CustomIcons.version) {
            customVersion = CustomIcons.version
            (custom as? android.graphics.drawable.Animatable)?.stop()
            custom = CustomIcons.load(context, icon)?.also { it.callback = this }
        }
        val s = sizeDp.dp
        val cx = width / 2f
        val cy = height / 2f
        val moving = animated && Theme.animated && isAttachedToWindow
        c.save()
        if (moving) IconMotion.apply(c, icon, (System.nanoTime() - t0) / 1e9f, cx, cy, s)
        val d = custom
        if (d != null) {
            val half = (s * 0.62f).toInt()
            d.setBounds((cx - half).toInt(), (cy - half).toInt(), (cx + half).toInt(), (cy + half).toInt())
            d.draw(c)
            (d as? android.graphics.drawable.Animatable)?.let { if (!it.isRunning) it.start() }
        } else Icons.draw(c, icon, cx, cy, s, p)
        c.restore()
        if (moving) postInvalidateOnAnimation()
    }
}

/**
 * User-chosen replacements for built-in icons: a PNG/JPEG/WebP picture or an animated GIF,
 * copied into app storage (files/icons/NAME). Shown by [IconView] and the dock.
 */
object CustomIcons {
    @Volatile var version = 0
        private set

    /** Icons the user can replace (the ones visible in the dock and on Home). */
    val replaceable = listOf(Icon.HOME, Icon.DEVICES, Icon.TOOLS, Icon.CONTROL, Icon.ISLAND, Icon.MENU,
        Icon.CLIPBOARD, Icon.SCREEN, Icon.FILES, Icon.HAND, Icon.SHARE, Icon.DISPLAY)

    private fun dir(ctx: Context) = java.io.File(ctx.filesDir, "icons").also { it.mkdirs() }
    fun file(ctx: Context, i: Icon) = java.io.File(dir(ctx), i.name)
    fun has(ctx: Context, i: Icon) = file(ctx, i).let { it.exists() && it.length() > 0 }

    fun load(ctx: Context, i: Icon): android.graphics.drawable.Drawable? {
        val f = file(ctx, i)
        if (!f.exists() || f.length() == 0L) return null
        return try {
            android.graphics.ImageDecoder.decodeDrawable(android.graphics.ImageDecoder.createSource(f)) { dec, info, _ ->
                // keep memory small: icons never need more than 192 px
                val m = maxOf(info.size.width, info.size.height)
                if (m > 192) dec.setTargetSize(info.size.width * 192 / m, info.size.height * 192 / m)
            }
        } catch (_: Throwable) { null }
    }

    fun set(ctx: Context, i: Icon, uri: android.net.Uri): Boolean = try {
        ctx.contentResolver.openInputStream(uri)?.use { inp ->
            val tmp = java.io.File(dir(ctx), i.name + ".tmp")
            tmp.outputStream().use { out ->
                val buf = ByteArray(16384); var total = 0L
                while (true) { val n = inp.read(buf); if (n < 0) break; total += n; if (total > 8L * 1024 * 1024) throw IllegalStateException("too big"); out.write(buf, 0, n) }
            }
            tmp.renameTo(file(ctx, i))
        }
        version++
        true
    } catch (_: Throwable) { false }

    fun clear(ctx: Context, i: Icon) { file(ctx, i).delete(); version++ }
    fun clearAll(ctx: Context) { dir(ctx).listFiles()?.forEach { it.delete() }; version++ }
}
