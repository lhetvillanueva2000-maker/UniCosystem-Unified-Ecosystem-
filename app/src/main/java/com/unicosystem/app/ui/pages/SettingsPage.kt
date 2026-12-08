package com.unicosystem.app.ui.pages

import android.content.Context
import android.view.View
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.net.BtLinks
import com.unicosystem.app.ui.kit.caption
import com.unicosystem.app.ui.kit.ChipRow
import com.unicosystem.app.ui.kit.ColorDots
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassField
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.Segmented
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.CustomIcons
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.SheetLayer
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.hbox
import com.unicosystem.app.ui.kit.vbox
import com.unicosystem.app.ui.kit.ThemePacks
import com.unicosystem.app.ui.kit.ThemePreview
import com.unicosystem.app.core.dp
import android.widget.LinearLayout

/**
 * Settings, in tabs: General, Look & themes, Sharing, Battery, App lock, Account & backup,
 * Voice commands, Widget, and Developer (only once developer mode is on).
 */
class SettingsPage(ctx: Context, startTab: Int = 0) : Page(ctx) {
    companion object {
        // tab positions: General, Look & themes, Sharing, Voice commands, Widget, App lock, Account & backup, (Developer)
        const val TAB_VOICE = 3
        const val TAB_WIDGET = 4
    }

    private val scaffold = Scaffold(ctx, "Settings", back = { host.pop() })
    override val view: View get() = scaffold
    private val btNote = ctx.caption("")
    private val tabBody = ctx.vbox()
    private var tabIndex = 0

    private class Tab(val name: String, val build: (LinearLayout) -> Unit)

    private val tabs: List<Tab> by lazy {
        val l = arrayListOf(
            Tab("General") { general(it) },
            Tab("Look & themes") { look(it) },
            Tab("Sharing") { sharing(it) },
        )
        l.addAll(extraTabs())
        l
    }

    private fun btStatus(): String = when {
        !BtLinks.enabled -> "Off: devices only connect over Wi-Fi or a hotspot."
        !BtLinks.permitted(ctx) -> "Needs the \"Nearby devices\" permission. Tap the switch again to allow it."
        !BtLinks.bluetoothOn(ctx) -> "Bluetooth is off on this device."
        BtLinks.running -> "On: looking for your paired devices over Bluetooth too."
        else -> BtLinks.lastError.ifEmpty { "Starting…" }
    }

    override fun onShow() {
        // tabs are built once the page is attached to its host (some need it straight away)
        if (!built) { built = true; showTab(tabIndex) }
        if (BtLinks.enabled && BtLinks.permitted(ctx) && !BtLinks.running) BtLinks.start(ctx)
        btNote.text = btStatus()
    }

    init {
        val c = scaffold.content
        if (com.unicosystem.app.feature.account.DevMode.on) {
            // developer mode: a debug button in the top corner, next to the back button's row
            val back = c.getChildAt(0)
            c.removeViewAt(0)
            val row = ctx.hbox()
            row.add(back, w = 40.dpi, h = 40.dpi)
            row.add(android.view.View(ctx), w = 0, weight = 1f)
            val dbg = com.unicosystem.app.ui.kit.GlassPanel(ctx).apply { cornerDp = 20f; pressable = true; tint = Theme.WARN }
            dbg.addView(IconView(ctx, Icon.CHIP, Theme.WARN, 18f), android.widget.FrameLayout.LayoutParams(40.dpi, 40.dpi, android.view.Gravity.CENTER))
            dbg.setOnClickListener { DevSettings.debugMenu(ctx, host) }
            row.add(dbg, w = 40.dpi, h = 40.dpi)
            c.addView(row, 0, LinearLayout.LayoutParams(-1, -2).also { it.bottomMargin = 10.dpi })
        }
        val strip = ChipRow(ctx, tabs.map { it.name }, startTab.coerceIn(0, tabs.size - 1)) { showTab(it) }
        c.add(strip, bottom = 16)
        c.add(tabBody)
        tabIndex = startTab.coerceIn(0, tabs.size - 1)
    }

    private var built = false

    private fun showTab(i: Int) {
        tabIndex = i
        tabBody.removeAllViews()
        tabs[i].build(tabBody)
        btNote.text = btStatus()
        if (Theme.animated) { tabBody.alpha = 0f; tabBody.translationY = 10f.dp; tabBody.animate().alpha(1f).translationY(0f).setDuration(220).start() }
    }

    /** Rebuilds the open tab (after a choice that changes what it shows). */
    fun refreshTab() = showTab(tabIndex)

    // ---- General ------------------------------------------------------------------------------

    private fun general(c: LinearLayout) {
        c.add(sectionLabel("Interface size"), bottom = 10)
        val scales = listOf(0.88f, 1.0f, 1.12f, 1.25f)
        val cur = scales.indexOfFirst { kotlin.math.abs(it - Prefs.uiScale) < 0.02f }.let { if (it < 0) 1 else it }
        c.add(ChipRow(ctx, listOf("Compact", "Default", "Large", "Extra large"), cur) {
            if (kotlin.math.abs(scales[it] - Prefs.uiScale) > 0.01f) { Prefs.uiScale = scales[it]; host.restart() }
        }, bottom = 8)
        c.add(caption("Makes buttons, text and the dock smaller or bigger. Compact fits more on small phones."), bottom = 16)

        c.add(sectionLabel("This device"), bottom = 10)
        val f = GlassField(ctx, "Device name", Prefs.deviceName)
        c.add(f, bottom = 10)
        c.add(GlassButton(ctx, "Save name") {
            if (f.text.isNotEmpty()) { Prefs.deviceName = f.text; com.unicosystem.app.core.net.Hub.pushState(); host.toast("Saved — other devices see it after reconnecting") }
        }, bottom = 18)

        c.add(sectionLabel("Connections"), bottom = 10)
        c.add(ctx.switchRow(Icon.BLUETOOTH, "Bluetooth connection", "Link and pair your devices over Bluetooth when there is no shared Wi-Fi. Slower: some features may not be smooth", BtLinks.enabled) { on ->
            BtLinks.enabled = on
            if (on && !BtLinks.permitted(ctx)) (ctx as? android.app.Activity)?.requestPermissions(BtLinks.permissions(), 62)
            btNote.text = btStatus()
        }, bottom = 8)
        c.add(btNote, bottom = 8)
        c.add(caption("Wi-Fi (or a hotspot) is always used when it can reach the other device; Bluetooth takes over when it can't and hands back to Wi-Fi as soon as it is there again."), bottom = 18)

        battery(c)

        c.add(sectionLabel("Clipboard"), bottom = 10)
        c.add(ctx.switchRow(Icon.CLIPBOARD, "Send what I copy", "Automatically, to every linked device", Prefs.bool("clip_auto_send", true)) { Prefs.set("clip_auto_send", it) }, bottom = 10)
        c.add(ctx.switchRow(Icon.CLIPBOARD, "Apply what arrives", "Put it on this clipboard", Prefs.bool("clip_auto_apply", true)) { Prefs.set("clip_auto_apply", it) }, bottom = 10)
        c.add(ctx.switchRow(Icon.CLIPBOARD, "Capture in the background", "Briefly takes focus to read the clip. Needs 'Display over other apps'", Prefs.bool("clip_bg_capture", true)) { Prefs.set("clip_bg_capture", it) }, bottom = 18)

        c.add(sectionLabel("About"), bottom = 10)
        val ver = GlassRow(ctx, Icon.INFO, "UniCosystem ${com.unicosystem.app.BuildInfo.VERSION}",
            if (com.unicosystem.app.feature.account.DevMode.on) "Developer mode is on" else "Made to link your own devices. Nothing goes through a server")
        ver.pressable = true
        ver.setOnClickListener { AccountSettings.versionTapped(ctx, host) { reopen() } }
        c.add(ver, bottom = 18)
    }

    // ---- Look & themes ------------------------------------------------------------------------

    private fun look(c: LinearLayout) {
        c.add(sectionLabel("Theme pack"), bottom = 6)
        c.add(caption("Each pack has its own colours, surfaces, background and the way the dock and screens move. Tap one to switch; the app redraws itself."), bottom = 12)
        val grid = com.unicosystem.app.ui.kit.FlowGrid(ctx, minCellDp = 150, maxCols = 4, gapDp = 12)
        val cur = ThemePacks.current
        for (p in ThemePacks.all) {
            val card = ctx.vbox()
            card.add(ThemePreview(ctx, p, p.id == cur.id), w = -1)
            card.add(label(p.name, 14.5f, if (p.id == cur.id) Theme.WHITE else Theme.TEXT, Theme.medium), top = 8)
            card.add(label(p.blurb, 11.5f, Theme.TEXT3), top = 2, bottom = 4)
            card.isClickable = true
            card.setOnClickListener {
                if (p.id == ThemePacks.current.id) return@setOnClickListener
                ThemePacks.apply(p)
                com.unicosystem.app.ui.MainActivity.reopenSettingsTab = tabIndex
                host.restart()
            }
            grid.addView(card)
        }
        c.add(grid, w = -1, bottom = 18)

        c.add(ctx.switchRow(null, "Animations", "Transitions, springs and the living background", Prefs.animationsOn) { Prefs.animationsOn = it }, bottom = 10)
        c.add(ctx.switchRow(null, "Animated background", "Turn off to save a little battery", Prefs.auroraOn) { Prefs.auroraOn = it }, bottom = 14)
        c.add(sectionLabel("Accent colour"), bottom = 4)
        c.add(ColorDots(ctx, false, Prefs.accent) { Prefs.accent = it }, bottom = 4)
        c.add(caption("Picking a colour replaces the pack's own. Choosing the pack again brings its colour back."), bottom = 14)
        val ic = GlassRow(ctx, Icon.SPARK, "Custom icons", "Use your own pictures or GIFs for the dock and Home", IconView(ctx, Icon.CHEVRON, Theme.TEXT3, 18f))
        ic.pressable = true
        ic.setOnClickListener { iconSheet() }
        c.add(ic, bottom = 18)

    }

    // ---- Sharing ------------------------------------------------------------------------------

    private fun sharing(c: LinearLayout) {
        c.add(sectionLabel("Screen sharing quality"), bottom = 10)
        val fpsOpts = listOf(30, 60, 90, 120)
        c.add(ChipRow(ctx, fpsOpts.map { "$it fps" }, fpsOpts.indexOf(Prefs.int("scr_fps", 60)).coerceAtLeast(1)) { Prefs.set("scr_fps", fpsOpts[it]) }, bottom = 10)
        val resOpts = listOf(720, 1080, 1440)
        c.add(ChipRow(ctx, resOpts.map { "${it}p" }, resOpts.indexOf(Prefs.int("scr_short", 1080)).coerceAtLeast(1)) { Prefs.set("scr_short", resOpts[it]) }, bottom = 10)
        c.add(ctx.sliderRow("Bitrate", 4f, 40f, Prefs.int("scr_mbps", 16).toFloat(), 1f, { "${it.toInt()} Mbit/s" }) { Prefs.set("scr_mbps", it.toInt()) }, bottom = 10)
        c.add(ctx.switchRow(Icon.SCREEN, "Let viewers touch my screen", "Applies to the next share", Prefs.bool("scr_allow_control", true)) { Prefs.set("scr_allow_control", it) }, bottom = 10)
        c.add(AlwaysAcceptSettings.row(ctx, host) { refreshTab() }, bottom = 10)
        c.add(ctx.switchRow(Icon.CHIP, "Compatibility mode", "Simpler video settings for older or picky devices. Turn on if a screen stays black", Prefs.bool("scr_compat", false)) { Prefs.set("scr_compat", it) }, bottom = 10)
        c.add(caption("These are upper limits. The shared device lowers resolution, frame rate and bitrate by itself when the Wi-Fi or the viewer can't keep up, and raises them again when it can. High frame rates only help if both screens and the Wi-Fi manage them."), bottom = 18)

        c.add(sectionLabel("Shared links, videos and files"), bottom = 10)
        val sh = com.unicosystem.app.feature.files.Shared
        c.add(ctx.switchRow(Icon.LINK, "Open shared things automatically", "Links and videos open by themselves, in the same app they were shared from (a YouTube video opens in YouTube). Received files open when they arrive. Off: you get an Open button. Text is always just copied", sh.autoOpen) { sh.autoOpen = it }, bottom = 10)
        c.add(ctx.switchRow(Icon.SCREEN, "Play links and videos on the device that shared them", "That device runs it (its battery, data and power) and this screen shows it in a window you can touch. Needs Shizuku on the device that shares. Its sound plays from that device", sh.playOnSender) { sh.playOnSender = it }, bottom = 10)
        val np = com.unicosystem.app.feature.media.NowPlaying
        c.add(ctx.switchRow(Icon.SEARCH, "Find the exact YouTube video", "YouTube doesn't tell other apps which video is playing. With this on, Handoff and the grab gesture look its title up on youtube.com once, so the other device opens that video at the same moment, not just YouTube", np.lookupAllowed) { np.lookupAllowed = it }, bottom = 18)

        c.add(sectionLabel("Files"), bottom = 10)
        c.add(ctx.switchRow(Icon.HAND, "Grab to share", "Share → UniCosystem, open your hand and close it to grab. Close it 3 more times and open it for Quick Share", Prefs.bool("files_air", true)) { Prefs.set("files_air", it) }, bottom = 10)
        c.add(ctx.switchRow(Icon.HAND, "Catch with your hand", "When another of your devices grabs something, this one opens its camera for a minute: closed hand, then open it, to catch", com.unicosystem.app.feature.files.AirDrop.catchEnabled) { com.unicosystem.app.feature.files.AirDrop.catchEnabled = it }, bottom = 10)
        c.add(ctx.switchRow(Icon.SPARK, "Transfer ring", "The ring and sparkles while files move, on both devices", Prefs.transferRing) { Prefs.transferRing = it; refreshTab() }, bottom = 10)
        if (Prefs.transferRing) {
            c.add(caption("Ring look"), bottom = 6)
            c.add(ChipRow(ctx, listOf("Pure white", "Colourful"), if (Prefs.transferWhite) 0 else 1) { Prefs.transferWhite = it == 0 }, bottom = 10)
            c.add(ctx.switchRow(Icon.FILES, "Preview received files", "When a file arrives it floats to the middle as a card over a blurred copy of itself, then shrinks away. Tap it to open", Prefs.receivedPreview) { Prefs.receivedPreview = it }, bottom = 10)
        }
    }

    /** Settings → General → Battery (see [com.unicosystem.app.core.Power]). */
    private fun battery(c: LinearLayout) {
        val P = com.unicosystem.app.core.Power
        c.add(sectionLabel("Battery"), bottom = 10)
        c.add(ChipRow(ctx, listOf("Automatic", "Full speed", "Saver"), P.mode) { P.mode = it; refreshTab() }, bottom = 8)
        c.add(caption(P.status()), bottom = 8)
        c.add(caption("Always, with the screen off: fewer \"I'm here\" signals to your devices, slower keep-alives, and the Wi-Fi chip is allowed to sleep. The camera and the microphone stop.\n" +
            "Saver also: a smaller, slower gesture camera picture, screen sharing at 30 frames a second, a still background and calmer sparkles."), bottom = 10)
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        if (am.isBackgroundRestricted) {
            // Android's own "Restricted" battery setting for this app (common on older phones)
            val r = GlassRow(ctx, Icon.BATTERY, "Android restricts UniCosystem", "Linked devices can drop off when the screen is off. Tap, then Battery → Optimised or Unrestricted", IconView(ctx, Icon.CHEVRON, Theme.TEXT3, 18f))
            r.pressable = true
            r.setOnClickListener { Perms.openAppDetails(ctx) }
            c.add(r, bottom = 10)
        } else if (!Perms.batteryUnrestricted(ctx)) {
            val r = GlassRow(ctx, Icon.BATTERY, "Stay connected with the screen off", "Optional. Lets Android keep the link open; UniCosystem already does the saving above", IconView(ctx, Icon.CHEVRON, Theme.TEXT3, 18f))
            r.pressable = true
            r.setOnClickListener { Perms.openBatteryExemption(ctx) }
            c.add(r, bottom = 10)
        }
        c.add(View(ctx), h = 8)
    }

    private fun iconSheet() {
        val s = SheetLayer.body(ctx)
        s.add(heading("Custom icons"), bottom = 4)
        s.add(caption("Pick a picture or an animated GIF for each icon. GIFs play in the dock."), bottom = 14)
        val list = ctx.vbox()
        fun fill() {
            list.removeAllViews()
            for (i in CustomIcons.replaceable) {
                val has = CustomIcons.has(ctx, i)
                val row = ctx.hbox()
                row.add(IconView(ctx, i, Theme.TEXT, 22f, animated = true), w = 40.dpi, h = 40.dpi, right = 10)
                row.add(label(i.name.lowercase().replaceFirstChar { it.uppercase() }, 14.5f, Theme.TEXT), w = 0, weight = 1f)
                row.add(GlassButton(ctx, if (has) "Change" else "Choose") {
                    host.pickDocument("image/*") { uris ->
                        val u = uris.firstOrNull() ?: return@pickDocument
                        if (CustomIcons.set(ctx, i, u)) { fill(); host.toast("Icon updated") } else host.toast("Couldn't use that file (max 8 MB)")
                    }
                }, right = if (has) 6 else 0)
                if (has) row.add(GlassButton(ctx, "Reset") { CustomIcons.clear(ctx, i); fill() })
                list.add(row, bottom = 8)
            }
        }
        fill()
        val sv = android.widget.ScrollView(ctx)
        sv.addView(list)
        s.add(sv, h = (ctx.resources.displayMetrics.heightPixels * 0.5f).toInt())
        s.add(GlassButton(ctx, "Reset all") { CustomIcons.clearAll(ctx); fill() }, top = 10)
        host.sheets.show(s)
    }

    /** Tabs added by later features (App lock, Account, Voice commands, Widget, Developer). */
    private fun extraTabs(): List<Tab> {
        val l = arrayListOf(
            Tab("Voice commands") { VoiceCommandSettings.build(ctx, host, it) { refreshTab() } },
            Tab("Widget") { WidgetSettings.build(ctx, host, it) { refreshTab() } },
            Tab("App lock") { LockSettings.build(ctx, host, it) { refreshTab() } },
            Tab("Account & backup") { AccountSettings.build(ctx, host, it) { refreshTab() } },
        )
        if (com.unicosystem.app.feature.account.DevMode.on) l.add(Tab("Developer") { DevSettings.build(ctx, host, it) { reopen() } })
        return l
    }

    /** Tabs appear or vanish (developer mode): rebuild the page on the same tab. */
    private fun reopen() {
        host.pop()
        host.push(SettingsPage(ctx, tabIndex.coerceAtMost(tabs.size - 1)))
    }
}
