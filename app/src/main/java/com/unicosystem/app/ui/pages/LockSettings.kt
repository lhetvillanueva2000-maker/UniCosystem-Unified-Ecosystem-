package com.unicosystem.app.ui.pages

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.widget.LinearLayout
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.feature.lock.AppLock
import com.unicosystem.app.ui.AppHost
import com.unicosystem.app.ui.kit.ChipRow
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.SheetLayer
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.caption
import com.unicosystem.app.ui.kit.heading
import com.unicosystem.app.ui.kit.sectionLabel
import com.unicosystem.app.ui.lock.SecretInput

/** Settings → App lock. */
object LockSettings {

    fun build(ctx: Context, host: AppHost, c: LinearLayout, refresh: () -> Unit) {
        val k = AppLock.kind
        val status = when (k) {
            AppLock.Kind.NONE -> "Off. Anyone holding this phone can open UniCosystem and control your other devices."
            AppLock.Kind.PIN -> "On, with a PIN."
            AppLock.Kind.PASSWORD -> "On, with a password."
            AppLock.Kind.PATTERN -> if (AppLock.patternLayers == 2) "On, with a stacked pattern (two patterns in a row)." else "On, with a pattern."
        }
        c.add(ctx.sectionLabel("App lock"), bottom = 6)
        c.add(ctx.caption(status), bottom = 14)

        c.add(ctx.sectionLabel(if (k == AppLock.Kind.NONE) "Choose a lock" else "Change the lock"), bottom = 10)
        fun choice(icon: Icon, title: String, sub: String, kind: AppLock.Kind, layers: Int) {
            val now = k == kind && (kind != AppLock.Kind.PATTERN || AppLock.patternLayers == layers)
            val r = GlassRow(ctx, icon, title, sub, IconView(ctx, if (now) Icon.CHECK else Icon.CHEVRON, if (now) Theme.accent else Theme.TEXT3, 18f))
            r.pressable = true
            r.setOnClickListener { confirmCurrent(ctx, host) { setNew(ctx, host, kind, layers, refresh) } }
            c.add(r, bottom = 10)
        }
        choice(Icon.KEYBOARD, "PIN", "At least ${AppLock.MIN_PIN} digits", AppLock.Kind.PIN, 1)
        choice(Icon.PEN, "Password", "At least ${AppLock.MIN_PASSWORD} characters. A short sentence is easy to remember", AppLock.Kind.PASSWORD, 1)
        choice(Icon.GRID, "Pattern", "Join at least ${AppLock.MIN_PATTERN_DOTS} dots", AppLock.Kind.PATTERN, 1)
        choice(Icon.GRID, "Stacked pattern", "Draw two patterns, one after the other", AppLock.Kind.PATTERN, 2)
        if (k != AppLock.Kind.NONE) {
            c.add(GlassButton(ctx, "Turn the app lock off") {
                confirmCurrent(ctx, host) { AppLock.clear(); host.toast("App lock is off"); refresh() }
            }, w = -1, top = 4, bottom = 18)

            c.add(ctx.sectionLabel("Unlocking"), bottom = 10)
            val bio = bioState(ctx)
            c.add(ctx.switchRow(Icon.FINGERPRINT, "Fingerprint or face", bio ?: "Opens the app without typing. Your ${k.name.lowercase()} still works, and is needed to change the lock", AppLock.biometrics && bio == null) {
                if (it && bio != null) { host.toast(bio); refresh(); return@switchRow }
                AppLock.biometrics = it
            }, bottom = 10)
            val ms = AppLock.unlockAnimMs
            c.add(ctx.sliderRow("Unlock animation", 0f, 2000f, ms.toFloat(), 100f, { if (it < 50f) "Off" else "%.1f s".format(it / 1000f) }) {
                AppLock.unlockAnimMs = it.toInt()
            }, bottom = 6)
            c.add(ctx.caption("How long the unlock animation plays. The app can't be touched until it ends."), bottom = 14)
            c.add(ctx.sectionLabel("Lock again after"), bottom = 8)
            val opts = listOf(0, 30, 60, 300, 900)
            c.add(ChipRow(ctx, listOf("Right away", "30 s", "1 min", "5 min", "15 min"), opts.indexOf(AppLock.relockAfterSec).coerceAtLeast(0)) {
                AppLock.relockAfterSec = opts[it]
            }, bottom = 6)
            c.add(ctx.caption("…in the background. It always locks when the phone restarts."), bottom = 14)
            c.add(ctx.switchRow(Icon.SHIELD, "Hide the app in Recents and screenshots", "Recent apps shows a blank card, and screenshots of UniCosystem come out black", Prefs.bool("lock_secure", true)) {
                Prefs.set("lock_secure", it)
            }, bottom = 10)
            c.add(GlassButton(ctx, "Lock now", primary = true) { AppLock.lockNow(); host.restart() }, w = -1, top = 4, bottom = 14)
        }
        c.add(ctx.caption("The lock protects this app's screens. Share prompts and \"allow this device?\" questions from your other devices still appear, so nothing gets stuck waiting. Wrong tries are limited: after 5, each wait doubles, from 30 seconds up to half an hour."), bottom = 18)
    }

    private fun bioState(ctx: Context): String? = try {
        val bm = ctx.getSystemService(BiometricManager::class.java)
        when (bm?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK)) {
            BiometricManager.BIOMETRIC_SUCCESS -> null
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> "Add a fingerprint or face in Android's settings first"
            else -> "This device has no fingerprint or face unlock the app can use"
        }
    } catch (_: Throwable) { "Not available on this device" }

    /** Asks for the current secret first (if there is one), then runs [then]. */
    private fun confirmCurrent(ctx: Context, host: AppHost, then: () -> Unit) {
        if (!AppLock.enabled) { then(); return }
        val s = SheetLayer.body(ctx)
        s.add(ctx.heading("Confirm it's you"), bottom = 14)
        lateinit var input: SecretInput
        input = SecretInput(ctx, AppLock.kind, AppLock.patternLayers, "Continue") { secret ->
            if (AppLock.waitMs() > 0) { input.wrong("Too many tries. Wait a little."); return@SecretInput }
            input.say("Checking…")
            Thread {
                val ok = AppLock.verify(secret)
                Ui.post {
                    if (ok) { input.hideKeyboard(); host.sheets.dismiss(); Ui.postDelayed(250) { then() } }
                    else input.wrong("That's not it")
                }
            }.start()
        }
        s.add(input, w = -1)
        host.sheets.show(s)
        if (AppLock.kind == AppLock.Kind.PASSWORD) input.focus()
    }

    /** New secret, entered twice. */
    private fun setNew(ctx: Context, host: AppHost, kind: AppLock.Kind, layers: Int, refresh: () -> Unit) {
        val s = SheetLayer.body(ctx)
        val title = ctx.heading(when (kind) {
            AppLock.Kind.PIN -> "New PIN"
            AppLock.Kind.PASSWORD -> "New password"
            else -> if (layers == 2) "New stacked pattern" else "New pattern"
        })
        s.add(title, bottom = 14)
        var first: String? = null
        lateinit var input: SecretInput
        input = SecretInput(ctx, kind, layers, "Next") { secret ->
            val f = first
            if (f == null) {
                val p = AppLock.problem(kind, secret, layers)
                if (p != null) { input.wrong(p); return@SecretInput }
                first = secret
                title.text = "Once more, to confirm"
                input.say(if (kind == AppLock.Kind.PATTERN) "Draw it again" else "Enter it again")
            } else if (f != secret) {
                first = null
                title.text = "They didn't match. Start again"
                input.wrong("Not the same")
            } else {
                input.say("Saving…")
                Thread {
                    AppLock.set(kind, secret, layers)
                    Ui.post {
                        input.hideKeyboard()
                        host.sheets.dismiss()
                        host.toast("App lock is on")
                        refresh()
                    }
                }.start()
            }
        }
        input.say(when (kind) {
            AppLock.Kind.PIN -> "At least ${AppLock.MIN_PIN} digits, then OK"
            AppLock.Kind.PASSWORD -> "At least ${AppLock.MIN_PASSWORD} characters"
            else -> if (layers == 2) "Draw pattern 1 of 2 (at least ${AppLock.MIN_PATTERN_DOTS} dots each)" else "Join at least ${AppLock.MIN_PATTERN_DOTS} dots"
        })
        s.add(input, w = -1)
        host.sheets.show(s)
        if (kind == AppLock.Kind.PASSWORD) input.focus()
    }
}
