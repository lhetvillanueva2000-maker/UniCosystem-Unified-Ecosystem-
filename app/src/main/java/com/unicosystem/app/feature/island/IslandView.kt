package com.unicosystem.app.feature.island

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.sp
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.Icons
import com.unicosystem.app.ui.kit.Theme
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The island itself, drawn by hand: a black capsule that springs between an idle pill, a compact
 * "live activity" and a fully expanded card. Everything is hit-tested here, so the overlay window
 * only needs to be as big as the largest state.
 */
class IslandView(ctx: Context) : View(ctx), Choreographer.FrameCallback {
    interface Host {
        fun onExpandedChanged(expanded: Boolean)
        fun onAction(card: IslandCard, action: String)
        fun onCycle(dir: Int)
        fun onGesture(kind: String)
    }

    var host: Host? = null
    var card: IslandCard? = null
        set(v) { field = v; retarget(); kick() }
    var cardCount = 0
        set(v) { field = v; invalidate() }
    var cardIndex = 0
    var expanded = false
        private set

    // current geometry (px) with spring velocity
    private var cw = 0f
    private var ch = 0f
    private var vw = 0f
    private var vh = 0f
    private var tw = 0f
    private var th = 0f
    private var running = false
    private var lastNs = 0L
    private var lastDrawMs = 0L

    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokeP = Icons.paint(Theme.WHITE, 2f.dp)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val clip = Path()
    private val hits = ArrayList<Pair<RectF, String>>()

    private var downX = 0f
    private var downY = 0f
    private var downT = 0L
    private var longFired = false
    private val longRunnable = Runnable {
        longFired = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        host?.onGesture("long")
    }

    init { setLayerType(LAYER_TYPE_HARDWARE, null) }

    // ---- geometry ----------------------------------------------------------------------------

    private fun collapsedW(): Float {
        val base = IslandConfig.widthDp.dp
        return if (card == null) base else max(base, min(base + 78f.dp, 230f.dp))
    }
    private fun collapsedH(): Float = IslandConfig.heightDp.dp
    private fun expandedW(): Float = min(IslandConfig.expandedWidthDp.dp, width.toFloat() - 8f.dp)
    private fun expandedH(): Float = when (card?.kind) {
        CardKind.MEDIA -> 176f.dp
        CardKind.CALL -> 132f.dp
        else -> 116f.dp
    }

    fun setExpanded(e: Boolean) {
        if (expanded == e) return
        expanded = e
        retarget()
        host?.onExpandedChanged(e)
        kick()
    }

    private fun retarget() {
        if (card == null && !IslandConfig.idleVisible) { tw = 0f; th = 0f }
        else if (expanded && card != null) { tw = expandedW(); th = expandedH() }
        else { tw = collapsedW(); th = collapsedH() }
        if (cw == 0f && ch == 0f && tw > 0f) { cw = tw * 0.55f; ch = th * 0.8f }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { retarget() }

    /** Re-reads size settings (used by the live preview). */
    fun refreshConfig() { retarget(); kick(); invalidate() }

    // ---- animation loop ----------------------------------------------------------------------

    private fun kick() {
        if (running || !isAttachedToWindow) return
        running = true
        lastNs = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onDetachedFromWindow() { running = false; Choreographer.getInstance().removeFrameCallback(this); super.onDetachedFromWindow() }

    override fun doFrame(ns: Long) {
        if (!running) return
        val dt = if (lastNs == 0L) 0.016f else ((ns - lastNs) / 1e9f).coerceAtMost(0.04f)
        lastNs = ns
        val k = 380f
        val zeta = 0.45f + IslandConfig.smooth / 100f * 0.55f
        val c = 2f * zeta * sqrt(k)
        vw += (k * (tw - cw) - c * vw) * dt; cw += vw * dt
        vh += (k * (th - ch) - c * vh) * dt; ch += vh * dt
        invalidate()
        val c0 = card
        val animating = c0 != null && (c0.playing || c0.kind == CardKind.CALL)
        val settled = abs(tw - cw) < 0.4f && abs(th - ch) < 0.4f && abs(vw) < 2f && abs(vh) < 2f
        if (settled) { cw = tw; ch = th; vw = 0f; vh = 0f }
        if (settled && !animating) { running = false; invalidate() } else Choreographer.getInstance().postFrameCallback(this)
    }

    // ---- drawing -----------------------------------------------------------------------------

    private fun lerpProgress(): Float {
        val cwN = collapsedW(); val chN = collapsedH()
        val ew = expandedW(); val eh = expandedH()
        return ((ch - chN) / max(1f, eh - chN)).coerceIn(0f, 1f)
    }

    override fun onDraw(c: Canvas) {
        if (cw < 2f || ch < 2f) return
        hits.clear()
        val left = (width - cw) / 2f
        rect.set(left, 0f, left + cw, ch)
        val r = min(ch / 2f, 36f.dp)
        if (IslandConfig.look == 1) {
            body.shader = LinearGradient(0f, 0f, 0f, ch, 0xF0141A30.toInt(), 0xF00A0E1E.toInt(), Shader.TileMode.CLAMP)
            c.drawRoundRect(rect, r, r, body)
            edge.strokeWidth = 1f.dp
            edge.color = Theme.withAlpha(Theme.WHITE, 0.22f)
            c.drawRoundRect(rect, r, r, edge)
        } else {
            body.shader = null
            body.color = 0xFF000000.toInt()
            c.drawRoundRect(rect, r, r, body)
        }
        val card = card ?: return
        val prog = lerpProgress()
        c.save()
        clip.reset(); clip.addRoundRect(rect, r, r, Path.Direction.CW)
        c.clipPath(clip)
        if (prog < 0.55f) {
            val a = (1f - prog / 0.55f).coerceIn(0f, 1f)
            drawCollapsed(c, card, left, a)
        }
        if (prog > 0.35f) {
            val a = ((prog - 0.35f) / 0.65f).coerceIn(0f, 1f)
            drawExpanded(c, card, left, a)
        }
        c.restore()
        // paging dots
        if (cardCount > 1 && prog > 0.9f) {
            val y = ch - 7f.dp
            val total = cardCount * 8f.dp
            var x = width / 2f - total / 2f + 4f.dp
            for (i in 0 until cardCount) {
                fillP.color = Theme.withAlpha(Theme.WHITE, if (i == cardIndex) 0.9f else 0.28f)
                c.drawCircle(x, y, 2.2f.dp, fillP)
                x += 8f.dp
            }
        }
    }

    private fun icon(c: Canvas, card: IslandCard, cx: Float, cy: Float, size: Float, alpha: Float) {
        val art = card.art ?: card.icon
        if (art != null) {
            val sh = BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val m = Matrix()
            val s = size / min(art.width, art.height).toFloat()
            m.setScale(s, s)
            m.postTranslate(cx - size / 2f - (art.width * s - size) / 2f, cy - size / 2f - (art.height * s - size) / 2f)
            sh.setLocalMatrix(m)
            fillP.shader = sh
            fillP.alpha = (alpha * 255).toInt()
            val rr = if (card.kind == CardKind.MEDIA) size * 0.22f else size / 2f
            c.drawRoundRect(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f, rr, rr, fillP)
            fillP.shader = null
            fillP.alpha = 255
            return
        }
        val g = when (card.kind) {
            CardKind.CALL -> Icon.PHONE
            CardKind.MEDIA -> Icon.PLAY
            CardKind.CHARGING -> Icon.BOLT
            CardKind.BLUETOOTH -> Icon.LINK
            CardKind.ECO -> Icon.SPARK
            CardKind.NOTIF -> Icon.BELL
            CardKind.TEST -> Icon.SPARK
        }
        strokeP.color = Theme.withAlpha(if (card.kind == CardKind.CHARGING) Theme.GOOD else if (card.kind == CardKind.CALL) Theme.GOOD else Theme.WHITE, alpha)
        strokeP.strokeWidth = 1.9f.dp
        Icons.draw(c, g, cx, cy, size * 0.78f, strokeP)
    }

    private fun drawCollapsed(c: Canvas, card: IslandCard, left: Float, a: Float) {
        val cy = ch / 2f
        icon(c, card, left + 18f.dp, cy, 22f.dp, a)
        val rx = left + cw - 16f.dp
        text.typeface = Theme.medium
        text.textSize = 13f.sp
        when (card.kind) {
            CardKind.MEDIA -> equalizer(c, rx - 18f.dp, cy, card.playing, a)
            CardKind.CHARGING -> {
                text.color = Theme.withAlpha(Theme.GOOD, a)
                text.textAlign = Paint.Align.RIGHT
                c.drawText(card.title, rx, cy + 4.5f.dp, text)
            }
            CardKind.CALL -> {
                text.color = Theme.withAlpha(Theme.GOOD, a)
                text.textAlign = Paint.Align.RIGHT
                c.drawText(callText(card), rx, cy + 4.5f.dp, text)
            }
            CardKind.ECO, CardKind.TEST -> {
                fillP.color = Theme.withAlpha(Theme.accent, a)
                c.drawCircle(rx - 4f.dp, cy, 4f.dp, fillP)
            }
            else -> {
                if (card.title.isNotEmpty() && cw > 150f.dp) {
                    text.color = Theme.withAlpha(Theme.WHITE, 0.8f * a)
                    text.textAlign = Paint.Align.LEFT
                    val avail = cw - 18f.dp - 22f.dp - 30f.dp
                    val t = TextUtils.ellipsize(card.title, text, avail, TextUtils.TruncateAt.END).toString()
                    c.drawText(t, left + 36f.dp, cy + 4.5f.dp, text)
                }
            }
        }
    }

    private fun callText(card: IslandCard): String {
        if (card.ringing) return "Ringing"
        val s = ((System.currentTimeMillis() - card.startedAt) / 1000).coerceAtLeast(0)
        return String.format("%d:%02d", s / 60, s % 60)
    }

    private fun equalizer(c: Canvas, cx: Float, cy: Float, playing: Boolean, a: Float) {
        val t = SystemClock.uptimeMillis() / 1000f
        fillP.color = Theme.withAlpha(Theme.accent, a)
        for (i in 0 until 4) {
            val hgt = if (playing) 5f.dp + 10f.dp * (0.5f + 0.5f * sin(t * (5f + i * 1.7f) + i)) else 4f.dp
            val x = cx - 12f.dp + i * 7f.dp
            c.drawRoundRect(x - 2f.dp, cy - hgt / 2f, x + 2f.dp, cy + hgt / 2f, 2f.dp, 2f.dp, fillP)
        }
    }

    private fun drawExpanded(c: Canvas, card: IslandCard, left: Float, a: Float) {
        val pad = 20f.dp
        val l = left + pad
        val rgt = left + cw - pad
        when (card.kind) {
            CardKind.MEDIA -> {
                icon(c, card, l + 36f.dp, 22f.dp + 36f.dp - 2f.dp, 72f.dp, a)
                val tx = l + 72f.dp + 14f.dp
                titleBlock(c, card, tx, 34f.dp, rgt - tx - 34f.dp, a)
                equalizer(c, rgt - 12f.dp, 30f.dp, card.playing, a)
                // progress
                val py = 112f.dp
                fillP.color = Theme.withAlpha(Theme.WHITE, 0.22f * a)
                c.drawRoundRect(l, py, rgt, py + 4f.dp, 2f.dp, 2f.dp, fillP)
                if (card.progress >= 0f) {
                    fillP.color = Theme.withAlpha(Theme.WHITE, 0.92f * a)
                    c.drawRoundRect(l, py, l + (rgt - l) * card.progress.coerceIn(0f, 1f), py + 4f.dp, 2f.dp, 2f.dp, fillP)
                }
                val cy = 144f.dp
                val mid = (l + rgt) / 2f
                control(c, Icon.PREV, mid - 78f.dp, cy, "prev", a)
                control(c, if (card.playing) Icon.PAUSE else Icon.PLAY, mid, cy, "toggle", a)
                control(c, Icon.NEXT, mid + 78f.dp, cy, "next", a)
            }
            CardKind.CALL -> {
                icon(c, card, l + 28f.dp, 38f.dp, 56f.dp, a)
                titleBlock(c, card, l + 70f.dp, 30f.dp, rgt - l - 70f.dp, a, overrideSub = if (card.ringing) "Incoming call" else callText(card))
                val cy = 100f.dp
                if (card.ringing) {
                    pill(c, rgt - 128f.dp, cy, 56f.dp, Theme.BAD, "decline", Icon.CLOSE, a)
                    pill(c, rgt - 52f.dp, cy, 56f.dp, Theme.GOOD, "accept", Icon.PHONE, a)
                } else pill(c, rgt - 52f.dp, cy, 56f.dp, Theme.BAD, "end", Icon.CLOSE, a)
            }
            CardKind.CHARGING -> {
                val cx = l + 34f.dp
                val cy = 54f.dp
                val pct = card.progress.coerceIn(0f, 1f)
                strokeP.strokeWidth = 5f.dp
                strokeP.color = Theme.withAlpha(Theme.WHITE, 0.18f * a)
                c.drawCircle(cx, cy, 28f.dp, strokeP)
                strokeP.color = Theme.withAlpha(Theme.GOOD, a)
                rect.set(cx - 28f.dp, cy - 28f.dp, cx + 28f.dp, cy + 28f.dp)
                c.drawArc(rect, -90f, 360f * pct, false, strokeP)
                text.typeface = Theme.medium; text.textSize = 15f.sp; text.textAlign = Paint.Align.CENTER
                text.color = Theme.withAlpha(Theme.WHITE, a)
                c.drawText(card.title, cx, cy + 5.5f.dp, text)
                val tx = l + 86f.dp
                text.textAlign = Paint.Align.LEFT; text.textSize = 18f.sp; text.typeface = Theme.bold
                c.drawText(if (card.subtitle.isNotEmpty()) card.subtitle else "Charging", tx, 50f.dp, text)
            }
            else -> {
                icon(c, card, l + 24f.dp, 46f.dp, 48f.dp, a)
                titleBlock(c, card, l + 62f.dp, 30f.dp, rgt - l - 62f.dp, a, lines = 2)
            }
        }
    }

    private fun titleBlock(c: Canvas, card: IslandCard, x: Float, y: Float, w: Float, a: Float, lines: Int = 1, overrideSub: String? = null) {
        text.typeface = Theme.bold
        text.textSize = 17f.sp
        text.color = Theme.withAlpha(Theme.WHITE, a)
        text.textAlign = Paint.Align.LEFT
        val t = TextUtils.ellipsize(card.title, text, w, TextUtils.TruncateAt.END).toString()
        c.drawText(t, x, y + 6f.dp, text)
        val sub = overrideSub ?: card.subtitle
        if (sub.isNotEmpty()) {
            text.typeface = Theme.regular
            text.textSize = 14f.sp
            text.color = Theme.withAlpha(Theme.WHITE, 0.62f * a)
            if (lines <= 1) {
                c.drawText(TextUtils.ellipsize(sub, text, w, TextUtils.TruncateAt.END).toString(), x, y + 28f.dp, text)
            } else {
                val sl = StaticLayout.Builder.obtain(sub, 0, sub.length, text, w.toInt().coerceAtLeast(10))
                    .setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END).build()
                c.save(); c.translate(x, y + 14f.dp); sl.draw(c); c.restore()
            }
        }
    }

    private fun control(c: Canvas, icon: Icon, cx: Float, cy: Float, action: String, a: Float) {
        fillP.style = Paint.Style.FILL
        strokeP.color = Theme.withAlpha(Theme.WHITE, a)
        strokeP.strokeWidth = 2.2f.dp
        val old = strokeP.style
        strokeP.style = Paint.Style.FILL_AND_STROKE
        Icons.draw(c, icon, cx, cy, 26f.dp, strokeP)
        strokeP.style = old
        hits.add(RectF(cx - 30f.dp, cy - 26f.dp, cx + 30f.dp, cy + 26f.dp) to action)
    }

    private fun pill(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, action: String, icon: Icon, a: Float) {
        fillP.color = Theme.withAlpha(col, a)
        c.drawRoundRect(cx - size / 2f, cy - size * 0.34f, cx + size / 2f, cy + size * 0.34f, size * 0.34f, size * 0.34f, fillP)
        strokeP.color = Theme.withAlpha(Theme.WHITE, a)
        strokeP.strokeWidth = 2.2f.dp
        Icons.draw(c, icon, cx, cy, 24f.dp, strokeP)
        hits.add(RectF(cx - size / 2f, cy - size * 0.4f, cx + size / 2f, cy + size * 0.4f) to action)
    }

    // ---- touch -------------------------------------------------------------------------------

    private fun insideIsland(x: Float, y: Float): Boolean {
        val left = (width - cw) / 2f
        return x >= left - 6f.dp && x <= left + cw + 6f.dp && y >= 0f && y <= ch + 6f.dp
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!insideIsland(e.x, e.y)) return false
                downX = e.x; downY = e.y; downT = SystemClock.uptimeMillis(); longFired = false
                postDelayed(longRunnable, 480)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(e.x - downX) > 14f.dp || abs(e.y - downY) > 14f.dp) removeCallbacks(longRunnable)
                return true
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longRunnable)
                if (longFired) return true
                val dx = e.x - downX
                val dy = e.y - downY
                val c = card
                when {
                    abs(dx) > 44f.dp && abs(dx) > abs(dy) -> {
                        if (IslandConfig.haptics) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        host?.onCycle(if (dx < 0) 1 else -1)
                    }
                    dy < -34f.dp -> host?.onGesture("up")
                    else -> {
                        if (expanded && c != null) {
                            for ((rc, act) in hits) if (rc.contains(e.x, e.y)) {
                                if (IslandConfig.haptics) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                host?.onAction(c, act)
                                return true
                            }
                        }
                        host?.onGesture("tap")
                    }
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(longRunnable); return true }
        }
        return super.onTouchEvent(e)
    }
}
