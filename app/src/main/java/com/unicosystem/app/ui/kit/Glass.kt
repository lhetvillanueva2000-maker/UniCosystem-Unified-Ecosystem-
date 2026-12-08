package com.unicosystem.app.ui.kit

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import com.unicosystem.app.core.dp

/**
 * A card. Its finish comes from the theme pack (Settings → Look & themes):
 *  - Frosted: calm, even milky surface with a thin edge.
 *  - Liquid: refractive edge light, inner glow and a specular sheen that follows your finger.
 *  - Solid: an opaque flat panel. Outline: a hairline and nothing else. Neon: a lit inner edge.
 * Only the two glass finishes blur what is behind them, so the others cost less to draw.
 */
open class GlassPanel(ctx: Context) : FrameLayout(ctx) {
    var cornerDp = 24f
        set(v) { field = v; rebuild(); invalidate() }
    /** 0..2 multiplier of how opaque the glass is. */
    var density = 1f
        set(v) { field = v; rebuild(); invalidate() }
    var tint = 0
        set(v) { field = v; rebuild(); invalidate() }
    var pressable = false
    var backdrop: Backdrop? = null

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val neon = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val base = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()
    private var pressT = 0f
    private var baseAlpha = 90
    private var px = 0f
    private var py = 0f
    private var anim: ValueAnimator? = null

    init {
        setWillNotDraw(false)
        clipChildren = true
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, Theme.corner(cornerDp).dp) }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { rebuild() }

    private fun rebuild() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f) return
        val sf = Theme.surface
        val pack = Theme.pack
        val d = density
        val a = Theme.withAlpha(Theme.WHITE, 1f)
        neon.shader = null
        if (sf == Surface.LIQUID) {
            fill.shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(Theme.withAlpha(a, 0.15f * d), Theme.withAlpha(a, 0.04f * d), Theme.withAlpha(a, 0.09f * d)),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
            )
            edge.strokeWidth = 1.3f.dp
            edge.shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(Theme.withAlpha(a, 0.70f), Theme.withAlpha(a, 0.06f), Theme.withAlpha(a, 0.50f)),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
            )
            inner.strokeWidth = 5f.dp
            inner.color = Theme.withAlpha(a, 0.035f)
            sheen.shader = LinearGradient(
                0f, 0f, 0f, h * 0.45f,
                intArrayOf(Theme.withAlpha(a, 0.16f), Theme.withAlpha(a, 0f)), null, Shader.TileMode.CLAMP
            )
            glow.shader = RadialGradient(
                w, h, maxOf(w, h) * 0.8f,
                Theme.withAlpha(if (tint != 0) tint else Theme.accent, 0.22f), 0, Shader.TileMode.CLAMP
            )
        } else {
            fill.shader = null
            sheen.shader = null
            glow.shader = null
            edge.shader = null
            edge.strokeWidth = 1f.dp
            when (sf) {
                Surface.SOLID -> {
                    fill.color = Theme.mix(pack.surfaceColor, Theme.WHITE, (d - 1f).coerceIn(0f, 1f) * 0.06f)
                    edge.color = Theme.withAlpha(a, 0.06f)
                }
                Surface.OUTLINE -> {
                    fill.color = Theme.withAlpha(a, 0.02f * d)
                    edge.color = pack.surfaceColor
                }
                Surface.NEON -> {
                    val lit = if (tint != 0) tint else Theme.accent
                    fill.color = Theme.withAlpha(pack.bg1, 0.55f)
                    edge.strokeWidth = 1.2f.dp
                    edge.shader = LinearGradient(0f, 0f, w, h,
                        intArrayOf(Theme.withAlpha(lit, 0.95f), Theme.withAlpha(lit, 0.25f), Theme.withAlpha(lit, 0.75f)),
                        floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
                    neon.strokeWidth = 6f.dp
                    neon.shader = LinearGradient(0f, 0f, w, h,
                        intArrayOf(Theme.withAlpha(lit, 0.16f), Theme.withAlpha(lit, 0.03f), Theme.withAlpha(lit, 0.12f)),
                        floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
                }
                else -> {   // FROSTED
                    fill.color = Theme.withAlpha(a, 0.085f * d)
                    edge.color = Theme.withAlpha(a, 0.17f)
                }
            }
        }
        base.color = when (sf) {
            Surface.SOLID -> 0
            Surface.OUTLINE -> Theme.withAlpha(pack.bg0, 0.35f * d.coerceAtMost(1.4f))
            else -> Theme.withAlpha(Theme.mix(0xFF070C20.toInt(), pack.bg0, 0.6f), 0.34f * d.coerceAtMost(1.4f))
        }
        baseAlpha = base.alpha
        rect.set(0f, 0f, w, h)
        path.reset()
        val cr = Theme.corner(cornerDp).dp
        path.addRoundRect(rect, cr, cr, Path.Direction.CW)
    }

    override fun dispatchDraw(c: Canvas) {
        val r = Theme.corner(cornerDp).dp
        val w = width.toFloat()
        val h = height.toFloat()
        val sf = Theme.surface
        val glass = sf == Surface.LIQUID || sf == Surface.FROSTED
        var blurred = false
        val bd = backdrop
        if (bd != null && glass) blurred = bd.draw(c, width, height, path, 22f.dp, sf == Surface.LIQUID, r, 14f.dp)
        base.alpha = if (blurred) (baseAlpha * 0.4f).toInt() else baseAlpha
        c.drawRoundRect(0f, 0f, w, h, r, r, base)
        c.drawRoundRect(0f, 0f, w, h, r, r, fill)
        if (tint != 0) {
            val tp = Paint(Paint.ANTI_ALIAS_FLAG)
            tp.color = Theme.withAlpha(tint, 0.10f)
            c.drawRoundRect(0f, 0f, w, h, r, r, tp)
        }
        if (sf == Surface.NEON) {
            c.drawRoundRect(3f.dp, 3f.dp, w - 3f.dp, h - 3f.dp, (r - 3f.dp).coerceAtLeast(0f), (r - 3f.dp).coerceAtLeast(0f), neon)
        }
        if (sf == Surface.LIQUID) {
            c.drawRoundRect(0f, 0f, w, h, r, r, glow)
            c.save()
            c.clipPath(path)
            c.drawRoundRect(0f, 0f, w, h, r, r, sheen)
            c.drawRoundRect(2.5f.dp, 2.5f.dp, w - 2.5f.dp, h - 2.5f.dp, (r - 2f.dp).coerceAtLeast(0f), (r - 2f.dp).coerceAtLeast(0f), inner)
            c.restore()
        }
        if (pressT > 0f) {
            val gp = Paint(Paint.ANTI_ALIAS_FLAG)
            gp.shader = RadialGradient(
                px, py, maxOf(w, h) * 0.7f,
                Theme.withAlpha(Theme.WHITE, (if (Theme.liquid) 0.26f else 0.12f) * pressT), 0, Shader.TileMode.CLAMP
            )
            c.save(); c.clipPath(path); c.drawRect(0f, 0f, w, h, gp); c.restore()
        }
        super.dispatchDraw(c)
        c.drawRoundRect(0.5f, 0.5f, w - 0.5f, h - 0.5f, r, r, edge)
    }

    private var downX = 0f
    private var downY = 0f
    private var longFired = false
    private val longPress = Runnable {
        if (isLongClickable) {
            longFired = true
            animPress(0f)
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            performLongClick()
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!pressable || !isEnabled) return super.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                px = e.x; py = e.y; downX = e.x; downY = e.y; longFired = false
                animPress(1f)
                if (isLongClickable) postDelayed(longPress, android.view.ViewConfiguration.getLongPressTimeout().toLong())
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                px = e.x; py = e.y
                val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
                if (kotlin.math.abs(e.x - downX) > slop || kotlin.math.abs(e.y - downY) > slop) removeCallbacks(longPress)
                invalidate(); return true
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                animPress(0f)
                if (!longFired && e.x in 0f..width.toFloat() && e.y in 0f..height.toFloat()) {
                    performClick()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(longPress); animPress(0f); return true }
        }
        return super.onTouchEvent(e)
    }

    override fun performClick(): Boolean { return super.performClick() }

    private fun animPress(to: Float) {
        anim?.cancel()
        val from = pressT
        val a = ValueAnimator.ofFloat(from, to)
        a.duration = if (to > from) 110 else if (Theme.liquid) 380 else 200
        a.interpolator = if (to > from) DecelerateInterpolator() else if (Theme.liquid) OvershootInterpolator(2.2f) else DecelerateInterpolator()
        a.addUpdateListener {
            val v = it.animatedValue as Float
            pressT = v.coerceAtLeast(0f)
            val s = 1f - 0.035f * v
            scaleX = s; scaleY = s
            invalidate()
        }
        anim = a
        a.start()
    }
}
