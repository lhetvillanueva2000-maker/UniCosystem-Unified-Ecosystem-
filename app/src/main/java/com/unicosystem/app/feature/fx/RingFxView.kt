package com.unicosystem.app.feature.fx

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SweepGradient
import android.os.SystemClock
import android.view.View
import com.unicosystem.app.core.dp
import com.unicosystem.app.ui.Edge
import com.unicosystem.app.ui.kit.Theme
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * The transfer ring.
 *
 *  TOP       a small ring under the camera. Open hand: it circles (no particles).
 *  BURST     closed hand: sparkles fly out and the ring goes from see-through to solid.
 *  TRAVEL    the ring opens up and glides to the middle of the screen while the background blurs.
 *  PROGRESS  a progress ring with the percentage in the middle, sparkles orbiting it.
 *  DONE      a check, one last burst, then everything fades away.
 *
 * The receiving device calls [startProgress] directly: the ring appears in the middle with the
 * background blurred and sparkles, then follows the same PROGRESS / DONE steps.
 */
class RingFxView(ctx: Context) : View(ctx) {
    enum class Phase { HIDDEN, TOP, BURST, TRAVEL, PROGRESS, DONE }

    var phase = Phase.HIDDEN
        private set
    /** 0..1, how blurred / dimmed the background should be. */
    var onBlur: ((Float) -> Unit)? = null
    var onFinished: (() -> Unit)? = null
    var title = ""
    var subtitle = ""
    /** Pure white (default since 2.3): a white ring, white sparkles, fewer of them. */
    val white = com.unicosystem.app.core.Prefs.transferWhite
    /**
     * Called once, a moment after the check appears, with where the ring is (x, y, radius). The
     * received-file preview takes over from there; the ring then fades out and leaves the blur.
     */
    var handOff: ((Float, Float, Float) -> Unit)? = null
    /** Keep the background blurred when the ring is done (the preview fades it out itself). */
    var keepBackdrop = false

    private class P(var x: Float, var y: Float, var vx: Float, var vy: Float, var life: Float, val max: Float, val size: Float, val color: Int, val star: Boolean, var spin: Float)

    private val parts = ArrayList<P>(160)
    private val rnd = Random(SystemClock.uptimeMillis())
    private val colors = if (white) intArrayOf(Color.WHITE, Color.WHITE, 0xFFF4F6FF.toInt(), 0xFFE9EEFF.toInt())
        else intArrayOf(Theme.accent, 0xFF67E8F9.toInt(), 0xFFB79CFF.toInt(), 0xFF4ADE9A.toInt(), Color.WHITE)
    /** White: fewer, finer sparkles (calmer, and lighter on the battery). */
    private val density = (if (white) 0.5f else 1f) * (if (com.unicosystem.app.core.Power.saver) 0.5f else 1f)

    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Theme.withAlpha(Color.WHITE, 0.12f) }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pct = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Theme.light }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Theme.withAlpha(Color.WHITE, 0.75f); textAlign = Paint.Align.CENTER; typeface = Theme.regular }
    private val head = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Theme.medium }
    private val dim = Paint()
    private val blurSmall = BlurMaskFilter(8f.dp, BlurMaskFilter.Blur.NORMAL)
    private val blurBig = BlurMaskFilter(14f.dp, BlurMaskFilter.Blur.NORMAL)
    private val oval = RectF()
    private val star = Path()
    private val m = Matrix()

    // animated state
    private var cx = 0f
    private var cy = 0f
    private var r = 0f
    private var stroke = 0f
    private var opacity = 0f          // ring opacity (0 = fully see-through, 1 = solid)
    private var visible = 0f          // whole-view fade
    private var spin = 0f
    private var spinSpeed = 40f       // degrees / s
    private var handOpen = false
    private var bg = 0f               // background blur / dim 0..1
    private var shown = 0f            // displayed progress
    private var target = 0f
    private var check = 0f
    private var phaseAt = 0L
    private var last = 0L
    private var fromX = 0f
    private var fromY = 0f
    private var fromR = 0f
    private var ok = true
    private var doneMsg = ""
    private var orbitAt = 0f

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
        isClickable = false
    }

    private val topR get() = 22f.dp
    /** Phones: a fifth of the short side. Tablets: capped, so it stays elegant on a big screen. */
    private val bigR get() = min(min(width, height) * 0.22f, 150f.dp)
    private fun topY(): Float {
        val ins = rootWindowInsets
        val cut = ins?.displayCutout?.boundingRects?.filter { it.top <= 0 + 4 && it.centerX() in (width / 4)..(width * 3 / 4) }?.maxOfOrNull { it.bottom } ?: 0
        val bar = max(Edge.statusBarHeight(context), ins?.getInsets(android.view.WindowInsets.Type.statusBars())?.top ?: 0)
        return max(cut, bar) + topR + 14f.dp
    }

    private fun go(p: Phase) { phase = p; phaseAt = SystemClock.uptimeMillis(); tick() }
    private fun t(): Float = (SystemClock.uptimeMillis() - phaseAt).toFloat()

    // ---- public API --------------------------------------------------------------------------

    fun showTop() {
        if (width == 0) { post { showTop() }; return }
        cx = width / 2f; cy = topY(); r = topR; stroke = 3f.dp; opacity = 0.35f
        go(Phase.TOP)
    }

    fun setHandOpen(open: Boolean) {
        handOpen = open
        if (phase == Phase.TOP) tick()
    }

    /** Closed hand: sparkles, ring becomes solid, then opens and travels to the middle. */
    fun fire() {
        if (width == 0) { post { fire() }; return }
        if (phase == Phase.HIDDEN) showTop()
        if (phase != Phase.TOP && phase != Phase.HIDDEN) return
        burst(cx, cy, 46, r, 1.0f)
        go(Phase.BURST)
    }

    /** Straight to the middle (receiver, or no gesture). */
    fun startProgress() {
        if (width == 0) { post { startProgress() }; return }
        when (phase) {
            Phase.HIDDEN -> {
                cx = width / 2f; cy = height * 0.42f; r = bigR * 0.6f; stroke = if (white) 4f.dp else 8f.dp; opacity = 1f; visible = 0f
                burst(cx, cy, 36, bigR * 0.6f, 0.8f)
                go(Phase.PROGRESS)
            }
            Phase.TOP -> { fire() }
            else -> {}
        }
    }

    fun setProgress(f: Float) {
        target = f.coerceIn(0f, 1f)
        if (phase == Phase.HIDDEN || phase == Phase.TOP) startProgress()
        tick()
    }

    fun finish(success: Boolean, message: String) {
        ok = success; doneMsg = message
        if (phase == Phase.HIDDEN) { onFinished?.invoke(); return }
        if (success) target = 1f
        go(Phase.DONE)
        if (success) burst(cx, cy, 60, r, 1.3f)
    }

    fun hide() { phase = Phase.HIDDEN; parts.clear(); onBlur?.invoke(0f); invalidate() }

    // ---- particles ---------------------------------------------------------------------------

    private fun burst(x: Float, y: Float, count: Int, radius: Float, power: Float) {
        val n = (count * density).toInt()
        for (i in 0 until n) {
            val a = rnd.nextFloat() * 6.2832f
            val sp = (120f + rnd.nextFloat() * 380f).dp * power / 2.6f
            val sx = x + cos(a) * radius; val sy = y + sin(a) * radius
            val size = if (white) (1.0f + rnd.nextFloat() * 2.2f).dp else (1.5f + rnd.nextFloat() * 3.5f).dp
            parts.add(P(sx, sy, cos(a) * sp, sin(a) * sp, 0f, 0.6f + rnd.nextFloat() * 0.9f, size,
                colors[rnd.nextInt(colors.size)], rnd.nextFloat() < (if (white) 0.3f else 0.45f), rnd.nextFloat() * 6f))
        }
        if (parts.size > 220) parts.subList(0, parts.size - 220).clear()
    }

    private fun sparkle(x: Float, y: Float) {
        val a = rnd.nextFloat() * 6.2832f
        val sp = (10f + rnd.nextFloat() * 40f).dp / 2.6f
        parts.add(P(x, y, cos(a) * sp, sin(a) * sp - 8f.dp, 0f, 0.5f + rnd.nextFloat() * 0.7f, (1.2f + rnd.nextFloat() * 2.4f).dp,
            colors[rnd.nextInt(colors.size)], true, rnd.nextFloat() * 6f))
    }

    // ---- animation ---------------------------------------------------------------------------

    private fun tick() { if (!running) { running = true; last = SystemClock.uptimeMillis(); postInvalidateOnAnimation() } }
    private var running = false

    private fun ease(x: Float): Float { val c = x.coerceIn(0f, 1f); return 1f - (1f - c) * (1f - c) * (1f - c) }
    private fun approach(v: Float, to: Float, rate: Float, dt: Float) = v + (to - v) * min(1f, rate * dt)

    private fun step(dt: Float) {
        val tt = t()
        when (phase) {
            Phase.HIDDEN -> {}
            Phase.TOP -> {
                visible = approach(visible, 1f, 8f, dt)
                spinSpeed = approach(spinSpeed, if (handOpen) 420f else 60f, 6f, dt)
                opacity = approach(opacity, if (handOpen) 0.6f else 0.35f, 6f, dt)
                r = approach(r, if (handOpen) topR * 1.18f else topR, 8f, dt)
            }
            Phase.BURST -> {
                // see-through (100 %) -> solid (0 % transparency) while the sparkles fly
                val k = ease(tt / 420f)
                opacity = 0.35f + 0.65f * k
                spinSpeed = approach(spinSpeed, 720f, 4f, dt)
                r = topR * (1.18f + 0.25f * sin(k * 3.1416f))
                if (tt > 420f) { fromX = cx; fromY = cy; fromR = r; go(Phase.TRAVEL) }
            }
            Phase.TRAVEL -> {
                val k = ease(tt / 650f)
                cx = fromX + (width / 2f - fromX) * k
                cy = fromY + (height * 0.42f - fromY) * k
                r = fromR + (bigR - fromR) * k
                stroke = 3f.dp + (if (white) 1f.dp else 5f.dp) * k
                bg = max(bg, k)
                if (rnd.nextFloat() < 0.8f * density) sparkle(cx + (rnd.nextFloat() - 0.5f) * r, cy + (rnd.nextFloat() - 0.5f) * r)
                if (tt > 650f) go(Phase.PROGRESS)
            }
            Phase.PROGRESS -> {
                visible = approach(visible, 1f, 6f, dt)
                bg = approach(bg, 1f, 4f, dt)
                r = approach(r, bigR, 6f, dt)
                stroke = approach(stroke, if (white) 4f.dp else 8f.dp, 6f, dt)
                cx = approach(cx, width / 2f, 6f, dt); cy = approach(cy, height * 0.42f, 6f, dt)
                opacity = approach(opacity, 1f, 6f, dt)
                spinSpeed = approach(spinSpeed, 90f, 3f, dt)
                orbitAt += dt
                if (orbitAt > 0.06f / density) {
                    orbitAt = 0f
                    val a = Math.toRadians((-90f + 360f * shown).toDouble()).toFloat()
                    sparkle(cx + cos(a) * r, cy + sin(a) * r)
                }
            }
            Phase.DONE -> {
                check = approach(check, 1f, 7f, dt)
                if (tt > 850f) handOff?.let { h -> handOff = null; h(cx, cy, r) }
                if (tt > 900f) { visible = approach(visible, 0f, 7f, dt); if (!keepBackdrop) bg = approach(bg, 0f, 7f, dt); r += 30f.dp * dt }
                if (tt > 1500f) { phase = Phase.HIDDEN; parts.clear(); if (!keepBackdrop) onBlur?.invoke(0f); onFinished?.invoke() }
            }
        }
        shown = approach(shown, target, 7f, dt)
        spin = (spin + spinSpeed * dt) % 360f
        val it = parts.iterator()
        while (it.hasNext()) {
            val p = it.next()
            p.life += dt
            if (p.life >= p.max) { it.remove(); continue }
            p.x += p.vx * dt; p.y += p.vy * dt
            p.vx *= (1f - 1.6f * dt); p.vy = p.vy * (1f - 1.6f * dt) + 30f.dp * dt
            p.spin += 4f * dt
        }
        onBlur?.invoke(bg)
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = ((now - last) / 1000f).coerceIn(0f, 0.05f)
        last = now
        step(dt)
        if (phase == Phase.HIDDEN && parts.isEmpty()) { running = false; return }

        if (bg > 0.01f) {
            dim.color = Theme.withAlpha(0xFF05070F.toInt(), 0.55f * bg * visible.coerceAtLeast(if (phase == Phase.DONE) 0f else 1f))
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dim)
        }

        val a = (opacity * visible).coerceIn(0f, 1f)
        if (phase != Phase.HIDDEN) {
            // white: a soft sheen travels round an otherwise pure-white ring
            val sweep = if (white) SweepGradient(cx, cy, intArrayOf(Color.WHITE, 0xFFE6EBF5.toInt(), Color.WHITE, 0xFFF7F9FF.toInt(), Color.WHITE), null)
                else SweepGradient(cx, cy, intArrayOf(Theme.accent, 0xFF67E8F9.toInt(), 0xFFB79CFF.toInt(), Theme.accent), null)
            m.setRotate(spin, cx, cy); sweep.setLocalMatrix(m)
            oval.set(cx - r, cy - r, cx + r, cy + r)
            when (phase) {
                Phase.TOP, Phase.BURST -> {
                    ring.shader = sweep; ring.strokeWidth = stroke; ring.alpha = (255 * a).toInt()
                    glow.shader = sweep; glow.strokeWidth = stroke * 3f; glow.alpha = (90 * a).toInt()
                    glow.maskFilter = blurSmall
                    if (phase == Phase.TOP && !handOpen) {
                        // three circling arcs
                        for (i in 0 until 3) c.drawArc(oval, spin + i * 120f, 80f, false, ring)
                    } else {
                        c.drawArc(oval, 0f, 360f, false, glow)
                        c.drawArc(oval, 0f, 360f, false, ring)
                        if (phase == Phase.TOP) { dot.color = Color.WHITE; dot.alpha = (220 * a).toInt(); val ang = Math.toRadians(spin.toDouble()); c.drawCircle(cx + (cos(ang) * r).toFloat(), cy + (sin(ang) * r).toFloat(), stroke * 1.1f, dot) }
                    }
                }
                Phase.TRAVEL, Phase.PROGRESS, Phase.DONE -> {
                    track.strokeWidth = stroke; track.alpha = (40 * visible).toInt()
                    c.drawArc(oval, 0f, 360f, false, track)
                    val sw = if (phase == Phase.TRAVEL) 360f else max(2f, 360f * shown)
                    ring.shader = sweep; ring.strokeWidth = stroke; ring.alpha = (255 * a).toInt()
                    glow.shader = sweep; glow.strokeWidth = stroke * (if (white) 4f else 2.6f); glow.alpha = ((if (white) 70 else 110) * a).toInt()
                    glow.maskFilter = blurBig
                    if (phase == Phase.TRAVEL) {
                        val open = ease(t() / 650f)
                        // the ring "opens": a gap grows and closes again as it lands
                        val gap = 140f * sin(open * 3.1416f)
                        c.drawArc(oval, spin + gap / 2, 360f - gap, false, glow)
                        c.drawArc(oval, spin + gap / 2, 360f - gap, false, ring)
                    } else {
                        c.drawArc(oval, -90f, sw, false, glow)
                        c.drawArc(oval, -90f, sw, false, ring)
                    }
                    if (phase != Phase.TRAVEL) {
                        val v = visible
                        if (phase == Phase.DONE && check > 0.05f) drawCheck(c, v)
                        else {
                            pct.textSize = r * 0.46f; pct.alpha = (255 * v).toInt()
                            c.drawText("${(shown * 100).toInt()}%", cx, cy + pct.textSize * 0.36f, pct)
                        }
                        head.textSize = 17f.dp; head.alpha = (255 * v).toInt()
                        small.textSize = 13f.dp; small.alpha = (190 * v).toInt()
                        val ty = cy + r + 40f.dp
                        val t1 = if (phase == Phase.DONE) doneMsg.ifEmpty { if (ok) "Done" else "Couldn't finish" } else title
                        c.drawText(t1, cx, ty, head)
                        if (subtitle.isNotEmpty()) c.drawText(subtitle, cx, ty + 22f.dp, small)
                    }
                }
                else -> {}
            }
        }
        for (p in parts) {
            val life = 1f - p.life / p.max
            dot.color = p.color; dot.alpha = (255 * life * life.coerceAtMost(1f)).toInt().coerceIn(0, 255)
            if (p.star) drawStar(c, p.x, p.y, p.size * (0.6f + life), p.spin) else c.drawCircle(p.x, p.y, p.size * life, dot)
        }
        postInvalidateOnAnimation()
    }

    private fun drawCheck(c: Canvas, v: Float) {
        val k = check
        val s = r * 0.42f
        val p1x = cx - s * 0.9f; val p1y = cy
        val p2x = cx - s * 0.25f; val p2y = cy + s * 0.62f
        val p3x = cx + s * 0.95f; val p3y = cy - s * 0.6f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = if (white) 5f.dp else 7f.dp; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = if (ok) Color.WHITE else 0xFFFF6B7A.toInt(); alpha = (255 * v).toInt() }
        if (!ok) {
            c.drawLine(cx - s * 0.6f, cy - s * 0.6f, cx - s * 0.6f + s * 1.2f * k, cy - s * 0.6f + s * 1.2f * k, paint)
            if (k > 0.5f) c.drawLine(cx + s * 0.6f, cy - s * 0.6f, cx + s * 0.6f - s * 1.2f * (k - 0.5f) * 2, cy - s * 0.6f + s * 1.2f * (k - 0.5f) * 2, paint)
            return
        }
        val path = Path()
        path.moveTo(p1x, p1y)
        val k1 = (k / 0.4f).coerceIn(0f, 1f)
        path.lineTo(p1x + (p2x - p1x) * k1, p1y + (p2y - p1y) * k1)
        if (k > 0.4f) { val k2 = ((k - 0.4f) / 0.6f).coerceIn(0f, 1f); path.lineTo(p2x + (p3x - p2x) * k2, p2y + (p3y - p2y) * k2) }
        c.drawPath(path, paint)
    }

    private fun drawStar(c: Canvas, x: Float, y: Float, s: Float, rot: Float) {
        star.reset()
        for (i in 0 until 8) {
            val ang = rot + i * 0.7854f
            val rr = if (i % 2 == 0) s * 2.2f else s * 0.55f
            val px = x + cos(ang) * rr; val py = y + sin(ang) * rr
            if (i == 0) star.moveTo(px, py) else star.lineTo(px, py)
        }
        star.close()
        c.drawPath(star, dot)
    }
}
