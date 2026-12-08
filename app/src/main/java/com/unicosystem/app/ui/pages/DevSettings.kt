package com.unicosystem.app.ui.pages

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.LinearLayout
import com.unicosystem.app.BuildInfo
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.shizuku.Priv
import com.unicosystem.app.feature.account.DevMode
import com.unicosystem.app.feature.gestures.GestureService
import com.unicosystem.app.feature.island.IslandController
import com.unicosystem.app.ui.AppHost
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.SheetLayer
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.caption
import com.unicosystem.app.ui.kit.heading
import com.unicosystem.app.ui.kit.label
import com.unicosystem.app.ui.kit.sectionLabel
import com.unicosystem.app.ui.kit.vbox

/** Settings → Developer, and the debug menu behind the corner button. Developer mode only. */
object DevSettings {

    fun build(ctx: Context, host: AppHost, c: LinearLayout, refresh: () -> Unit) {
        c.add(ctx.sectionLabel("Developer"), bottom = 6)
        c.add(ctx.caption("Debug tools for this phone. They show information but never skip pairing or the permission questions on your other devices."), bottom = 14)
        fun row(icon: Icon, title: String, sub: String, go: () -> Unit) {
            val r = GlassRow(ctx, icon, title, sub, IconView(ctx, Icon.CHEVRON, Theme.TEXT3, 18f))
            r.pressable = true
            r.setOnClickListener { go() }
            c.add(r, bottom = 10)
        }
        row(Icon.CHIP, "Diagnostics", "The app's log, with a copy button") { host.push(DiagnosticsPage(ctx)) }
        row(Icon.SLIDERS, "Debug menu", "Live state, tests and switches") { debugMenu(ctx, host) }
        row(Icon.HAND, "Hand Tracking Lab", "Engine read-outs and the debug overlay") {
            ctx.startActivity(Intent(ctx, com.handsight.engine.playground.HandSightPlaygroundActivity::class.java))
        }
        c.add(ctx.switchRow(Icon.CHIP, "Verbose log", "Log more detail (uses a little more battery)", Prefs.bool("dev_verbose", false)) { Prefs.set("dev_verbose", it) }, bottom = 10)
        c.add(GlassButton(ctx, "Turn developer mode off") { DevMode.turnOff(); host.toast("Developer mode is off"); refresh() }, w = -1, top = 6, bottom = 8)
        c.add(GlassButton(ctx, "Forget the developer passphrase") { DevMode.reset(); host.toast("Passphrase forgotten"); refresh() }, w = -1, bottom = 18)
    }

    /** The debug menu (the corner button in Settings). */
    fun debugMenu(ctx: Context, host: AppHost) {
        if (!DevMode.on) return
        val s = SheetLayer.body(ctx)
        s.add(ctx.heading("Debug menu"), bottom = 10)
        val peers = Hub.peers()
        val info = buildString {
            append("UniCosystem ${BuildInfo.VERSION} · Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})\n")
            append("${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}\n")
            append("Shizuku: ${Priv.state}\n")
            append("Linked: ${peers.size}  ${peers.joinToString { it.peerName }}\n")
            append("Offscreen gestures: ${if (GestureService.running) (if (GestureService.watching) "watching" else "paused") else "off"}\n")
            append("Theme: ${com.unicosystem.app.ui.kit.ThemePacks.current.name}\n")
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            append("Battery saver: ${pm.isPowerSaveMode} · ignoring optimisations: ${pm.isIgnoringBatteryOptimizations(ctx.packageName)}")
        }
        s.add(ctx.label(info, 12f, Theme.TEXT2, Theme.mono), bottom = 14)
        val grid = ctx.vbox()
        fun b(t: String, f: () -> Unit) = grid.add(GlassButton(ctx, t) { f() }, w = -1, bottom = 8)
        b("Test the island") { IslandController.test("Debug", "Island test from the debug menu") }
        b("Copy the log") {
            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("UniCosystem log", Diag.dump()))
            host.toast("Copied")
        }
        b("Clear the log") { Diag.clear(); host.toast("Cleared") }
        b("Show the first-start welcome again") { com.unicosystem.app.feature.account.Account.guestChosen = false; host.sheets.dismiss(); AccountSettings.welcome(ctx, host) }
        val sv = android.widget.ScrollView(ctx)
        sv.addView(grid)
        s.add(sv, h = (ctx.resources.displayMetrics.heightPixels * 0.4f).toInt())
        host.sheets.show(s)
    }
}
