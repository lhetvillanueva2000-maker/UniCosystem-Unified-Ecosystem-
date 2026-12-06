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
 * A glass card. Two looks, switched live from Settings:
 *  - Frosted: calm, even milky surface with a thin edge.
 *  - Liquid: refractive edge light, inner glow and a specular sheen that follows your finger.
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
            override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, cornerDp.dp) }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { rebuild() }

    private fun rebuild() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f) return
        val liquid = Theme.liquid
        val d = density
        val a = Theme.withAlpha(Theme.WHITE, 1f)
        if (liquid) {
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
            fill.color = Theme.withAlpha(a, 0.085f * d)
            edge.strokeWidth = 1f.dp
            edge.shader = null
            edge.color = Theme.withAlpha(a, 0.17f)
            sheen.shader = null
            glow.shader = null
        }
        base.color = Theme.withAlpha(0xFF070C20.toInt(), 0.34f * d.coerceAtMost(1.4f))
        baseAlpha = base.alpha
        rect.set(0f, 0f, w, h)
        path.reset()
        path.addRoundRect(rect, cornerDp.dp, cornerDp.dp, Path.Direction.CW)
    }

    override fun dispatchDraw(c: Canvas) {
        val r = cornerDp.dp
        val w = width.toFloat()
        val h = height.toFloat()
        var blurred = false
        val bd = backdrop
        if (bd != null) blurred = bd.draw(c, width, height, path, 22f.dp, Theme.liquid, r, 14f.dp)
        base.alpha = if (blurred) (baseAlpha * 0.4f).toInt() else baseAlpha
        c.drawRoundRect(0f, 0f, w, h, r, r, base)
        c.drawRoundRect(0f, 0f, w, h, r, r, fill)
        if (tint != 0) {
            val tp = Paint(Paint.ANTI_ALIAS_FLAG)
            tp.color = Theme.withAlpha(tint, 0.10f)
            c.drawRoundRect(0f, 0f, w, h, r, r, tp)
        }
        if (Theme.liquid) {
            c.drawRoundRect(0f, 0f, w, h, r, r, glow)
            c.save()
            c.clipPath(path)
            c.drawRoundRect(0f, 0f, w, h, r, r, sheen)
            c.drawRoundRect(2.5f.dp, 2.5f.dp, w - 2.5f.dp, h - 2.5f.dp, r - 2f.dp, r - 2f.dp, inner)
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
