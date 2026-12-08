package com.unicosystem.app.ui.kit

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.unicosystem.app.core.Metrics
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.dpi

/** System bar + cutout sizes, updated by the hosting activity (see [com.unicosystem.app.ui.Edge]). */
object Insets {
    @Volatile var top = 0
    @Volatile var bottom = 0
    @Volatile var left = 0
    @Volatile var right = 0
    @Volatile var ime = 0
    val dockSpace: Int get() = (Metrics.DOCK_H.dp + 12f.dp).toInt() + bottom + 26.dpi
}

/** Side padding that keeps content in a centred column of at most [Metrics.MAX_COLUMN_DP]. */
fun columnPad(totalWidth: Int, minPadDp: Int = Metrics.PAGE_PAD): Int {
    val min = minPadDp.dpi
    val avail = totalWidth - Insets.left - Insets.right
    val extra = (avail - Metrics.MAX_COLUMN_DP.dp.toInt() - min * 2) / 2
    return min + extra.coerceAtLeast(0)
}

/**
 * Lays children out in equal columns that wrap: as many columns of at least [minCellDp] as fit,
 * capped at [maxCols]. Used for quick-action tiles so they never stretch across a tablet.
 */
class FlowGrid(ctx: Context, private val minCellDp: Int = 150, private val maxCols: Int = 4, private val gapDp: Int = 10) : ViewGroup(ctx) {
    private var cols = 2

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        val gap = gapDp.dpi
        cols = ((w + gap) / (minCellDp.dpi + gap)).coerceIn(1, maxCols)
        val cell = (w - gap * (cols - 1)) / cols
        var total = 0
        var rowH = 0
        var i = 0
        val shown = (0 until childCount).map { getChildAt(it) }.filter { it.visibility != GONE }
        for (c in shown) {
            c.measure(MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            rowH = maxOf(rowH, c.measuredHeight)
            i++
            if (i % cols == 0 || i == shown.size) { total += rowH + if (i < shown.size) gap else 0; rowH = 0 }
        }
        // second pass: make every cell in a row as tall as the tallest one
        var idx = 0
        while (idx < shown.size) {
            val row = shown.subList(idx, minOf(shown.size, idx + cols))
            val h = row.maxOf { it.measuredHeight }
            for (c in row) if (c.measuredHeight != h) c.measure(MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
            idx += cols
        }
        setMeasuredDimension(w, resolveSize(total, hSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val gap = gapDp.dpi
        val w = r - l
        val cell = (w - gap * (cols - 1)) / cols
        var x = 0
        var y = 0
        var col = 0
        var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            c.layout(x, y, x + cell, y + c.measuredHeight)
            rowH = maxOf(rowH, c.measuredHeight)
            col++
            if (col == cols) { col = 0; x = 0; y += rowH + gap; rowH = 0 } else x += cell + gap
        }
    }
}

/** Base class of every screen. */
abstract class Page(val ctx: Context) {
    lateinit var host: com.unicosystem.app.ui.AppHost
    abstract val view: View
    open val title: String = ""

    // shorthand so pages can write heading("..") instead of ctx.heading("..")
    protected fun heading(t: String) = ctx.heading(t)
    protected fun body(t: String) = ctx.body(t)
    protected fun caption(t: String) = ctx.caption(t)
    protected fun sectionLabel(t: String) = ctx.sectionLabel(t)
    protected fun label(t: CharSequence, sp: Float = 15f, color: Int = Theme.TEXT, font: android.graphics.Typeface = Theme.regular, gravity: Int = android.view.Gravity.START) =
        ctx.label(t, sp, color, font, gravity)
    protected fun vbox() = ctx.vbox()
    protected fun hbox() = ctx.hbox()

    open fun onShow() {}
    open fun onHide() {}
    open fun onBack(): Boolean = false
}

/** A scrolling page with a big light title, as used throughout the app. */
open class Scaffold(ctx: Context, title: String, subtitle: String? = null, back: (() -> Unit)? = null) : ScrollView(ctx) {
    val content: LinearLayout = ctx.vbox()

    init {
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_ALWAYS
        clipToPadding = false
        content.clipChildren = false
        addView(content, LayoutParams(MATCH, WRAP))
        content.setPadding(Metrics.PAGE_PAD.dpi, 0, Metrics.PAGE_PAD.dpi, 0)

        if (back != null) {
            val b = GlassPanel(ctx).apply { cornerDp = 20f; pressable = true; setOnClickListener { back() } }
            b.addView(IconView(ctx, Icon.BACK, Theme.TEXT, 20f), FrameLayout.LayoutParams(40.dpi, 40.dpi, android.view.Gravity.CENTER))
            content.add(b, w = 40.dpi, h = 40.dpi, bottom = 10)
        }
        content.add(ctx.pageTitle(title), bottom = if (subtitle == null) 16 else 4)
        if (subtitle != null) content.add(ctx.body(subtitle), bottom = 18)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        applyInsets()
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        // centred, capped column on tablets / landscape
        val pad = columnPad(MeasureSpec.getSize(wSpec))
        if (content.paddingLeft != pad) content.setPadding(pad, 0, pad, 0)
        super.onMeasure(wSpec, hSpec)
    }

    fun applyInsets() {
        setPadding(Insets.left, Insets.top + 14.dpi, Insets.right, Insets.dockSpace)
    }
}

object Transitions {
    private fun blur(v: View, r: Float) {
        if (Build.VERSION.SDK_INT >= 31) {
            v.setRenderEffect(if (r < 0.5f) null else RenderEffect.createBlurEffect(r, r, Shader.TileMode.DECAL))
        }
    }

    /** Replace [out] with [inn] inside [host]. [dir]: +1 comes from the right, -1 from the left, 0 plain. */
    fun swap(host: FrameLayout, out: View?, inn: View, dir: Int, done: () -> Unit = {}) {
        inn.tag = null
        val token = Any()
        out?.tag = token
        if (inn.parent == null) host.addView(inn, FrameLayout.LayoutParams(MATCH, MATCH))
        if (!Theme.animated) {
            if (out != null) host.removeView(out)
            inn.alpha = 1f; inn.translationX = 0f; inn.scaleX = 1f; inn.scaleY = 1f
            done(); return
        }
        val motion = Theme.pack.page
        val liquid = motion == PageMotion.SPRING
        val slides = motion == PageMotion.SPRING || motion == PageMotion.SLIDE
        val dist = if (slides) (if (liquid) 90f else 28f).dp * dir else 0f
        val rise = if (motion == PageMotion.RISE) 26f.dp else 0f
        val inScale = when (motion) { PageMotion.SPRING -> 0.93f; PageMotion.ZOOM -> 0.90f; PageMotion.FADE -> 1f; else -> 0.985f }
        inn.alpha = 0f
        inn.translationX = dist
        inn.translationY = rise
        inn.scaleX = inScale
        inn.scaleY = if (liquid) 0.97f else inScale
        val inDur = when (motion) { PageMotion.SPRING -> 520L; PageMotion.ZOOM -> 380L; PageMotion.FADE -> 260L; else -> 340L }
        val ease = if (liquid) OvershootInterpolator(0.9f) else DecelerateInterpolator(2f)

        val set = AnimatorSet()
        val list = ArrayList<Animator>()
        list.add(ObjectAnimator.ofFloat(inn, View.ALPHA, 0f, 1f).apply { duration = if (motion == PageMotion.FADE) 260 else 240; startDelay = 40 })
        if (dist != 0f) list.add(ObjectAnimator.ofFloat(inn, View.TRANSLATION_X, dist, 0f).apply { duration = inDur; interpolator = ease })
        if (rise != 0f) list.add(ObjectAnimator.ofFloat(inn, View.TRANSLATION_Y, rise, 0f).apply { duration = inDur; interpolator = DecelerateInterpolator(2.4f) })
        if (inScale != 1f) {
            list.add(ObjectAnimator.ofFloat(inn, View.SCALE_X, inn.scaleX, 1f).apply { duration = inDur; interpolator = if (liquid) OvershootInterpolator(1.4f) else DecelerateInterpolator(2f) })
            list.add(ObjectAnimator.ofFloat(inn, View.SCALE_Y, inn.scaleY, 1f).apply { duration = inDur; interpolator = if (liquid) OvershootInterpolator(1.1f) else DecelerateInterpolator(2f) })
        }
        if (motion != PageMotion.FADE) list.add(ValueAnimator.ofFloat(26f, 0f).apply {
            duration = 360; interpolator = DecelerateInterpolator()
            addUpdateListener { blur(inn, (it.animatedValue as Float).dp) }
        })
        if (out != null) {
            val outScale = when (motion) { PageMotion.SPRING -> 0.94f; PageMotion.ZOOM -> 1.05f; PageMotion.FADE -> 1f; else -> 0.985f }
            list.add(ObjectAnimator.ofFloat(out, View.ALPHA, 1f, 0f).apply { duration = 170 })
            if (dist != 0f) list.add(ObjectAnimator.ofFloat(out, View.TRANSLATION_X, 0f, -dist * 0.5f).apply { duration = 220 })
            if (outScale != 1f) {
                list.add(ObjectAnimator.ofFloat(out, View.SCALE_X, 1f, outScale).apply { duration = 220 })
                list.add(ObjectAnimator.ofFloat(out, View.SCALE_Y, 1f, outScale).apply { duration = 220 })
            }
            if (motion != PageMotion.FADE) list.add(ValueAnimator.ofFloat(0f, 20f).apply { duration = 200; addUpdateListener { blur(out, (it.animatedValue as Float).dp) } })
        }
        set.playTogether(list)
        set.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(a: Animator) {
                if (out != null && out.tag === token) { blur(out, 0f); host.removeView(out); out.alpha = 1f; out.translationX = 0f; out.translationY = 0f; out.scaleX = 1f; out.scaleY = 1f }
                blur(inn, 0f)
                inn.alpha = 1f; inn.translationX = 0f; inn.translationY = 0f; inn.scaleX = 1f; inn.scaleY = 1f
                done()
            }
        })
        set.start()
    }
}
