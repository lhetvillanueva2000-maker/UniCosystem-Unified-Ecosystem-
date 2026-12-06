package com.unicosystem.app.ui.pages

import android.Manifest
import android.app.Activity
import android.content.Context
import android.os.Build
import android.view.View
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.shizuku.Priv
import com.unicosystem.app.service.UniAccessibilityService
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.label

/** One place to switch on everything the features need. Green tick = done. */
class SetupPage(ctx: Context) : Page(ctx) {
    private val scaffold = Scaffold(ctx, "Setup", "Switch these on once. Everything is optional except the first three.", back = { host.pop() })
    override val view: View get() = scaffold
    private val list = vbox()
    private val priv: () -> Unit = { Ui.post { rebuild() } }

    companion object {
        /** Number of essential items still missing (drives the badge on Home). */
        fun missing(ctx: Context): Int {
            var n = 0
            if (!Perms.postNotifications(ctx)) n++
            if (!Perms.canOverlay(ctx)) n++
            if (!Perms.batteryUnrestricted(ctx)) n++
            return n
        }
    }

    init {
        scaffold.content.add(list)
        rebuild()
    }

    override fun onShow() { Priv.listeners.add(priv); rebuild() }
    override fun onHide() { Priv.listeners.remove(priv) }

    private fun item(icon: Icon, title: String, sub: String, done: Boolean, run: () -> Unit) {
        val trailing: View = if (done) IconView(ctx, Icon.CHECK, Theme.GOOD, 22f) else label("Set up", 13.5f, Theme.accent, Theme.medium)
        val r = GlassRow(ctx, icon, title, sub, trailing)
        r.pressable = true
        r.setOnClickListener { run() }
        list.add(r, bottom = 10)
    }

    private fun ask(vararg perms: String) {
        (ctx as? Activity)?.requestPermissions(perms, 99)
        Ui.postDelayed(1500) { rebuild() }
    }

    private fun rebuild() {
        list.removeAllViews()
        list.add(sectionLabel("Essentials"), bottom = 10)
        item(Icon.BELL, "Notifications", "Pairing requests, transfers, the running notice", Perms.postNotifications(ctx)) {
            if (Build.VERSION.SDK_INT >= 33) ask(Manifest.permission.POST_NOTIFICATIONS) else Perms.openAppDetails(ctx)
        }
        item(Icon.ISLAND, "Display over other apps", "Floating screen window, Dynamic Island, clipboard capture", Perms.canOverlay(ctx)) { Perms.openOverlay(ctx) }
        item(Icon.BOLT, "Run in the background", "Stops Android from putting the connection to sleep", Perms.batteryUnrestricted(ctx)) { Perms.openBatteryExemption(ctx) }

        list.add(sectionLabel("For features"), top = 8, bottom = 10)
        item(Icon.HAND, "Accessibility", "Remote touch, air-gesture actions, Back / Home", Perms.accessibilityOn(ctx) || UniAccessibilityService.available) { Perms.openAccessibility(ctx) }
        item(Icon.ISLAND, "Notification access", "Dynamic Island notifications and music controls", Perms.notificationListenerOn(ctx)) { Perms.openNotificationListener(ctx) }
        item(Icon.CAMERA, "Camera", "Air gestures", Perms.camera(ctx)) { ask(Manifest.permission.CAMERA) }
        item(Icon.PHONE, "Phone state and calls", "Call card on the island, answer with a gesture", Perms.phoneState(ctx) && Perms.answerCalls(ctx)) {
            ask(Manifest.permission.READ_PHONE_STATE, Manifest.permission.ANSWER_PHONE_CALLS)
        }
        item(Icon.FILES, "Photos", "Lets a device you share your screen with browse your photos", Perms.mediaImages(ctx)) {
            if (Build.VERSION.SDK_INT >= 33) ask(Manifest.permission.READ_MEDIA_IMAGES) else ask(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (Build.VERSION.SDK_INT >= 34) item(Icon.DISPLAY, "Full-screen alerts", "Lets AOD / fingerprint open over the lock screen", Perms.fullScreenIntent(ctx)) { Perms.openFullScreenIntent(ctx) }
        item(Icon.SHARE, "Install received apps", "Lets you tap a received .apk to install it", true) { Perms.openInstallUnknown(ctx) }

        list.add(sectionLabel("Shizuku (optional, recommended)"), top = 8, bottom = 10)
        val state = when (Priv.state) {
            Priv.State.READY -> "Connected. Live touch, deeper cleaning and some system toggles work. Shizuku is not root: Android still asks for some permissions yourself."
            Priv.State.CONNECTING -> "Connecting to the helper…"
            Priv.State.NEEDS_PERMISSION -> "Shizuku is running. Tap to allow UniCosystem."
            Priv.State.NOT_RUNNING -> "Shizuku is installed but not started. Open it and start it (wireless debugging)."
            Priv.State.NOT_INSTALLED -> "Optional. Install the Shizuku app for live touch and deeper cleaning. It is not root."
        }
        item(Icon.SHIELD, "Shizuku", state, Priv.state == Priv.State.READY) {
            when (Priv.state) {
                Priv.State.NEEDS_PERMISSION -> Priv.requestPermission()
                Priv.State.NOT_RUNNING -> Priv.openShizukuApp(ctx)
                Priv.State.NOT_INSTALLED -> host.toast("Install Shizuku from its GitHub / Play page, start it, then come back")
                else -> Priv.reconnect()
            }
        }
        if (Priv.isReady) {
            list.add(GlassButton(ctx, "Switch on Accessibility + Notification access for me", primary = true) {
                Priv.enableServices(); host.toast("Done — check the ticks"); Ui.postDelayed(1200) { rebuild() }
            }, top = 4, bottom = 10)
        }
    }
}
