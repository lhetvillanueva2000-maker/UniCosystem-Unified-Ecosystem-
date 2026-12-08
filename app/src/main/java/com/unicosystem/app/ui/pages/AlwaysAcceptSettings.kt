package com.unicosystem.app.ui.pages

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.net.Pairing
import com.unicosystem.app.core.shizuku.Priv
import com.unicosystem.app.feature.screen.AlwaysAccept
import com.unicosystem.app.ui.AppHost
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.GlassSwitch
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.SheetLayer
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.body
import com.unicosystem.app.ui.kit.caption
import com.unicosystem.app.ui.kit.hbox
import com.unicosystem.app.ui.kit.heading

/** Settings → Sharing → "Always accept screen sharing", behind two warnings. */
object AlwaysAcceptSettings {

    fun row(ctx: Context, host: AppHost, refresh: () -> Unit): View {
        val sw = GlassSwitch(ctx)
        sw.set(AlwaysAccept.on)
        val sub = if (AlwaysAccept.on) {
            if (Priv.isReady) "On. Paired devices see this screen without asking; you get a notification each time"
            else "On. Android still asks its own \"Start recording?\" question each time unless Shizuku is running"
        } else "Off. Every request asks you first"
        val r = GlassRow(ctx, Icon.SHIELD, "Always accept screen sharing", sub, sw)
        r.pressable = true
        fun flip(want: Boolean) {
            if (!want) {
                AlwaysAccept.disable(ctx)
                sw.set(false, true)
                host.toast("Screen sharing will ask you again")
                refresh()
            } else {
                sw.set(false)
                warnFirst(ctx, host) { ok ->
                    if (ok) {
                        AlwaysAccept.enable(ctx) { skips ->
                            com.unicosystem.app.core.Ui.post {
                                host.toast(if (skips) "Always accept is on" else "Always accept is on. Android will still ask its own question (start Shizuku to skip it)")
                                refresh()
                            }
                        }
                    }
                    sw.set(ok, true)
                }
            }
        }
        sw.onChange = { flip(it) }
        r.setOnClickListener { flip(!AlwaysAccept.on) }
        return r
    }

    /** Warning 1 of 2: what it means. */
    private fun warnFirst(ctx: Context, host: AppHost, done: (Boolean) -> Unit) {
        var answered = false
        val control = Prefs.bool("scr_allow_control", true)
        val s = SheetLayer.body(ctx)
        val head = ctx.hbox()
        head.add(IconView(ctx, Icon.SHIELD, Theme.WARN, 24f), right = 10)
        head.add(ctx.heading("Always accept screen sharing?"), w = 0, weight = 1f)
        s.add(head, bottom = 6)
        s.add(ctx.caption("Warning 1 of 2"), bottom = 10)
        s.add(ctx.body(
            "Any device paired with this phone could start watching your screen at any time, without you tapping Allow." +
                (if (control) " Because \"Let viewers touch my screen\" is on, it could also tap and type on it." else "") +
                "\n\nThat includes everything on screen: passwords as you type them, messages, photos, codes and banking apps."
        ), bottom = 16)
        val row = ctx.hbox()
        row.add(GlassButton(ctx, "Cancel") { answered = true; host.sheets.dismiss(); done(false) }, w = 0, weight = 1f, right = 8)
        row.add(GlassButton(ctx, "Continue", primary = true) { answered = true; warnSecond(ctx, host, done) }, w = 0, weight = 1f)
        s.add(row)
        host.sheets.show(s) { if (!answered) done(false) }
    }

    /** Warning 2 of 2: who could do it, and a press-and-hold to confirm. */
    @SuppressLint("ClickableViewAccessibility")
    private fun warnSecond(ctx: Context, host: AppHost, done: (Boolean) -> Unit) {
        var answered = false
        val s = SheetLayer.body(ctx)
        val head = ctx.hbox()
        head.add(IconView(ctx, Icon.LOCK, Theme.BAD, 24f), right = 10)
        head.add(ctx.heading("Last check"), w = 0, weight = 1f)
        s.add(head, bottom = 6)
        s.add(ctx.caption("Warning 2 of 2"), bottom = 10)
        val paired = Pairing.list()
        val who = if (paired.isEmpty()) "No devices are paired yet; this will apply to every device you pair from now on."
        else "These devices could watch without asking:\n" + paired.joinToString("\n") { "• " + it.name }
        s.add(ctx.body(
            "If someone gets hold of one of these devices, they can watch this phone until you notice the notification. " +
                "Only turn this on if every paired device is yours and has a screen lock.\n\n$who"
        ), bottom = 10)
        s.add(ctx.caption(
            if (Priv.isReady) "Shizuku is running, so Android's own \"Start recording?\" question is skipped as well."
            else "Android will still ask its own \"Start recording?\" question each time. Start Shizuku to skip it too."
        ), bottom = 10)
        s.add(ctx.caption("You get a notification every time a share starts. Turn it off here at any time."), bottom = 16)

        val hold = GlassButton(ctx, "Press and hold to turn on", primary = true)
        var anim: ValueAnimator? = null
        hold.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    anim?.cancel()
                    anim = ValueAnimator.ofFloat(0f, 1f).apply {
                        duration = 2000
                        interpolator = LinearInterpolator()
                        addUpdateListener {
                            val left = 2f - 2f * (it.animatedValue as Float)
                            hold.text = "Keep holding… " + String.format(java.util.Locale.US, "%.1f s", left)
                            hold.scaleX = 1f - 0.03f * (it.animatedValue as Float); hold.scaleY = hold.scaleX
                        }
                        addListener(object : android.animation.AnimatorListenerAdapter() {
                            var cancelled = false
                            override fun onAnimationCancel(a: android.animation.Animator) { cancelled = true }
                            override fun onAnimationEnd(a: android.animation.Animator) {
                                if (cancelled || answered) return
                                answered = true
                                hold.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
                                host.sheets.dismiss()
                                done(true)
                            }
                        })
                        start()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!answered) { anim?.cancel(); hold.text = "Press and hold to turn on"; hold.scaleX = 1f; hold.scaleY = 1f }
                }
            }
            true
        }
        s.add(hold, w = -1, bottom = 8)
        s.add(GlassButton(ctx, "Keep asking me") { answered = true; host.sheets.dismiss(); done(false) }, w = -1)
        host.sheets.show(s) { if (!answered) { anim?.cancel(); done(false) } }
    }
}
