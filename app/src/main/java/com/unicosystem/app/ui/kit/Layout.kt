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
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.dpi

/** System bar sizes, updated by the hosting activity. */
object Insets {
    @Volatile var top = 0
    @Volatile var bottom = 0
    @Volatile var ime = 0
    val dockSpace: Int get() = (72f.dp + 14f.dp).toInt() + bottom + 28.dpi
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
        content.setPadding(22.dpi, 0, 22.dpi, 0)

        if (back != null) {
            val b = GlassPanel(ctx).apply { cornerDp = 22f; pressable = true; setOnClickListener { back() } }
            b.addView(IconView(ctx, Icon.BACK, Theme.TEXT, 22f), FrameLayout.LayoutParams(44.dpi, 44.dpi, android.view.Gravity.CENTER))
            content.add(b, w = 44.dpi, h = 44.dpi, bottom = 10)
        }
        content.add(ctx.pageTitle(title), bottom = if (subtitle == null) 18 else 6)
        if (subtitle != null) content.add(ctx.body(subtitle), bottom = 20)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        applyInsets()
    }

    fun applyInsets() {
        setPadding(0, Insets.top + 18.dpi, 0, Insets.dockSpace)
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
        val liquid = Theme.liquid
        val dist = (if (liquid) 90f else 28f).dp * dir
        inn.alpha = 0f
        inn.translationX = dist
        inn.scaleX = if (liquid) 0.93f else 0.985f
        inn.scaleY = if (liquid) 0.97f else 0.985f
        val inDur = if (liquid) 520L else 340L

        val set = AnimatorSet()
        val list = ArrayList<Animator>()
        list.add(ObjectAnimator.ofFloat(inn, View.ALPHA, 0f, 1f).apply { duration = 240; startDelay = 40 })
        list.add(ObjectAnimator.ofFloat(inn, View.TRANSLATION_X, dist, 0f).apply {
            duration = inDur; interpolator = if (liquid) OvershootInterpolator(0.9f) else DecelerateInterpolator(2f)
        })
        list.add(ObjectAnimator.ofFloat(inn, View.SCALE_X, inn.scaleX, 1f).apply { duration = inDur; interpolator = if (liquid) OvershootInterpolator(1.4f) else DecelerateInterpolator(2f) })
        list.add(ObjectAnimator.ofFloat(inn, View.SCALE_Y, inn.scaleY, 1f).apply { duration = inDur; interpolator = if (liquid) OvershootInterpolator(1.1f) else DecelerateInterpolator(2f) })
        list.add(ValueAnimator.ofFloat(26f, 0f).apply {
            duration = 360; interpolator = DecelerateInterpolator()
            addUpdateListener { blur(inn, (it.animatedValue as Float).dp) }
        })
        if (out != null) {
            list.add(ObjectAnimator.ofFloat(out, View.ALPHA, 1f, 0f).apply { duration = 170 })
            list.add(ObjectAnimator.ofFloat(out, View.TRANSLATION_X, 0f, -dist * 0.5f).apply { duration = 220 })
            list.add(ObjectAnimator.ofFloat(out, View.SCALE_X, 1f, if (liquid) 0.94f else 0.985f).apply { duration = 220 })
            list.add(ObjectAnimator.ofFloat(out, View.SCALE_Y, 1f, if (liquid) 0.94f else 0.985f).apply { duration = 220 })
            list.add(ValueAnimator.ofFloat(0f, 20f).apply { duration = 200; addUpdateListener { blur(out, (it.animatedValue as Float).dp) } })
        }
        set.playTogether(list)
        set.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(a: Animator) {
                if (out != null && out.tag === token) { blur(out, 0f); host.removeView(out); out.alpha = 1f; out.translationX = 0f; out.scaleX = 1f; out.scaleY = 1f }
                blur(inn, 0f)
                inn.alpha = 1f; inn.translationX = 0f; inn.scaleX = 1f; inn.scaleY = 1f
                done()
            }
        })
        set.start()
    }
}
