package com.unicosystem.app.ui.kit

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.unicosystem.app.core.Metrics
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.dpi

/**
 * Bottom sheet that sits over a root FrameLayout. The panel really blurs whatever is under it
 * (the [source] view), so pages stay visible but soft behind it.
 */
class SheetLayer(ctx: Context, private val source: View?) : FrameLayout(ctx) {
    private var panel: SheetPanel? = null
    private var scrim = 0f
    private var onDismiss: (() -> Unit)? = null

    init {
        visibility = GONE
        setWillNotDraw(false)
    }

    val isOpen: Boolean get() = panel != null

    fun show(content: View, maxHeightFrac: Float = 0.86f, dismissed: (() -> Unit)? = null) {
        if (panel != null) closeNow()
        onDismiss = dismissed
        visibility = VISIBLE
        val p = SheetPanel(context, source)
        p.addView(content, FrameLayout.LayoutParams(MATCH, WRAP))
        p.maxFrac = maxHeightFrac
        val lp = LayoutParams(MATCH, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        lp.setMargins(10.dpi, 0, 10.dpi, 10.dpi + maxOf(Insets.bottom, Insets.ime))
        addView(p, lp)
        panel = p
        p.visibility = INVISIBLE
        p.post {
            p.translationY = p.height.toFloat() + 60f.dp
            p.visibility = VISIBLE
            val dur = if (Theme.animated) (if (Theme.liquid) 520L else 340L) else 0L
            ValueAnimator.ofFloat(p.translationY, 0f).apply {
                duration = dur
                interpolator = if (Theme.liquid) OvershootInterpolator(0.8f) else DecelerateInterpolator(2.2f)
                addUpdateListener { p.translationY = it.animatedValue as Float; scrim = 1f - (p.translationY / (p.height + 60f.dp)).coerceIn(0f, 1f); invalidate() }
                start()
            }
        }
    }

    /** Keeps the sheet above the keyboard / navigation bar. */
    fun onInsetsChanged() {
        val p = panel ?: return
        (p.layoutParams as LayoutParams).bottomMargin = 10.dpi + maxOf(Insets.bottom, Insets.ime)
        p.requestLayout()
    }

    fun dismiss() {
        val p = panel ?: return
        if (!Theme.animated) { closeNow(); return }
        ValueAnimator.ofFloat(p.translationY, p.height.toFloat() + 60f.dp).apply {
            duration = 240
            interpolator = DecelerateInterpolator()
            addUpdateListener { p.translationY = it.animatedValue as Float; scrim = 1f - (p.translationY / (p.height + 60f.dp)).coerceIn(0f, 1f); invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(a: android.animation.Animator) { closeNow() } })
            start()
        }
    }

    private fun closeNow() {
        panel?.let { removeView(it) }
        panel = null
        scrim = 0f
        visibility = GONE
        val d = onDismiss
        onDismiss = null
        d?.invoke()
    }

    override fun onDraw(c: Canvas) {
        if (scrim > 0f) c.drawColor(Theme.withAlpha(0xFF000000.toInt(), 0.45f * scrim))
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (panel != null && e.actionMasked == MotionEvent.ACTION_UP) dismiss()
        return panel != null
    }

    private class SheetPanel(ctx: Context, src: View?) : GlassPanel(ctx) {
        var maxFrac = 0.86f
        init {
            cornerDp = 30f
            density = 1.5f
            backdrop = Backdrop(this).also { it.source = src }
        }
        override fun onMeasure(w: Int, h: Int) {
            val maxH = (resources.displayMetrics.heightPixels * maxFrac).toInt()
            // sheets never get wider than MAX_SHEET_DP (tablets / landscape): centred instead
            val maxW = Metrics.MAX_SHEET_DP.dp.toInt()
            val ww = if (MeasureSpec.getSize(w) > maxW) MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.EXACTLY) else w
            super.onMeasure(ww, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
        }
        override fun onTouchEvent(e: MotionEvent): Boolean { return true }
    }

    companion object {
        fun body(ctx: Context): LinearLayout = ctx.vbox().apply { setPadding(20.dpi, 20.dpi, 20.dpi, 20.dpi) }
    }
}
