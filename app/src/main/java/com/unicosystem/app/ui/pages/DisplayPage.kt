package com.unicosystem.app.ui.pages

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.unicosystem.app.core.ActivityLauncher
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.dpi
import com.unicosystem.app.feature.aod.AodConfig
import com.unicosystem.app.feature.aod.AodView
import com.unicosystem.app.feature.aod.CLOCK_STYLES
import com.unicosystem.app.feature.display.DisplayController
import com.unicosystem.app.feature.udf.FP_ANIMS
import com.unicosystem.app.feature.udf.FP_STYLES
import com.unicosystem.app.feature.udf.FingerprintView
import com.unicosystem.app.feature.udf.UdfActivity
import com.unicosystem.app.feature.udf.UdfConfig
import com.unicosystem.app.ui.kit.ChipRow
import com.unicosystem.app.ui.kit.ColorDots
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.Segmented
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add

/** A phone-shaped, scaled-down copy of [inner] (which is laid out at real screen size). */
class ScaledPreview(ctx: Context, private val inner: View, private val interactive: ((Float, Float) -> Unit)? = null) : FrameLayout(ctx) {
    private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f.dp; color = Theme.withAlpha(Theme.WHITE, 0.30f) }
    private val sw = resources.displayMetrics.widthPixels
    private val sh = resources.displayMetrics.heightPixels

    init {
        clipToOutline = true
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, 26f.dp) }
        }
        setWillNotDraw(false)
        inner.pivotX = 0f; inner.pivotY = 0f
        addView(inner, LayoutParams(sw, sh))
    }

    override fun onMeasure(w: Int, h: Int) {
        val width = (180f.dp).toInt()
        setMeasuredDimension(width, (width * sh.toFloat() / sw).toInt())
        measureChildren(MeasureSpec.makeMeasureSpec(sw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(sh, MeasureSpec.EXACTLY))
    }

    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) {
        inner.layout(0, 0, sw, sh)
        val s = (r - l).toFloat() / sw
        inner.scaleX = s; inner.scaleY = s
    }

    override fun dispatchDraw(c: Canvas) {
        super.dispatchDraw(c)
        c.drawRoundRect(1.5f.dp, 1.5f.dp, width - 1.5f.dp, height - 1.5f.dp, 26f.dp, 26f.dp, frame)
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean = interactive != null

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val cb = interactive ?: return false
        if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) {
            parent?.requestDisallowInterceptTouchEvent(true)
            cb((e.x / width).coerceIn(0.04f, 0.96f), (e.y / height).coerceIn(0.04f, 0.96f))
        }
        return true
    }
}

/** Display tab: AOD and the fingerprint target, side by side as two sub-tabs. */
class DisplayPage(ctx: Context) : Page(ctx) {
    private val scaffold = Scaffold(ctx, "Display", "Lock screen, always-on and fingerprint", back = { host.pop() })
    override val view: View get() = scaffold
    private val holder = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private var aodPreview: AodView? = null
    private val seg = Segmented(ctx, listOf("Always-on", "Fingerprint"))

    init {
        scaffold.content.add(seg, bottom = 18)
        scaffold.content.add(holder)
        seg.onSelect = { show(it) }
        show(Prefs.int("display_tab", 0).coerceIn(0, 1))
        seg.select(Prefs.int("display_tab", 0).coerceIn(0, 1), false)
    }

    override fun onShow() {
        aodPreview?.start()
        AodConfig.onMediaChanged = { show(0) }
    }

    override fun onHide() {
        aodPreview?.stop()
        AodConfig.onMediaChanged = null
    }

    private fun show(tab: Int) {
        Prefs.set("display_tab", tab)
        aodPreview?.stop(); aodPreview = null
        holder.removeAllViews()
        if (tab == 0) buildAod() else buildUdf()
    }

    // ---- AOD ---------------------------------------------------------------------------------

    private fun buildAod() {
        val h = holder
        h.add(ctx.switchRow(Icon.MOON, "Always-on display", "A black, battery-friendly clock that shows over the lock screen", AodConfig.enabled) {
            Prefs.setModule(Prefs.Module.AOD, it)
            if (it && !Perms.canOverlay(ctx)) host.toast("Works best with 'Display over other apps' — see Setup")
        }, bottom = 16)

        val prev = AodView(ctx, preview = true)
        aodPreview = prev
        val frame = ScaledPreview(ctx, prev)
        val center = LinearLayout(ctx).apply { gravity = Gravity.CENTER }
        center.addView(frame)
        h.add(center, bottom = 12)
        prev.start()
        h.add(GlassButton(ctx, "Try it now", primary = true) { DisplayController.showAod(8, ctx) }, bottom = 18)

        h.add(sectionLabel("Clock style"), bottom = 10)
        h.add(ChipRow(ctx, CLOCK_STYLES, AodConfig.style) { AodConfig.style = it; prev.applyConfig() }, bottom = 14)
        h.add(sectionLabel("Colour"), bottom = 2)
        h.add(ColorDots(ctx, true, AodConfig.colorIdx) { AodConfig.colorIdx = it; prev.applyConfig() }, bottom = 10)
        h.add(ctx.switchRow(null, "Show seconds", "Uses a little more battery", AodConfig.showSeconds) { AodConfig.showSeconds = it; prev.applyConfig() }, bottom = 10)
        h.add(ctx.switchRow(null, "Show the date", null, AodConfig.showDate) { AodConfig.showDate = it; prev.applyConfig() }, bottom = 10)
        h.add(ctx.switchRow(null, "Show the battery", null, AodConfig.showBattery) { AodConfig.showBattery = it; prev.applyConfig() }, bottom = 18)

        h.add(sectionLabel("When it appears"), bottom = 10)
        val seg2 = Segmented(ctx, listOf("Screen off", "After wake", "Manual"))
        seg2.select(AodConfig.trigger, false)
        seg2.onSelect = { AodConfig.trigger = it }
        h.add(seg2, bottom = 8)
        h.add(caption("Screen off keeps the display lit at very low brightness after it would turn off (the screen blinks once). After wake shows it on the lock screen for a few seconds when you wake the phone, for example by double tapping. Manual only uses the button above."), bottom = 10)
        h.add(ctx.sliderRow("Stay for (after wake)", 0f, 60f, AodConfig.durationSec.toFloat(), 5f, { if (it < 1f) "Until tapped" else "${it.toInt()} s" }) { AodConfig.durationSec = it.toInt() }, bottom = 18)

        h.add(sectionLabel("GIF or picture"), bottom = 10)
        val has = AodConfig.hasMedia(ctx)
        h.add(GlassButton(ctx, if (has) "Change GIF / picture" else "Choose a GIF or picture") { host.pickGif() }, bottom = 10)
        if (has) {
            h.add(ctx.switchRow(null, "Show it", null, AodConfig.gifOn) { AodConfig.gifOn = it; prev.applyConfig() }, bottom = 10)
            h.add(ctx.sliderRow("Opacity", 10f, 100f, AodConfig.gifOpacity.toFloat(), 5f, { "${it.toInt()}%" }) { AodConfig.gifOpacity = it.toInt(); prev.applyConfig() }, bottom = 10)
            h.add(ctx.sliderRow("Size", 12f, 55f, AodConfig.gifHeightPct.toFloat(), 1f, { "${it.toInt()}% of screen" }) { AodConfig.gifHeightPct = it.toInt(); prev.applyConfig() }, bottom = 10)
            h.add(GlassButton(ctx, "Remove") { AodConfig.mediaFile(ctx).delete(); show(0) }, bottom = 10)
        }
        h.add(ctx.performanceSection("aod") { prev.applyConfig() }, top = 8)
    }

    // ---- UDF ---------------------------------------------------------------------------------

    private fun buildUdf() {
        val h = holder
        h.add(ctx.switchRow(Icon.FINGERPRINT, "Fingerprint target", "Shows over the lock screen after your face scan", UdfConfig.enabled) {
            Prefs.setModule(Prefs.Module.UDF, it)
            if (it && !Perms.canOverlay(ctx)) host.toast("Works best with 'Display over other apps' — see Setup")
        }, bottom = 10)
        h.add(caption("It only unlocks once the FACE scan has recognised you (lock screen set to stay until you swipe). Before that, touching it just says the face scan is needed."), bottom = 16)

        // preview: a wallpaper-like gradient with the fingerprint where it will be
        val stage = object : FrameLayout(ctx) {
            private val bg = Paint()
            override fun onSizeChanged(w: Int, hh: Int, ow: Int, oh: Int) {
                bg.shader = LinearGradient(0f, 0f, w.toFloat(), hh.toFloat(), intArrayOf(0xFF1B2A6B.toInt(), 0xFF0A1230.toInt(), 0xFF2A1458.toInt()), null, Shader.TileMode.CLAMP)
            }
            override fun onDraw(c: Canvas) { c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bg) }
            init { setWillNotDraw(false) }
        }
        val fp = FingerprintView(ctx)
        UdfConfig.apply(fp)
        fp.locked = false
        val size = { UdfConfig.sizeDp.dpi }
        stage.addView(fp, FrameLayout.LayoutParams(size(), size() + 22.dpi))
        fun place() {
            val dm = ctx.resources.displayMetrics
            fp.layoutParams = FrameLayout.LayoutParams(size(), size() + 22.dpi)
            fp.x = dm.widthPixels * UdfConfig.xPct / 100f - size() / 2f
            fp.y = dm.heightPixels * UdfConfig.yPct / 100f - size() / 2f
        }
        stage.post { place() }
        val prev = ScaledPreview(ctx, stage) { fx, fy ->
            UdfConfig.xPct = (fx * 100).toInt(); UdfConfig.yPct = (fy * 100).toInt(); place()
        }
        val center = LinearLayout(ctx).apply { gravity = Gravity.CENTER }
        center.addView(prev)
        h.add(center, bottom = 8)
        h.add(caption("Drag inside the preview to place it over your sensor."), bottom = 12)
        val demo = hbox()
        demo.add(GlassButton(ctx, "Play unlock") { fp.setState(FingerprintView.State.SCAN); com.unicosystem.app.core.Ui.postDelayed(1100) { fp.playOk() } }, w = 0, weight = 1f, right = 10)
        demo.add(GlassButton(ctx, "Play 'not yet'") { fp.playFail("Face scan needed") }, w = 0, weight = 1f)
        h.add(demo, bottom = 10)
        h.add(GlassButton(ctx, "Show it on the real screen", primary = true) {
            ActivityLauncher.launch(ctx, UdfActivity::class.java)
            host.toast("Opened. Press Back to close it.")
        }, bottom = 18)

        h.add(sectionLabel("Look"), bottom = 10)
        h.add(ChipRow(ctx, FP_STYLES, UdfConfig.style) { UdfConfig.style = it; UdfConfig.apply(fp) }, bottom = 14)
        h.add(sectionLabel("Animation"), bottom = 10)
        h.add(ChipRow(ctx, FP_ANIMS, UdfConfig.anim) { UdfConfig.anim = it; UdfConfig.apply(fp); fp.setState(FingerprintView.State.SCAN); com.unicosystem.app.core.Ui.postDelayed(1300) { fp.setState(FingerprintView.State.IDLE) } }, bottom = 14)
        h.add(sectionLabel("Colour"), bottom = 2)
        h.add(ColorDots(ctx, false, UdfConfig.colorIdx) { UdfConfig.colorIdx = it; UdfConfig.apply(fp) }, bottom = 10)
        h.add(ctx.sliderRow("Size", 48f, 120f, UdfConfig.sizeDp.toFloat(), 2f, { "${it.toInt()} dp" }) { UdfConfig.sizeDp = it.toInt(); place() }, bottom = 10)
        h.add(ctx.sliderRow("Horizontal position", 5f, 95f, UdfConfig.xPct.toFloat(), 1f, { "${it.toInt()}%" }) { UdfConfig.xPct = it.toInt(); place() }, bottom = 10)
        h.add(ctx.sliderRow("Vertical position", 5f, 95f, UdfConfig.yPct.toFloat(), 1f, { "${it.toInt()}%" }) { UdfConfig.yPct = it.toInt(); place() }, bottom = 10)
        h.add(ctx.sliderRow("Opacity", 30f, 100f, UdfConfig.opacity.toFloat(), 5f, { "${it.toInt()}%" }) { UdfConfig.opacity = it.toInt(); UdfConfig.apply(fp) }, bottom = 10)
        h.add(ctx.switchRow(null, "Idle breathing", "Gentle pulse while waiting", UdfConfig.breathing) { UdfConfig.breathing = it; UdfConfig.apply(fp) }, bottom = 10)
        h.add(ctx.switchRow(null, "Vibration", null, UdfConfig.haptics) { UdfConfig.haptics = it; UdfConfig.apply(fp) }, bottom = 10)
        h.add(ctx.switchRow(null, "Also show in the always-on display", null, UdfConfig.inAod) { UdfConfig.inAod = it }, bottom = 18)
        h.add(ctx.performanceSection("udf") { UdfConfig.apply(fp) })
    }
}
