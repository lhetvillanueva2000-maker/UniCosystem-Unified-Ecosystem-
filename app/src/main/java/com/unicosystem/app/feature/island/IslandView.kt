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
import com.unicosystem.app.core.dpRaw
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.Icons
import com.unicosystem.app.ui.kit.Theme
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Island sizes are physical dp: they must match the camera, not the app's interface size. */
private val Number.dp: Float get() = this.dpRaw
private val Number.sp: Float get() = this.dpRaw

/**
 * The island (engine v2.1), drawn by hand. A pill sits around the front camera and springs into a
 * compact live activity (content to the left and right of the camera), splits off a small bubble
 * when a second activity is running, and opens into a full card.
 *
 * Its body has three looks: black (blends with the camera), frosted glass and liquid glass. For the
 * glass looks [IslandController] puts a separate window behind this one that blurs the screen
 * under the island (Android 12+); this view then only draws the glass rim, the light and the
 * content. Without that window ([backed] false) the glass tint is drawn here instead.
 */
class IslandView(ctx: Context) : View(ctx), Choreographer.FrameCallback {
    interface Host {
        fun onExpandedChanged(expanded: Boolean)
        fun onAction(card: IslandCard, action: String)
        fun onCycle(dir: Int)
        /** "tap", "double", "long", "up", "down" */
        fun onGesture(kind: String)
        fun onSlider(card: IslandCard, value: Float, done: Boolean)
        /** The bubble (second live activity) was tapped. */
        fun onBubble() {}
        /** The body's shape in this view's pixels, every frame while it moves and once when it rests. */
        fun onShape(main: RectF, radius: Float, bubble: RectF?, settled: Boolean) {}
    }

    var host: Host? = null
    var card: IslandCard? = null
        set(v) {
            if (field?.id != v?.id) swapAt = SystemClock.uptimeMillis()
            field = v; retarget(); kick()
        }
    /** The second live activity, shown in the bubble while the island is collapsed. */
    var second: IslandCard? = null
        set(v) { field = v; retarget(); kick() }
    var cardCount = 0
        set(v) { field = v; invalidate() }
    var cardIndex = 0
    var expanded = false
        private set
    /** A glass window behind this view draws the blurred body. */
    var backed = false
        set(v) { field = v; invalidate() }

    // current geometry (px) with spring velocity
    private var cw = 0f
    private var ch = 0f
    private var vw = 0f
    private var vh = 0f
    private var tw = 0f
    private var th = 0f
    private var bs = 0f
    private var vb = 0f
    private var tb = 0f
    private var running = false
    private var lastNs = 0L
    private var swapAt = 0L

    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokeP = Icons.paint(Theme.WHITE, 2f.dp)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val mainRect = RectF()
    private val bubbleRect = RectF()
    private val clip = Path()
    private val hits = ArrayList<Pair<RectF, String>>()
    private val sliderBar = RectF()

    private var downX = 0f
    private var downY = 0f
    private var longFired = false
    private var dragSlider = false
    private var downOnBubble = false
    private var lastTapAt = 0L
    private val pendingTap = Runnable { host?.onGesture("tap") }
    private val longRunnable = Runnable {
        longFired = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        host?.onGesture("long")
    }

    init { setLayerType(LAYER_TYPE_HARDWARE, null) }

    // ---- geometry ----------------------------------------------------------------------------

    private fun idleW(): Float {
        val h = IslandConfig.heightDp.dp
        return if (IslandConfig.coverShape != 0) h else IslandConfig.widthDp.dp
    }

    fun collapsedW(): Float {
        val c = card ?: return idleW()
        val base = max(IslandConfig.widthDp.dp, IslandConfig.heightDp.dp)
        val extra = when (c.kind) {
            CardKind.SHORTCUTS, CardKind.SLIDER -> 120f.dp
            CardKind.TIMER, CardKind.CALL, CardKind.PROGRESS, CardKind.CHRONO, CardKind.NAV -> 96f.dp
            CardKind.UNLOCK, CardKind.TORCH, CardKind.RINGER -> 64f.dp
            else -> 80f.dp
        }
        return min(base + extra, 250f.dp)
    }
    fun collapsedH(): Float = IslandConfig.heightDp.dp
    private fun bubbleD(): Float = collapsedH()
    private val gap: Float get() = 6f.dp
    private val bubbleOn: Boolean get() = !expanded && card != null && second != null && IslandConfig.bubble
    /** Width the collapsed window needs: the pill, plus room for the bubble (the window is centred on the pill). */
    fun collapsedSpan(): Float = collapsedW() + if (bubbleOn) 2f * (gap + bubbleD()) else 0f
    fun expandedW(): Float = min(IslandConfig.expandedWidthDp.dp, resources.displayMetrics.widthPixels - 12f.dp)
    fun expandedH(): Float {
        val c = card
        return when (c?.kind) {
            CardKind.MEDIA -> 172f.dp
            CardKind.CALL -> 128f.dp
            CardKind.TIMER, CardKind.CHRONO -> 122f.dp
            CardKind.SLIDER -> 92f.dp
            CardKind.SHORTCUTS -> 100f.dp
            CardKind.PROGRESS -> 104f.dp
            CardKind.NAV -> 120f.dp
            CardKind.TORCH, CardKind.RINGER, CardKind.UNLOCK -> 84f.dp
            CardKind.NOTIF -> if (c.actions.isNotEmpty()) 150f.dp else 112f.dp
            else -> 112f.dp
        }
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
        tb = if (bubbleOn) 1f else 0f
        if (cw == 0f && ch == 0f && tw > 0f) { cw = tw * 0.55f; ch = th * 0.8f }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { retarget(); kick() }

    /** Re-reads size and look settings (live preview, "Align to camera"). */
    fun refreshConfig() { retarget(); kick(); invalidate() }

    // ---- animation loop ----------------------------------------------------------------------

    private fun kick() {
        if (running || !isAttachedToWindow) return
        running = true
        lastNs = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); kick() }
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
        val kb = 300f
        val cb = 2f * (zeta * 0.9f) * sqrt(kb)
        vb += (kb * (tb - bs) - cb * vb) * dt; bs += vb * dt
        val settled = abs(tw - cw) < 0.4f && abs(th - ch) < 0.4f && abs(vw) < 2f && abs(vh) < 2f && abs(tb - bs) < 0.01f && abs(vb) < 0.05f
        if (settled) { cw = tw; ch = th; vw = 0f; vh = 0f; bs = tb; vb = 0f }
        publishShape(settled)
        invalidate()
        val c0 = card
        val now = SystemClock.uptimeMillis()
        val animating = (c0 != null && (c0.playing || c0.kind == CardKind.CALL || c0.kind == CardKind.TIMER || c0.kind == CardKind.ECO ||
            c0.kind == CardKind.CHRONO || c0.kind == CardKind.UNLOCK)) || now - swapAt < 260
        if (settled && !animating) { running = false; invalidate() } else Choreographer.getInstance().postFrameCallback(this)
    }

    private var lastPublished = ""
    private fun publishShape(settled: Boolean) {
        val h = host ?: return
        computeRects()
        val key = "${mainRect.width().toInt()}x${mainRect.height().toInt()}:${bubbleRect.width().toInt()}:$settled"
        if (key == lastPublished) return
        lastPublished = key
        h.onShape(mainRect, cornerRadius(), if (bs > 0.02f) bubbleRect else null, settled)
    }

    private fun computeRects() {
        val left = (width - cw) / 2f
        mainRect.set(left, 0f, left + cw, max(0f, ch))
        val d = bubbleD() * bs.coerceIn(0f, 1.15f)
        val cx = mainRect.right - bubbleD() / 2f + (gap + bubbleD()) * bs.coerceIn(0f, 1.1f)
        val cy = collapsedH() / 2f
        bubbleRect.set(cx - d / 2f, cy - d / 2f, cx + d / 2f, cy + d / 2f)
    }

    // ---- drawing -----------------------------------------------------------------------------

    private fun expandProgress(): Float {
        val chN = collapsedH()
        val eh = expandedH()
        return ((ch - chN) / max(1f, eh - chN)).coerceIn(0f, 1f)
    }

    private fun cornerRadius(): Float {
        val full = min(ch / 2f, 36f.dp)
        return when (IslandConfig.coverShape) {
            2 -> min(full, max(ch * 0.30f, 10f.dp)) // rounded square
            else -> full
        }
    }

    private fun outlineColor(card: IslandCard?): Int = when (IslandConfig.coverColors) {
        1 -> Theme.accent
        2 -> if (card != null && card.tint != 0) card.tint else Theme.withAlpha(Theme.WHITE, 0.28f)
        else -> Theme.withAlpha(Theme.WHITE, 0.28f)
    }

    private fun swapAlpha(): Float = ((SystemClock.uptimeMillis() - swapAt) / 220f).coerceIn(0f, 1f)

    override fun onDraw(c: Canvas) {
        if (cw < 2f || ch < 2f) return
        hits.clear()
        computeRects()
        val r = cornerRadius()
        val card = card
        val look = IslandConfig.look
        if (IslandConfig.glass) text.setShadowLayer(2.5f.dp, 0f, 0.8f.dp, 0x99000000.toInt()) else text.clearShadowLayer()

        // the bubble first, so the pill covers the neck while it buds off
        val bub = second
        if (bs > 0.02f && bub != null) {
            val d = bubbleRect.width()
            if (look == IslandConfig.LOOK_BLACK && bs < 0.85f) {
                // liquid neck between the pill and the bubble while it splits off
                val neck = bubbleD() * 0.42f * (1f - bs / 0.85f)
                fillP.color = 0xFF000000.toInt()
                c.drawRoundRect(mainRect.right - r, bubbleRect.centerY() - neck / 2f, bubbleRect.centerX(), bubbleRect.centerY() + neck / 2f, neck / 2f, neck / 2f, fillP)
            }
            drawBody(c, bubbleRect, d / 2f, bub, backedShape = false)
            if (d > 6f.dp) {
                c.save(); clip.reset(); clip.addOval(bubbleRect, Path.Direction.CW); c.clipPath(clip)
                icon(c, bub, bubbleRect.centerX(), bubbleRect.centerY(), d * 0.62f, bs.coerceIn(0f, 1f))
                c.restore()
            }
        }

        drawBody(c, mainRect, r, card)
        if (card == null) return
        val left = mainRect.left
        val prog = expandProgress()
        val sw = swapAlpha()
        c.save()
        clip.reset(); clip.addRoundRect(mainRect, r, r, Path.Direction.CW)
        c.clipPath(clip)
        if (prog < 0.55f) {
            val a = (1f - prog / 0.55f).coerceIn(0f, 1f) * sw
            drawCollapsed(c, card, left, a)
            if (IslandConfig.showProgress && card.progress >= 0f && card.kind != CardKind.CHARGING && card.kind != CardKind.BATTERY) {
                fillP.color = Theme.withAlpha(if (card.tint != 0) card.tint else Theme.WHITE, 0.85f * a)
                val pl = left + r * 0.6f; val pr = left + cw - r * 0.6f
                c.drawRoundRect(pl, ch - 3f.dp, pl + (pr - pl) * card.progress.coerceIn(0f, 1f), ch - 1.4f.dp, 1f.dp, 1f.dp, fillP)
            }
        }
        if (prog > 0.35f) {
            val a = ((prog - 0.35f) / 0.65f).coerceIn(0f, 1f) * sw
            drawExpanded(c, card, left, a)
        }
        c.restore()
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

    /** The island's body in the chosen look. */
    private fun drawBody(c: Canvas, r: RectF, rad: Float, card: IslandCard?, backedShape: Boolean = true) {
        val look = IslandConfig.look
        body.shader = null
        if (look == IslandConfig.LOOK_BLACK) {
            body.color = 0xFF000000.toInt()
            c.drawRoundRect(r, rad, rad, body)
        } else {
            if (!backed || !backedShape) {
                // no blur window behind this shape (Android 11, blur turned off, or the preview): draw the tint
                body.shader = if (look == IslandConfig.LOOK_FROSTED)
                    LinearGradient(0f, r.top, 0f, r.bottom, 0xEB2C2C33.toInt(), 0xEB15151A.toInt(), Shader.TileMode.CLAMP)
                else LinearGradient(0f, r.top, 0f, r.bottom, 0xC2303038.toInt(), 0xC20C0C12.toInt(), Shader.TileMode.CLAMP)
                c.drawRoundRect(r, rad, rad, body)
                body.shader = null
            }
            if (look == IslandConfig.LOOK_LIQUID) liquid(c, r, rad) else frost(c, r, rad)
        }
        val border = IslandConfig.coverBorder
        if (border > 0) {
            edge.strokeWidth = border.toFloat().dp
            edge.color = outlineColor(card)
            val inset = edge.strokeWidth / 2f
            c.drawRoundRect(r.left + inset, r.top + inset, r.right - inset, r.bottom - inset, max(0f, rad - inset), max(0f, rad - inset), edge)
        }
    }

    /** Frosted glass: a soft top sheen and a fine light edge. */
    private fun frost(c: Canvas, r: RectF, rad: Float) {
        sheen.shader = LinearGradient(0f, r.top, 0f, r.top + r.height() * 0.6f, 0x1FFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.drawRoundRect(r, rad, rad, sheen)
        rim.shader = null
        rim.strokeWidth = 1f.dp
        rim.color = 0x2EFFFFFF
        val i = rim.strokeWidth / 2f
        c.drawRoundRect(r.left + i, r.top + i, r.right - i, r.bottom - i, max(0f, rad - i), max(0f, rad - i), rim)
    }

    /**
     * Liquid glass: a clear body with a thick, lit rim. Light catches the upper-left and lower-right
     * edges, a lens-like band runs just inside the rim, the bottom edge is a little darker (thickness)
     * and the highlight slides with the island's motion, so it reads as a drop of glass that moves.
     */
    private fun liquid(c: Canvas, r: RectF, rad: Float) {
        if (r.width() < 4f || r.height() < 4f) return
        val shift = (vw / 9000f).coerceIn(-1f, 1f) * r.width() * 0.25f
        c.save()
        clip.reset(); clip.addRoundRect(r, rad, rad, Path.Direction.CW)
        c.clipPath(clip)
        // inner lens band: wide, faint stroke along the inside of the edge
        rim.shader = LinearGradient(r.left + shift, r.top, r.right + shift, r.bottom,
            intArrayOf(0x59FFFFFF, 0x14FFFFFF, 0x00FFFFFF, 0x14FFFFFF, 0x40FFFFFF), floatArrayOf(0f, 0.3f, 0.5f, 0.7f, 1f), Shader.TileMode.CLAMP)
        rim.strokeWidth = min(9f.dp, r.height() * 0.35f)
        c.drawRoundRect(r, rad, rad, rim)
        // thickness: the lower edge is darker, the upper edge lighter
        sheen.shader = LinearGradient(0f, r.top, 0f, r.bottom,
            intArrayOf(0x24FFFFFF, 0x00FFFFFF, 0x00000000, 0x33000000), floatArrayOf(0f, 0.35f, 0.7f, 1f), Shader.TileMode.CLAMP)
        c.drawRoundRect(r, rad, rad, sheen)
        // specular highlight near the top
        val hx = r.centerX() + shift
        val hw = r.width() * 0.62f
        sheen.shader = LinearGradient(0f, r.top, 0f, r.top + r.height() * 0.45f, 0x33FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        val hr = min(rad, r.height() * 0.22f)
        c.drawRoundRect(hx - hw / 2f, r.top + 1.5f.dp, hx + hw / 2f, r.top + r.height() * 0.45f, hr, hr, sheen)
        c.restore()
        // crisp lit rim
        rim.shader = LinearGradient(r.left + shift, r.top, r.right + shift, r.bottom,
            intArrayOf(0xCCFFFFFF.toInt(), 0x26FFFFFF, 0x0DFFFFFF, 0x26FFFFFF, 0x8CFFFFFF.toInt()), floatArrayOf(0f, 0.28f, 0.5f, 0.72f, 1f), Shader.TileMode.CLAMP)
        rim.strokeWidth = 1.3f.dp
        val i = rim.strokeWidth / 2f
        c.drawRoundRect(r.left + i, r.top + i, r.right - i, r.bottom - i, max(0f, rad - i), max(0f, rad - i), rim)
        rim.shader = null
        sheen.shader = null
    }

    private fun bitmapCircle(c: Canvas, bmp: Bitmap, cx: Float, cy: Float, size: Float, rr: Float, alpha: Float) {
        val sh = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val m = Matrix()
        val s = size / min(bmp.width, bmp.height).toFloat()
        m.setScale(s, s)
        m.postTranslate(cx - size / 2f - (bmp.width * s - size) / 2f, cy - size / 2f - (bmp.height * s - size) / 2f)
        sh.setLocalMatrix(m)
        fillP.shader = sh
        fillP.alpha = (alpha * 255).toInt()
        c.drawRoundRect(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f, rr, rr, fillP)
        fillP.shader = null
        fillP.alpha = 255
    }

    private fun glyph(card: IslandCard): Icon = when (card.kind) {
        CardKind.CALL -> Icon.PHONE
        CardKind.MEDIA -> Icon.MUSIC
        CardKind.CHARGING -> Icon.BOLT
        CardKind.BLUETOOTH -> Icon.BLUETOOTH
        CardKind.ECO, CardKind.TEST -> Icon.SPARK
        CardKind.NOTIF -> Icon.BELL
        CardKind.TIMER, CardKind.CHRONO -> Icon.TIMER
        CardKind.PROGRESS -> Icon.DOWNLOAD
        CardKind.SLIDER -> if (card.slider == "brightness") Icon.BRIGHTNESS else Icon.VOLUME
        CardKind.SHORTCUTS -> Icon.APPS
        CardKind.NAV -> Icon.LOCATION
        CardKind.TORCH -> Icon.FLASHLIGHT
        CardKind.RINGER -> Icon.BELL
        CardKind.UNLOCK -> Icon.LOCK
        CardKind.BATTERY -> Icon.BATTERY
    }

    private fun glyphColor(card: IslandCard): Int = when (card.kind) {
        CardKind.CHARGING, CardKind.CALL -> Theme.GOOD
        CardKind.TIMER, CardKind.CHRONO, CardKind.TORCH -> Theme.WARN
        CardKind.RINGER -> when (card.number) { 0 -> Theme.BAD; 1 -> Theme.WARN; else -> Theme.WHITE }
        CardKind.BATTERY -> if (card.number <= 10) Theme.BAD else Theme.WARN
        else -> if (card.tint != 0) card.tint else Theme.WHITE
    }

    private fun icon(c: Canvas, card: IslandCard, cx: Float, cy: Float, size: Float, alpha: Float) {
        val art = card.art ?: card.icon
        if (art != null && card.kind != CardKind.SLIDER && card.kind != CardKind.RINGER && card.kind != CardKind.TORCH && card.kind != CardKind.UNLOCK) {
            bitmapCircle(c, art, cx, cy, size, if (card.kind == CardKind.MEDIA) size * 0.22f else size / 2f, alpha)
            return
        }
        if (card.kind == CardKind.UNLOCK) { padlock(c, cx, cy, size, alpha); return }
        strokeP.color = Theme.withAlpha(glyphColor(card), alpha)
        strokeP.strokeWidth = 1.9f.dp
        Icons.draw(c, glyph(card), cx, cy, size * 0.78f, strokeP)
        if (card.kind == CardKind.RINGER && card.number == 0) { // silent: strike through the bell
            c.drawLine(cx - size * 0.32f, cy - size * 0.32f, cx + size * 0.32f, cy + size * 0.32f, strokeP)
        }
    }

    /** A padlock whose shackle lifts and swings open (unlock activity). */
    private fun padlock(c: Canvas, cx: Float, cy: Float, size: Float, a: Float) {
        val t = ((SystemClock.uptimeMillis() - swapAt - 120) / 420f).coerceIn(0f, 1f)
        val ease = 1f - (1f - t) * (1f - t)
        val bw = size * 0.62f; val bh = size * 0.44f
        val top = cy - bh * 0.1f
        fillP.color = Theme.withAlpha(Theme.WHITE, a)
        c.drawRoundRect(cx - bw / 2f, top, cx + bw / 2f, top + bh, bh * 0.22f, bh * 0.22f, fillP)
        strokeP.color = Theme.withAlpha(Theme.WHITE, a); strokeP.strokeWidth = size * 0.1f
        val sr = bw * 0.32f
        c.save()
        c.translate(0f, -size * 0.12f * ease)
        c.rotate(-28f * ease, cx + sr, top)
        rect.set(cx - sr, top - sr * 1.7f, cx + sr, top + sr * 0.3f)
        c.drawArc(rect, 180f, 180f, false, strokeP)
        c.drawLine(cx + sr, top - sr * 0.7f, cx + sr, top, strokeP)
        if (ease < 0.5f) c.drawLine(cx - sr, top - sr * 0.7f, cx - sr, top, strokeP)
        c.restore()
    }

    private fun drawCollapsed(c: Canvas, card: IslandCard, left: Float, a: Float) {
        val cy = ch / 2f
        val lx = left + max(ch / 2f, 16f.dp)
        val rx = left + cw - max(ch / 2f - 2f.dp, 14f.dp)
        text.typeface = Theme.medium
        text.textSize = 12.5f.sp
        text.textAlign = Paint.Align.RIGHT
        when (card.kind) {
            CardKind.SHORTCUTS -> {
                val n = card.shortcuts.size.coerceAtMost(4)
                val step = (cw - ch) / max(1, n)
                for (i in 0 until n) card.shortcuts[i].icon?.let { bitmapCircle(c, it, left + ch / 2f + step * (i + 0.5f), cy, ch * 0.66f, ch * 0.2f, a) }
                return
            }
            CardKind.SLIDER -> {
                icon(c, card, lx, cy, ch * 0.7f, a)
                val bl = lx + ch * 0.6f; val br = rx
                fillP.color = Theme.withAlpha(Theme.WHITE, 0.22f * a)
                c.drawRoundRect(bl, cy - 2.5f.dp, br, cy + 2.5f.dp, 2.5f.dp, 2.5f.dp, fillP)
                fillP.color = Theme.withAlpha(Theme.WHITE, a)
                c.drawRoundRect(bl, cy - 2.5f.dp, bl + (br - bl) * card.value, cy + 2.5f.dp, 2.5f.dp, 2.5f.dp, fillP)
                return
            }
            else -> {}
        }
        icon(c, card, lx, cy, min(ch * 0.72f, 22f.dp), a)
        val ty = cy + 4.3f.dp
        when (card.kind) {
            CardKind.MEDIA -> equalizer(c, rx - 10f.dp, cy, card.playing, a, if (card.tint != 0) card.tint else Theme.accent)
            CardKind.CHARGING -> { text.color = Theme.withAlpha(Theme.GOOD, a); c.drawText(card.title, rx, ty, text) }
            CardKind.BATTERY -> { text.color = Theme.withAlpha(glyphColor(card), a); c.drawText(card.title, rx, ty, text) }
            CardKind.CALL -> { text.color = Theme.withAlpha(Theme.GOOD, a); c.drawText(callText(card), rx, ty, text) }
            CardKind.TIMER -> { text.color = Theme.withAlpha(Theme.WARN, a); c.drawText(timerText(card), rx, ty, text) }
            CardKind.CHRONO -> { text.color = Theme.withAlpha(Theme.WARN, a); c.drawText(chronoText(card), rx, ty, text) }
            CardKind.TORCH -> { text.color = Theme.withAlpha(Theme.WARN, a); c.drawText("On", rx, ty, text) }
            CardKind.RINGER -> { text.color = Theme.withAlpha(glyphColor(card), a); c.drawText(card.title, rx, ty, text) }
            CardKind.UNLOCK -> {}
            CardKind.NAV -> {
                text.color = Theme.withAlpha(Theme.WHITE, a); text.typeface = Theme.bold
                c.drawText(TextUtils.ellipsize(card.title, text, rx - lx - 20f.dp, TextUtils.TruncateAt.END).toString(), rx, ty, text)
            }
            CardKind.PROGRESS -> {
                val p = card.progress.coerceIn(0f, 1f)
                strokeP.strokeWidth = 2.4f.dp; strokeP.color = Theme.withAlpha(Theme.WHITE, 0.25f * a)
                val rr = ch * 0.28f
                c.drawCircle(rx - rr, cy, rr, strokeP)
                strokeP.color = Theme.withAlpha(Theme.GOOD, a)
                rect.set(rx - 2 * rr, cy - rr, rx, cy + rr)
                c.drawArc(rect, -90f, 360f * p, false, strokeP)
            }
            CardKind.ECO, CardKind.TEST -> {
                val pulse = 0.6f + 0.4f * sin(SystemClock.uptimeMillis() / 160f)
                fillP.color = Theme.withAlpha(Theme.accent, a * pulse)
                c.drawCircle(rx - 4f.dp, cy, 4f.dp, fillP)
            }
            else -> if (card.title.isNotEmpty() && cw > 150f.dp) {
                text.color = Theme.withAlpha(Theme.WHITE, 0.8f * a)
                text.textAlign = Paint.Align.LEFT
                val avail = rx - (lx + 16f.dp)
                c.drawText(TextUtils.ellipsize(card.title, text, avail, TextUtils.TruncateAt.END).toString(), lx + 16f.dp, ty, text)
            }
        }
    }

    private fun callText(card: IslandCard): String {
        if (card.ringing) return "Ringing"
        val s = ((System.currentTimeMillis() - card.startedAt) / 1000).coerceAtLeast(0)
        return String.format("%d:%02d", s / 60, s % 60)
    }

    private fun clock(s: Long): String =
        if (s >= 3600) String.format("%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60) else String.format("%d:%02d", s / 60, s % 60)

    private fun timerText(card: IslandCard): String = clock(((card.endAt - System.currentTimeMillis() + 999) / 1000).coerceAtLeast(0))

    private fun chronoText(card: IslandCard): String {
        val now = System.currentTimeMillis()
        return if (card.chrono == 1) clock(((card.endAt - now + 999) / 1000).coerceAtLeast(0))
        else clock(((now - card.endAt) / 1000).coerceAtLeast(0))
    }

    private fun equalizer(c: Canvas, cx: Float, cy: Float, playing: Boolean, a: Float, col: Int) {
        val t = SystemClock.uptimeMillis() / 1000f
        fillP.color = Theme.withAlpha(col, a)
        for (i in 0 until 4) {
            val hgt = if (playing) 4f.dp + 9f.dp * (0.5f + 0.5f * sin(t * (5f + i * 1.7f) + i)) else 3.5f.dp
            val x = cx - 10f.dp + i * 6f.dp
            c.drawRoundRect(x - 1.8f.dp, cy - hgt / 2f, x + 1.8f.dp, cy + hgt / 2f, 1.8f.dp, 1.8f.dp, fillP)
        }
    }

    private fun drawExpanded(c: Canvas, card: IslandCard, left: Float, a: Float) {
        val pad = 20f.dp
        val l = left + pad
        val rgt = left + cw - pad
        when (card.kind) {
            CardKind.MEDIA -> {
                icon(c, card, l + 34f.dp, 22f.dp + 34f.dp - 2f.dp, 68f.dp, a)
                val tx = l + 68f.dp + 14f.dp
                titleBlock(c, card, tx, 32f.dp, rgt - tx - 30f.dp, a)
                equalizer(c, rgt - 10f.dp, 30f.dp, card.playing, a, if (card.tint != 0) card.tint else Theme.accent)
                val py = 108f.dp
                fillP.color = Theme.withAlpha(Theme.WHITE, 0.22f * a)
                c.drawRoundRect(l, py, rgt, py + 4f.dp, 2f.dp, 2f.dp, fillP)
                if (card.progress >= 0f) {
                    fillP.color = Theme.withAlpha(if (card.tint != 0) card.tint else Theme.WHITE, 0.95f * a)
                    c.drawRoundRect(l, py, l + (rgt - l) * card.progress.coerceIn(0f, 1f), py + 4f.dp, 2f.dp, 2f.dp, fillP)
                }
                val cy = 140f.dp
                val mid = (l + rgt) / 2f
                control(c, Icon.PREV, mid - 76f.dp, cy, "prev", a)
                control(c, if (card.playing) Icon.PAUSE else Icon.PLAY, mid, cy, "toggle", a)
                control(c, Icon.NEXT, mid + 76f.dp, cy, "next", a)
            }
            CardKind.CALL -> {
                icon(c, card, l + 26f.dp, 38f.dp, 52f.dp, a)
                titleBlock(c, card, l + 66f.dp, 30f.dp, rgt - l - 66f.dp, a, overrideSub = if (card.ringing) (if (card.subtitle.isNotEmpty()) card.subtitle else "Incoming call") else callText(card))
                val cy = 98f.dp
                if (card.actions.isNotEmpty()) actionRow(c, card, l, rgt, cy - 17f.dp, a)
                else if (card.ringing) {
                    pill(c, rgt - 124f.dp, cy, 54f.dp, Theme.BAD, "decline", Icon.CLOSE, a)
                    pill(c, rgt - 50f.dp, cy, 54f.dp, Theme.GOOD, "accept", Icon.PHONE, a)
                } else pill(c, rgt - 50f.dp, cy, 54f.dp, Theme.BAD, "end", Icon.CLOSE, a)
            }
            CardKind.CHARGING, CardKind.BATTERY -> {
                val cx = l + 32f.dp
                val cy = 52f.dp
                val pct = card.progress.coerceIn(0f, 1f)
                strokeP.strokeWidth = 5f.dp
                strokeP.color = Theme.withAlpha(Theme.WHITE, 0.18f * a)
                c.drawCircle(cx, cy, 26f.dp, strokeP)
                strokeP.color = Theme.withAlpha(if (card.kind == CardKind.BATTERY) glyphColor(card) else Theme.GOOD, a)
                rect.set(cx - 26f.dp, cy - 26f.dp, cx + 26f.dp, cy + 26f.dp)
                c.drawArc(rect, -90f, 360f * pct, false, strokeP)
                text.typeface = Theme.medium; text.textSize = 14f.sp; text.textAlign = Paint.Align.CENTER
                text.color = Theme.withAlpha(Theme.WHITE, a)
                c.drawText(card.title, cx, cy + 5f.dp, text)
                text.textAlign = Paint.Align.LEFT; text.textSize = 17f.sp; text.typeface = Theme.bold
                c.drawText(card.subtitle.ifEmpty { "Charging" }, l + 82f.dp, 50f.dp, text)
                if (card.extra.isNotEmpty()) {
                    text.typeface = Theme.regular; text.textSize = 13f.sp; text.color = Theme.withAlpha(Theme.WHITE, 0.6f * a)
                    c.drawText(card.extra, l + 82f.dp, 72f.dp, text)
                }
            }
            CardKind.TIMER, CardKind.CHRONO -> {
                val chrono = card.kind == CardKind.CHRONO
                if (chrono && card.icon != null) icon(c, card, rgt - 16f.dp, 34f.dp, 30f.dp, a)
                text.typeface = Theme.light; text.textSize = 40f.sp; text.textAlign = Paint.Align.LEFT
                text.color = Theme.withAlpha(Theme.WARN, a)
                c.drawText(if (chrono) chronoText(card) else timerText(card), l, 56f.dp, text)
                text.typeface = Theme.regular; text.textSize = 13.5f.sp; text.color = Theme.withAlpha(Theme.WHITE, 0.65f * a)
                c.drawText(TextUtils.ellipsize(card.title, text, rgt - l - 110f.dp, TextUtils.TruncateAt.END).toString(), l + 2f.dp, 80f.dp, text)
                if (chrono) {
                    if (card.actions.isNotEmpty()) actionRow(c, card, l + (rgt - l) * 0.42f, rgt, 82f.dp, a)
                } else {
                    pill(c, rgt - 116f.dp, 96f.dp, 62f.dp, Theme.withAlpha(Theme.WHITE, 0.18f), "add", Icon.PLUS, a)
                    pill(c, rgt - 38f.dp, 96f.dp, 62f.dp, Theme.BAD, "cancel", Icon.CLOSE, a)
                    val total = (card.endAt - card.startedAt).coerceAtLeast(1)
                    val left2 = (card.endAt - System.currentTimeMillis()).coerceAtLeast(0)
                    val rr = 18f.dp; val cx = rgt - rr; val cy = 36f.dp
                    strokeP.strokeWidth = 3.2f.dp; strokeP.color = Theme.withAlpha(Theme.WHITE, 0.18f * a)
                    c.drawCircle(cx, cy, rr, strokeP)
                    strokeP.color = Theme.withAlpha(Theme.WARN, a)
                    rect.set(cx - rr, cy - rr, cx + rr, cy + rr)
                    c.drawArc(rect, -90f, 360f * left2 / total, false, strokeP)
                }
            }
            CardKind.PROGRESS -> {
                icon(c, card, l + 22f.dp, 40f.dp, 40f.dp, a)
                titleBlock(c, card, l + 56f.dp, 30f.dp, rgt - l - 110f.dp, a)
                text.typeface = Theme.medium; text.textSize = 20f.sp; text.textAlign = Paint.Align.RIGHT
                text.color = Theme.withAlpha(Theme.WHITE, a)
                if (card.progress >= 0f) c.drawText("${(card.progress * 100).toInt()}%", rgt, 46f.dp, text)
                val py = 78f.dp
                fillP.color = Theme.withAlpha(Theme.WHITE, 0.2f * a)
                c.drawRoundRect(l, py, rgt, py + 6f.dp, 3f.dp, 3f.dp, fillP)
                fillP.color = Theme.withAlpha(Theme.GOOD, a)
                c.drawRoundRect(l, py, l + (rgt - l) * card.progress.coerceIn(0f, 1f), py + 6f.dp, 3f.dp, 3f.dp, fillP)
            }
            CardKind.NAV -> {
                val art = card.art ?: card.icon
                if (art != null) bitmapCircle(c, art, l + 26f.dp, 46f.dp, 52f.dp, 12f.dp, a)
                else { strokeP.color = Theme.withAlpha(Theme.GOOD, a); strokeP.strokeWidth = 2.4f.dp; Icons.draw(c, Icon.LOCATION, l + 26f.dp, 46f.dp, 40f.dp, strokeP) }
                val tx = l + 66f.dp
                val w = rgt - tx
                text.typeface = Theme.bold; text.textSize = 24f.sp; text.textAlign = Paint.Align.LEFT; text.color = Theme.withAlpha(Theme.WHITE, a)
                c.drawText(TextUtils.ellipsize(card.title, text, w, TextUtils.TruncateAt.END).toString(), tx, 44f.dp, text)
                text.typeface = Theme.regular; text.textSize = 14f.sp; text.color = Theme.withAlpha(Theme.WHITE, 0.75f * a)
                c.drawText(TextUtils.ellipsize(card.subtitle, text, w, TextUtils.TruncateAt.END).toString(), tx, 68f.dp, text)
                if (card.extra.isNotEmpty()) {
                    text.textSize = 13f.sp; text.color = Theme.withAlpha(Theme.GOOD, a)
                    c.drawText(TextUtils.ellipsize(card.extra, text, rgt - l, TextUtils.TruncateAt.END).toString(), l, 100f.dp, text)
                }
            }
            CardKind.TORCH -> {
                icon(c, card, l + 18f.dp, ch / 2f, 30f.dp, a)
                text.typeface = Theme.bold; text.textSize = 16f.sp; text.textAlign = Paint.Align.LEFT; text.color = Theme.withAlpha(Theme.WHITE, a)
                c.drawText("Flashlight is on", l + 42f.dp, ch / 2f + 6f.dp, text)
                textPill(c, rgt - 92f.dp, ch / 2f - 17f.dp, 92f.dp, 34f.dp, "Turn off", Theme.WARN, "torch_off", a)
            }
            CardKind.RINGER, CardKind.UNLOCK -> {
                icon(c, card, l + 18f.dp, ch / 2f, 30f.dp, a)
                text.typeface = Theme.bold; text.textSize = 16f.sp; text.textAlign = Paint.Align.LEFT; text.color = Theme.withAlpha(Theme.WHITE, a)
                c.drawText(card.title.ifEmpty { "Unlocked" }, l + 42f.dp, ch / 2f + 6f.dp, text)
            }
            CardKind.SLIDER -> {
                val cy = ch / 2f
                strokeP.color = Theme.withAlpha(Theme.WHITE, a); strokeP.strokeWidth = 2f.dp
                Icons.draw(c, glyph(card), l + 12f.dp, cy, 24f.dp, strokeP)
                val bl = l + 36f.dp; val br = rgt - 44f.dp
                sliderBar.set(bl, cy - 14f.dp, br, cy + 14f.dp)
                fillP.color = Theme.withAlpha(Theme.WHITE, 0.16f * a)
                c.drawRoundRect(sliderBar, 14f.dp, 14f.dp, fillP)
                fillP.color = Theme.withAlpha(Theme.WHITE, 0.92f * a)
                c.drawRoundRect(bl, cy - 14f.dp, bl + max(28f.dp, (br - bl) * card.value), cy + 14f.dp, 14f.dp, 14f.dp, fillP)
                text.typeface = Theme.medium; text.textSize = 14f.sp; text.textAlign = Paint.Align.RIGHT
                text.color = Theme.withAlpha(Theme.WHITE, a)
                c.drawText("${(card.value * 100).toInt()}", rgt, cy + 5f.dp, text)
                if (card.subtitle.isNotEmpty()) {
                    text.textAlign = Paint.Align.CENTER; text.textSize = 11f.sp; text.color = Theme.withAlpha(Theme.WARN, a)
                    c.drawText(card.subtitle, (l + rgt) / 2f, ch - 9f.dp, text)
                }
            }
            CardKind.SHORTCUTS -> {
                val n = card.shortcuts.size
                if (n == 0) {
                    text.typeface = Theme.regular; text.textSize = 13.5f.sp; text.textAlign = Paint.Align.CENTER
                    text.color = Theme.withAlpha(Theme.WHITE, 0.7f * a)
                    c.drawText("Pick shortcut apps in UniCosystem → Island", (l + rgt) / 2f, ch / 2f + 5f.dp, text)
                } else {
                    val step = (rgt - l) / n
                    for (i in 0 until n) {
                        val s = card.shortcuts[i]
                        val cx = l + step * (i + 0.5f)
                        val cy = ch / 2f - 8f.dp
                        val sz = min(44f.dp, step - 8f.dp)
                        s.icon?.let { bitmapCircle(c, it, cx, cy, sz, sz * 0.26f, a) }
                        text.typeface = Theme.regular; text.textSize = 10.5f.sp; text.textAlign = Paint.Align.CENTER
                        text.color = Theme.withAlpha(Theme.WHITE, 0.75f * a)
                        c.drawText(TextUtils.ellipsize(s.label, text, step - 4f.dp, TextUtils.TruncateAt.END).toString(), cx, cy + sz / 2f + 15f.dp, text)
                        hits.add(RectF(cx - step / 2f, 0f, cx + step / 2f, ch) to "app:${s.pkg}")
                    }
                }
            }
            else -> {
                icon(c, card, l + 22f.dp, 44f.dp, 44f.dp, a)
                titleBlock(c, card, l + 58f.dp, 30f.dp, rgt - l - 58f.dp, a, lines = 2)
                if (card.actions.isNotEmpty()) actionRow(c, card, l, rgt, ch - 50f.dp, a)
            }
        }
    }

    /** The source notification's buttons as a row of text pills. */
    private fun actionRow(c: Canvas, card: IslandCard, l: Float, r: Float, top: Float, a: Float) {
        val n = card.actions.size.coerceAtMost(3)
        if (n == 0) return
        val g = 8f.dp
        val w = (r - l - g * (n - 1)) / n
        for (i in 0 until n) {
            val act = card.actions[i]
            val lbl = act.label.lowercase()
            val col = when {
                lbl.contains("decline") || lbl.contains("hang") || lbl.contains("end") || lbl.contains("dismiss") || lbl.contains("stop") -> Theme.BAD
                lbl.contains("answer") || lbl.contains("accept") -> Theme.GOOD
                else -> Theme.withAlpha(Theme.WHITE, 0.18f)
            }
            textPill(c, l + i * (w + g), top, w, 34f.dp, act.label, col, "na:$i", a)
        }
    }

    private fun textPill(c: Canvas, x: Float, y: Float, w: Float, h: Float, label: String, col: Int, action: String, a: Float) {
        fillP.color = Theme.withAlpha(col, a * Theme.alphaOf(col) * (if (Theme.alphaOf(col) > 0.99f) 0.9f else 1f))
        c.drawRoundRect(x, y, x + w, y + h, h / 2f, h / 2f, fillP)
        text.typeface = Theme.medium; text.textSize = 13.5f.sp; text.textAlign = Paint.Align.CENTER
        text.color = Theme.withAlpha(if (Theme.alphaOf(col) > 0.99f && col != Theme.BAD) 0xFF101014.toInt() else Theme.WHITE, a)
        c.drawText(TextUtils.ellipsize(label, text, w - 12f.dp, TextUtils.TruncateAt.END).toString(), x + w / 2f, y + h / 2f + 4.8f.dp, text)
        hits.add(RectF(x, y - 4f.dp, x + w, y + h + 4f.dp) to action)
    }

    private fun titleBlock(c: Canvas, card: IslandCard, x: Float, y: Float, w: Float, a: Float, lines: Int = 1, overrideSub: String? = null) {
        text.typeface = Theme.bold
        text.textSize = 16f.sp
        text.color = Theme.withAlpha(Theme.WHITE, a)
        text.textAlign = Paint.Align.LEFT
        c.drawText(TextUtils.ellipsize(card.title, text, w, TextUtils.TruncateAt.END).toString(), x, y + 6f.dp, text)
        val sub = overrideSub ?: card.subtitle
        if (sub.isNotEmpty()) {
            text.typeface = Theme.regular
            text.textSize = 13.5f.sp
            text.color = Theme.withAlpha(Theme.WHITE, 0.62f * a)
            if (lines <= 1) {
                c.drawText(TextUtils.ellipsize(sub, text, w, TextUtils.TruncateAt.END).toString(), x, y + 27f.dp, text)
            } else {
                val sl = StaticLayout.Builder.obtain(sub, 0, sub.length, text, w.toInt().coerceAtLeast(10))
                    .setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END).build()
                c.save(); c.translate(x, y + 13f.dp); sl.draw(c); c.restore()
            }
        }
    }

    private fun control(c: Canvas, icon: Icon, cx: Float, cy: Float, action: String, a: Float) {
        strokeP.color = Theme.withAlpha(Theme.WHITE, a)
        strokeP.strokeWidth = 2.2f.dp
        val old = strokeP.style
        strokeP.style = Paint.Style.FILL_AND_STROKE
        Icons.draw(c, icon, cx, cy, 25f.dp, strokeP)
        strokeP.style = old
        hits.add(RectF(cx - 30f.dp, cy - 24f.dp, cx + 30f.dp, cy + 24f.dp) to action)
    }

    private fun pill(c: Canvas, cx: Float, cy: Float, size: Float, col: Int, action: String, icon: Icon, a: Float) {
        fillP.color = Theme.withAlpha(col, a * (Theme.alphaOf(col)))
        c.drawRoundRect(cx - size / 2f, cy - size * 0.34f, cx + size / 2f, cy + size * 0.34f, size * 0.34f, size * 0.34f, fillP)
        strokeP.color = Theme.withAlpha(Theme.WHITE, a)
        strokeP.strokeWidth = 2.2f.dp
        Icons.draw(c, icon, cx, cy, 22f.dp, strokeP)
        hits.add(RectF(cx - size / 2f, cy - size * 0.4f, cx + size / 2f, cy + size * 0.4f) to action)
    }

    // ---- touch -------------------------------------------------------------------------------

    private fun insideIsland(x: Float, y: Float): Boolean {
        val left = (width - cw) / 2f
        return x >= left - 6f.dp && x <= left + cw + 6f.dp && y >= 0f && y <= ch + 8f.dp
    }

    private fun onBubble(x: Float, y: Float): Boolean =
        bs > 0.5f && second != null && x >= bubbleRect.left - 6f.dp && x <= bubbleRect.right + 6f.dp && y >= 0f && y <= bubbleRect.bottom + 8f.dp

    private fun sliderValueAt(x: Float): Float = ((x - sliderBar.left) / max(1f, sliderBar.width())).coerceIn(0f, 1f)

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val c = card
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downOnBubble = onBubble(e.x, e.y)
                if (!downOnBubble && !insideIsland(e.x, e.y)) return false
                downX = e.x; downY = e.y; longFired = false
                dragSlider = !downOnBubble && expanded && c?.kind == CardKind.SLIDER && e.x >= sliderBar.left - 12f.dp && e.x <= sliderBar.right + 12f.dp
                if (dragSlider && c != null) { c.value = sliderValueAt(e.x); host?.onSlider(c, c.value, false); invalidate() }
                else if (!downOnBubble) postDelayed(longRunnable, 480)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragSlider && c != null) { c.value = sliderValueAt(e.x); host?.onSlider(c, c.value, false); invalidate(); return true }
                if (abs(e.x - downX) > 14f.dp || abs(e.y - downY) > 14f.dp) removeCallbacks(longRunnable)
                return true
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longRunnable)
                if (dragSlider && c != null) { dragSlider = false; host?.onSlider(c, c.value, true); return true }
                if (longFired) return true
                val dx = e.x - downX
                val dy = e.y - downY
                if (downOnBubble && abs(dx) < 20f.dp && abs(dy) < 20f.dp) {
                    if (IslandConfig.haptics) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    host?.onBubble()
                    return true
                }
                when {
                    abs(dx) > 44f.dp && abs(dx) > abs(dy) -> {
                        if (IslandConfig.haptics) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        host?.onCycle(if (dx < 0) 1 else -1)
                    }
                    dy < -30f.dp -> host?.onGesture("up")
                    dy > 30f.dp -> host?.onGesture("down")
                    else -> {
                        if (expanded && c != null) {
                            for ((rc, act) in hits) if (rc.contains(e.x, e.y)) {
                                if (IslandConfig.haptics) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                host?.onAction(c, act)
                                return true
                            }
                        }
                        val now = SystemClock.uptimeMillis()
                        if (IslandConfig.onDouble == IslandConfig.G_NONE) host?.onGesture("tap")
                        else if (now - lastTapAt < 300) { removeCallbacks(pendingTap); lastTapAt = 0; host?.onGesture("double") }
                        else { lastTapAt = now; postDelayed(pendingTap, 260) }
                    }
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(longRunnable); dragSlider = false; return true }
        }
        return super.onTouchEvent(e)
    }
}
