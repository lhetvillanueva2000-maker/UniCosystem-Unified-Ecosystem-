package com.unicosystem.app.ui.pages

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.dpi
import com.unicosystem.app.feature.island.CardKind
import com.unicosystem.app.feature.island.CardPriority
import com.unicosystem.app.feature.island.IslandCard
import com.unicosystem.app.feature.island.IslandConfig
import com.unicosystem.app.feature.island.IslandController
import com.unicosystem.app.feature.island.IslandView
import com.unicosystem.app.ui.kit.ChipRow
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.GlassSwitch
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.Segmented
import com.unicosystem.app.ui.kit.SheetLayer
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.label
import com.unicosystem.app.ui.kit.caption

/** Island tab (Capsule engine): live preview, camera fit, look, cards and gestures. */
class IslandPage(ctx: Context) : Page(ctx) {
    private val scaffold = Scaffold(ctx, "Island", "An island around your camera that grows into live activities")
    override val view: View get() = scaffold
    private val preview = IslandView(ctx)
    private var previewIdx = 1
    private val permHolder = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val engineHolder = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

    private val samples: List<IslandCard?> = listOf(
        null,
        IslandCard("p1", CardKind.MEDIA, CardPriority.MEDIA, "Midnight City", "M83", playing = true, progress = 0.42f),
        IslandCard("p2", CardKind.CALL, CardPriority.CALL, "Alex", "Incoming call", ringing = true, startedAt = System.currentTimeMillis()),
        IslandCard("p3", CardKind.CHARGING, CardPriority.CHARGING, "82%", "Charging", progress = 0.82f),
        IslandCard("p4", CardKind.NOTIF, CardPriority.NOTIF, "Sam", "Are we still on for tonight? I booked the table for eight."),
        IslandCard("p5", CardKind.TIMER, CardPriority.TIMER, "Pasta", startedAt = System.currentTimeMillis(), endAt = System.currentTimeMillis() + 7 * 60_000),
        IslandCard("p6", CardKind.PROGRESS, CardPriority.PROGRESS, "Holiday.mp4", "To Tablet", progress = 0.64f),
        IslandCard("p7", CardKind.SLIDER, CardPriority.SLIDER, "volume", value = 0.6f).also { it.slider = "volume" },
        IslandCard("p8", CardKind.NAV, CardPriority.NAV, "250 m", "Turn right onto Rizal Avenue", extra = "12 min · 4.1 km · arrive 10:42"),
        IslandCard("p9", CardKind.TORCH, CardPriority.TORCH, "Flashlight"),
        IslandCard("p10", CardKind.MEDIA, CardPriority.MEDIA, "Midnight City", "M83", playing = true, progress = 0.42f)
    )
    private val bubbleSample = IslandCard("pb", CardKind.TIMER, CardPriority.TIMER, "Pasta", startedAt = System.currentTimeMillis(), endAt = System.currentTimeMillis() + 7 * 60_000)

    init {
        val c = scaffold.content
        c.add(ctx.switchRow(Icon.ISLAND, "Dynamic island", "Live activities around the front camera", IslandConfig.enabled) {
            Prefs.setModule(Prefs.Module.ISLAND, it)
            if (it) IslandController.start(ctx) else IslandController.stop()
            buildPerms()
        }, bottom = 12)
        c.add(permHolder)
        c.add(engineHolder)
        buildPerms()

        // live preview
        val card = GlassPanel(ctx).apply { cornerDp = 30f; density = 1.3f }
        val inner = FrameLayout(ctx)
        preview.host = object : IslandView.Host {
            override fun onExpandedChanged(expanded: Boolean) {}
            override fun onAction(card: IslandCard, action: String) { host.toast(action) }
            override fun onCycle(dir: Int) { setSample((previewIdx + dir + samples.size) % samples.size) }
            override fun onGesture(kind: String) { if (kind == "tap" || kind == "long" || kind == "double") preview.setExpanded(!preview.expanded) else preview.setExpanded(false) }
            override fun onSlider(card: IslandCard, value: Float, done: Boolean) {}
        }
        inner.addView(preview, FrameLayout.LayoutParams(-1, -1))
        card.addView(inner, FrameLayout.LayoutParams(-1, 200.dpi))
        c.add(card, bottom = 8)
        c.add(caption("Tap the island in the preview to expand it. Swipe sideways to switch card."), bottom = 12)
        c.add(ChipRow(ctx, listOf("Idle", "Music", "Call", "Charging", "Message", "Timer", "Transfer", "Slider", "Navigation", "Flashlight", "Two at once"), previewIdx) { setSample(it) }, bottom = 12)
        c.add(GlassButton(ctx, "Test on my screen", primary = true) {
            if (!Perms.canOverlay(ctx)) { host.toast("Allow 'Display over other apps' first"); Perms.openOverlay(ctx) }
            else { Prefs.setModule(Prefs.Module.ISLAND, true); IslandController.start(ctx); IslandController.test() }
        }, bottom = 18)
        setSample(previewIdx)

        c.add(sectionLabel("Look"), bottom = 10)
        fun live() { preview.refreshConfig(); IslandController.refresh() }
        c.add(Segmented(ctx, listOf("Black", "Frosted glass", "Liquid glass")).also {
            it.select(IslandConfig.look, false)
            it.onSelect = { i -> IslandConfig.look = i; preview.invalidate(); IslandController.rebuild() }
        }, bottom = 8)
        c.add(caption(if (android.os.Build.VERSION.SDK_INT >= 31) "Glass blurs whatever is behind the island. If your phone has blur turned off (battery saver, or the maker disabled it) you get tinted glass instead."
            else "Real blur behind other apps needs Android 12. On this phone the glass looks are tinted glass."), bottom = 10)
        c.add(ctx.sliderRow("Glass blur", 0f, 100f, IslandConfig.blur.toFloat(), 5f, { "${it.toInt()}%" }) { IslandConfig.blur = it.toInt(); IslandController.refresh() }, bottom = 10)
        c.add(ctx.switchRow(null, "Split bubble", "A second live activity pops out next to the island", IslandConfig.bubble) { IslandConfig.bubble = it; live() }, bottom = 10)
        c.add(ctx.switchRow(null, "Hide with the notification shade", "Needs UniCosystem's accessibility service", IslandConfig.hideWithShade) { IslandConfig.hideWithShade = it }, bottom = 10)
        c.add(caption("With UniCosystem's accessibility service on, the island is drawn above the status bar so it can sit right around the camera."), bottom = 12)
        c.add(GlassButton(ctx, "Fit around my camera", primary = true) {
            if (IslandController.alignToCamera(ctx)) { live(); host.toast("Fitted to the camera cut-out. Fine-tune with the sliders (they update next time you open this tab)") }
            else host.toast("This phone doesn't report a camera cut-out. Use the sliders below")
        }, bottom = 16)

        c.add(sectionLabel("Size and position"), bottom = 10)
        c.add(ctx.sliderRow("Pill width", 70f, 220f, IslandConfig.widthDp.toFloat(), 2f, { "${it.toInt()} dp" }) { IslandConfig.widthDp = it.toInt(); live() }, bottom = 10)
        c.add(ctx.sliderRow("Pill height", 24f, 56f, IslandConfig.heightDp.toFloat(), 1f, { "${it.toInt()} dp" }) { IslandConfig.heightDp = it.toInt(); live() }, bottom = 10)
        c.add(ctx.sliderRow("Distance from the top", 0f, 80f, IslandConfig.offsetYDp.toFloat(), 1f, { "${it.toInt()} dp" }) { IslandConfig.offsetYDp = it.toInt(); live() }, bottom = 10)
        c.add(ctx.sliderRow("Move sideways", -140f, 140f, IslandConfig.offsetXDp.toFloat(), 1f, { "${it.toInt()} dp" }) { IslandConfig.offsetXDp = it.toInt(); live() }, bottom = 10)
        c.add(ctx.sliderRow("Expanded width", 240f, 400f, IslandConfig.expandedWidthDp.toFloat(), 2f, { "${it.toInt()} dp" }) { IslandConfig.expandedWidthDp = it.toInt(); live() }, bottom = 10)
        c.add(ctx.switchRow(null, "Show the island when idle", "Covers the camera even when nothing is happening", IslandConfig.idleVisible) { IslandConfig.idleVisible = it; live() }, bottom = 18)

        c.add(sectionLabel("Camera cover"), bottom = 10)
        c.add(caption("Shape when idle"), bottom = 6)
        c.add(ChipRow(ctx, listOf("Capsule", "Circle", "Rounded square"), IslandConfig.coverShape) { IslandConfig.coverShape = it; live() }, bottom = 12)
        c.add(ctx.sliderRow("Outline", 0f, 4f, IslandConfig.coverBorder.toFloat(), 1f, { if (it < 0.5f) "None" else "${it.toInt()} dp" }) { IslandConfig.coverBorder = it.toInt(); preview.invalidate(); IslandController.refresh() }, bottom = 10)
        c.add(caption("Outline colour"), bottom = 6)
        c.add(ChipRow(ctx, listOf("Subtle", "Accent", "From the content"), IslandConfig.coverColors) { IslandConfig.coverColors = it; preview.invalidate(); IslandController.refresh() }, bottom = 18)

        c.add(sectionLabel("Motion and look"), bottom = 10)
        c.add(ctx.sliderRow("Bounce", 0f, 100f, 100f - IslandConfig.smooth, 5f, { "${it.toInt()}%" }) { IslandConfig.smooth = 100 - it.toInt() }, bottom = 10)
        c.add(ctx.switchRow(null, "Haptics", "A tick when you touch it", IslandConfig.haptics) { IslandConfig.haptics = it }, bottom = 10)
        c.add(ctx.sliderRow("Auto-hide notifications after", 2f, 15f, IslandConfig.autoHideSec.toFloat(), 1f, { "${it.toInt()} s" }) { IslandConfig.autoHideSec = it.toInt() }, bottom = 18)

        c.add(sectionLabel("What it shows"), bottom = 10)
        c.add(ctx.switchRow(Icon.PLAY, "Music and video", "Controls for whatever is playing", IslandConfig.showMedia) { IslandConfig.showMedia = it }, bottom = 10)
        c.add(ctx.switchRow(Icon.BOLT, "Charging", "When you plug in", IslandConfig.showCharging) { IslandConfig.showCharging = it }, bottom = 10)
        c.add(ctx.switchRow(Icon.PHONE, "Calls", "Answer and hang up from the island", IslandConfig.showCalls) { IslandConfig.showCalls = it }, bottom = 10)
        c.add(ctx.switchRow(Icon.BELL, "Notifications", "A quick peek at new messages", IslandConfig.showNotifs) { IslandConfig.showNotifs = it }, bottom = 10)
        c.add(ctx.switchRow(Icon.LINK, "Bluetooth", "When headphones connect", IslandConfig.showBluetooth) { IslandConfig.showBluetooth = it }, bottom = 10)
        c.add(ctx.switchRow(Icon.SPARK, "Your other devices", "Linked, clipboard, files received", IslandConfig.showEco) { IslandConfig.showEco = it }, bottom = 10)
        c.add(ctx.switchRow(Icon.BATTERY, "Other devices' battery", "When a linked device runs low; tap the island to see all of them", IslandConfig.showPeerBattery) { IslandConfig.showPeerBattery = it }, bottom = 10)
        c.add(ctx.sliderRow("\"Low\" means", 5f, 50f, IslandConfig.peerBatteryLow.toFloat(), 5f, { "${it.toInt()}% or less" }) { IslandConfig.peerBatteryLow = it.toInt() }, bottom = 10)
        c.add(ctx.switchRow(Icon.TIMER, "Timers", "Timers and stopwatches from any app or device", IslandConfig.showTimers) { IslandConfig.showTimers = it }, bottom = 10)
        c.add(ctx.switchRow(Icon.LOCATION, "Navigation", "Next turn from Maps, Waze and other navigation apps", IslandConfig.showNav) { IslandConfig.showNav = it }, bottom = 10)
        c.add(ctx.switchRow(Icon.FLASHLIGHT, "Flashlight", "Shows while it's on; tap to turn it off", IslandConfig.showTorch) { IslandConfig.showTorch = it }, bottom = 10)
        c.add(ctx.switchRow(Icon.BELL, "Ring, vibrate and silent", "When you change the sound mode", IslandConfig.showRinger) { IslandConfig.showRinger = it }, bottom = 10)
        c.add(ctx.switchRow(Icon.LOCK, "Unlock", "A little padlock animation when you unlock", IslandConfig.showUnlock) { IslandConfig.showUnlock = it }, bottom = 10)
        c.add(ctx.switchRow(Icon.DOWNLOAD, "Progress", "Downloads, transfers and a thin progress line", IslandConfig.showProgress) { IslandConfig.showProgress = it }, bottom = 10)
        c.add(GlassButton(ctx, "Shortcut apps (${IslandConfig.shortcutApps.size}/6)") { chooseShortcuts() }, bottom = 18)

        c.add(sectionLabel("Gestures"), bottom = 10)
        val g = IslandConfig.gestureNames
        c.add(caption("Tap"), bottom = 6)
        c.add(ChipRow(ctx, g, IslandConfig.onTap) { IslandConfig.onTap = it }, bottom = 12)
        c.add(caption("Double tap"), bottom = 6)
        c.add(ChipRow(ctx, g, IslandConfig.onDouble) { IslandConfig.onDouble = it }, bottom = 12)
        c.add(caption("Long press"), bottom = 6)
        c.add(ChipRow(ctx, g, IslandConfig.onLong) { IslandConfig.onLong = it }, bottom = 12)
        c.add(caption("Swipe down"), bottom = 6)
        c.add(ChipRow(ctx, g, IslandConfig.onSwipeDown) { IslandConfig.onSwipeDown = it }, bottom = 12)
        c.add(caption("Swipe up"), bottom = 6)
        c.add(ChipRow(ctx, g, IslandConfig.onSwipeUp) { IslandConfig.onSwipeUp = it }, bottom = 6)
        c.add(caption("Swipe sideways always switches between cards. Scroll to top needs the accessibility service; the brightness slider needs 'Modify system settings'."), bottom = 18)

        c.add(sectionLabel("Notifications from"), bottom = 10)
        val seg = Segmented(ctx, listOf("Every app", "Only chosen apps"))
        seg.select(IslandConfig.appMode, false)
        seg.onSelect = { IslandConfig.appMode = it }
        c.add(seg, bottom = 10)
        c.add(GlassButton(ctx, "Choose apps (${IslandConfig.apps.size})") { chooseApps() })
    }

    private fun setSample(i: Int) {
        previewIdx = i
        preview.setExpanded(false)
        val card = samples[i]
        preview.cardCount = if (card == null) 0 else 1
        preview.card = card
        preview.second = if (i == samples.size - 1) bubbleSample else null
        preview.refreshConfig()
    }

    private fun buildPerms() {
        buildEngine()
        permHolder.removeAllViews()
        if (!IslandConfig.enabled) return
        if (!Perms.canOverlay(ctx)) {
            val r = GlassRow(ctx, Icon.ISLAND, "Allow 'Display over other apps'", "Needed to draw the island", label("Open", 13.5f, Theme.accent, Theme.medium))
            r.pressable = true; r.tint = Theme.WARN
            r.setOnClickListener { Perms.openOverlay(ctx) }
            permHolder.add(r, bottom = 10)
        }
        if (!Perms.notificationListenerOn(ctx)) {
            val r = GlassRow(ctx, Icon.BELL, "Allow notification access", "Needed for music controls and message peeks", label("Open", 13.5f, Theme.accent, Theme.medium))
            r.pressable = true; r.tint = Theme.WARN
            r.setOnClickListener { Perms.openNotificationListener(ctx) }
            permHolder.add(r, bottom = 10)
        }
        if (!Perms.phoneState(ctx) && IslandConfig.showCalls) {
            val r = GlassRow(ctx, Icon.PHONE, "Allow phone access", "Needed for the call card", label("Allow", 13.5f, Theme.accent, Theme.medium))
            r.pressable = true
            r.setOnClickListener { (ctx as? android.app.Activity)?.requestPermissions(arrayOf(android.Manifest.permission.READ_PHONE_STATE, android.Manifest.permission.ANSWER_PHONE_CALLS), 98) }
            permHolder.add(r, bottom = 10)
        }
    }

    override fun onShow() { buildPerms() }

    // ---- which island: built-in or a separate island app -------------------------------------

    private fun buildEngine() {
        engineHolder.removeAllViews()
        val ext = com.unicosystem.app.feature.island.ExternalIsland
        val mode = ext.mode
        val current = when {
            mode == ext.MODE_BUILTIN -> "UniCosystem's island"
            mode.startsWith("pkg:") -> ext.label(ctx, mode.removePrefix("pkg:"))
            else -> "Automatic"
        }
        val r = GlassRow(ctx, Icon.ISLAND, "Island app: $current", ext.status(ctx), IconView(ctx, Icon.CHEVRON, Theme.TEXT3, 16f).also { it.layoutParams = LinearLayout.LayoutParams(18.dpi, 18.dpi) })
        r.subtitleView.maxLines = 5
        r.pressable = true
        r.setOnClickListener { engineSheet() }
        engineHolder.add(r, bottom = 8)
        val w = ext.wanted(ctx)
        if (w != null && !ext.ready(ctx, w)) {
            engineHolder.add(GlassButton(ctx, "Open ${ext.label(ctx, w)} to finish its setup", primary = true) {
                ctx.packageManager.getLaunchIntentForPackage(w)?.let { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } ?: host.toast("Couldn't open it")
            }, bottom = 8)
        }
        if (ext.on) engineHolder.add(caption("The look and size settings below are for UniCosystem's own island, used when no island app is on."), bottom = 8)
        engineHolder.add(View(ctx), h = 6.dpi)
    }

    private fun engineSheet() {
        val ext = com.unicosystem.app.feature.island.ExternalIsland
        val s = SheetLayer.body(ctx)
        s.add(heading("Which island?"), bottom = 4)
        s.add(caption("When an island app is used, UniCosystem's own island turns off and sends your devices, battery, transfers and Handoff to that app as notifications."), bottom = 14)
        fun pick(title: String, sub: String, value: String) {
            val sel = ext.mode == value
            val row = GlassRow(ctx, if (sel) Icon.CHECK else Icon.ISLAND, title, sub)
            if (sel) row.tint = Theme.accent
            row.pressable = true
            row.setOnClickListener {
                ext.mode = value
                host.sheets.dismiss()
                if (Prefs.moduleOn(Prefs.Module.ISLAND, false)) IslandController.start(ctx)
                buildEngine()
            }
            s.add(row, bottom = 8)
        }
        val found = ext.KNOWN.keys.filter { ext.installed(ctx, it) }
        pick("Automatic", if (found.isEmpty()) "Uses Dynamic Island or Material Capsule when one is installed" else "Found: ${found.joinToString { ext.label(ctx, it) }}", ext.MODE_AUTO)
        pick("UniCosystem's island", "Always use the built-in island", ext.MODE_BUILTIN)
        for ((pkg, name) in ext.KNOWN) {
            val inst = ext.installed(ctx, pkg)
            if (inst) pick(name, if (ext.ready(ctx, pkg)) "Installed and switched on" else "Installed · its notification access is off", "pkg:$pkg")
        }
        val others = ext.candidates(ctx).filter { it.first !in ext.KNOWN.keys }
        if (others.isNotEmpty()) {
            s.add(sectionLabel("Another app"), top = 6, bottom = 8)
            for ((pkg, name) in others.take(30)) pick(name, if (ext.ready(ctx, pkg)) "Reads notifications" else "Its notification access is off", "pkg:$pkg")
        }
        host.sheets.show(s)
    }

    private fun chooseShortcuts() {
        val pm = ctx.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .distinctBy { it.first }.filter { it.first != ctx.packageName }.sortedBy { it.second.lowercase() }
        val chosen = IslandConfig.shortcutApps.toMutableList()
        val s = SheetLayer.body(ctx)
        s.add(heading("Shortcut apps"), bottom = 4)
        s.add(caption("Up to 6 apps for the island's shortcuts card (long-press the island by default)."), bottom = 12)
        val scroll = android.widget.ScrollView(ctx)
        val col = vbox()
        scroll.addView(col)
        for ((pkg, name) in apps) {
            val row = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(4.dpi, 6.dpi, 4.dpi, 6.dpi) }
            val iv = ImageView(ctx)
            try { iv.setImageDrawable(pm.getApplicationIcon(pkg)) } catch (_: Throwable) {}
            row.add(iv, w = 34.dpi, h = 34.dpi, right = 12)
            row.add(label(name, 15f, Theme.TEXT), w = 0, weight = 1f)
            val sw = GlassSwitch(ctx)
            sw.set(chosen.contains(pkg))
            sw.onChange = { on ->
                if (on) { if (chosen.size >= 6) { host.toast("6 apps at most"); sw.set(false) } else chosen.add(pkg) } else chosen.remove(pkg)
                IslandConfig.shortcutApps = chosen
            }
            row.add(sw)
            col.add(row)
        }
        s.add(scroll, h = (ctx.resources.displayMetrics.heightPixels * 0.55f).toInt())
        host.sheets.show(s)
    }

    private fun chooseApps() {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .distinctBy { it.first }.filter { it.first != ctx.packageName }.sortedBy { it.second.lowercase() }
        val chosen = IslandConfig.apps.toMutableSet()
        val s = SheetLayer.body(ctx)
        s.add(heading("Choose apps"), bottom = 4)
        s.add(caption("Only these apps show on the island."), bottom = 12)
        val scroll = android.widget.ScrollView(ctx)
        val col = vbox()
        scroll.addView(col)
        for ((pkg, name) in apps) {
            val row = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(4.dpi, 8.dpi, 4.dpi, 8.dpi) }
            val iv = ImageView(ctx)
            try { iv.setImageDrawable(pm.getApplicationIcon(pkg)) } catch (_: Throwable) {}
            row.add(iv, w = 34.dpi, h = 34.dpi, right = 12)
            row.add(label(name, 15f, Theme.TEXT), w = 0, weight = 1f)
            val sw = GlassSwitch(ctx)
            sw.set(chosen.contains(pkg))
            sw.onChange = { on -> if (on) chosen.add(pkg) else chosen.remove(pkg); IslandConfig.apps = chosen.toSet() }
            row.add(sw)
            col.add(row)
        }
        s.add(scroll, h = (ctx.resources.displayMetrics.heightPixels * 0.55f).toInt())
        host.sheets.show(s)
    }
}
