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

/** Dynamic Island tab: live preview, size / position / motion, what it shows and how it reacts. */
class IslandPage(ctx: Context) : Page(ctx) {
    private val scaffold = Scaffold(ctx, "Island", "Live activities at the top of your screen")
    override val view: View get() = scaffold
    private val preview = IslandView(ctx)
    private var previewIdx = 1
    private val permHolder = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

    private val samples: List<IslandCard?> = listOf(
        null,
        IslandCard("p1", CardKind.MEDIA, CardPriority.MEDIA, "Midnight City", "M83", playing = true, progress = 0.42f),
        IslandCard("p2", CardKind.CALL, CardPriority.CALL, "Alex", "Incoming call", ringing = true, startedAt = System.currentTimeMillis()),
        IslandCard("p3", CardKind.CHARGING, CardPriority.CHARGING, "82%", "Charging", progress = 0.82f),
        IslandCard("p4", CardKind.NOTIF, CardPriority.NOTIF, "Sam", "Are we still on for tonight? I booked the table for eight.")
    )

    init {
        val c = scaffold.content
        c.add(ctx.switchRow(Icon.ISLAND, "Dynamic Island", "A pill that grows into live cards", IslandConfig.enabled) {
            Prefs.setModule(Prefs.Module.ISLAND, it)
            if (it) IslandController.start(ctx) else IslandController.stop()
            buildPerms()
        }, bottom = 12)
        c.add(permHolder)
        buildPerms()

        // live preview
        val card = GlassPanel(ctx).apply { cornerDp = 30f; density = 1.3f }
        val inner = FrameLayout(ctx)
        preview.host = object : IslandView.Host {
            override fun onExpandedChanged(expanded: Boolean) {}
            override fun onAction(card: IslandCard, action: String) { host.toast(action) }
            override fun onCycle(dir: Int) { setSample((previewIdx + dir + samples.size) % samples.size) }
            override fun onGesture(kind: String) { if (kind == "tap" || kind == "long") preview.setExpanded(!preview.expanded) else preview.setExpanded(false) }
        }
        inner.addView(preview, FrameLayout.LayoutParams(-1, -1))
        card.addView(inner, FrameLayout.LayoutParams(-1, 214.dpi))
        c.add(card, bottom = 8)
        c.add(caption("Tap the island in the preview to expand it. Swipe sideways to switch card."), bottom = 12)
        c.add(ChipRow(ctx, listOf("Idle", "Music", "Call", "Charging", "Message"), previewIdx) { setSample(it) }, bottom = 12)
        c.add(GlassButton(ctx, "Test on my screen", primary = true) {
            if (!Perms.canOverlay(ctx)) { host.toast("Allow 'Display over other apps' first"); Perms.openOverlay(ctx) }
            else { Prefs.setModule(Prefs.Module.ISLAND, true); IslandController.start(ctx); IslandController.test() }
        }, bottom = 18)
        setSample(previewIdx)

        c.add(sectionLabel("Size and position"), bottom = 10)
        fun live() { preview.refreshConfig(); IslandController.refresh() }
        c.add(ctx.sliderRow("Pill width", 70f, 220f, IslandConfig.widthDp.toFloat(), 2f, { "${it.toInt()} dp" }) { IslandConfig.widthDp = it.toInt(); live() }, bottom = 10)
        c.add(ctx.sliderRow("Pill height", 24f, 56f, IslandConfig.heightDp.toFloat(), 1f, { "${it.toInt()} dp" }) { IslandConfig.heightDp = it.toInt(); live() }, bottom = 10)
        c.add(ctx.sliderRow("Distance from the top", 0f, 80f, IslandConfig.offsetYDp.toFloat(), 1f, { "${it.toInt()} dp" }) { IslandConfig.offsetYDp = it.toInt(); live() }, bottom = 10)
        c.add(ctx.sliderRow("Move sideways", -140f, 140f, IslandConfig.offsetXDp.toFloat(), 1f, { "${it.toInt()} dp" }) { IslandConfig.offsetXDp = it.toInt(); live() }, bottom = 10)
        c.add(ctx.sliderRow("Expanded width", 240f, 400f, IslandConfig.expandedWidthDp.toFloat(), 2f, { "${it.toInt()} dp" }) { IslandConfig.expandedWidthDp = it.toInt(); live() }, bottom = 10)
        c.add(ctx.switchRow(null, "Show the pill when idle", "A small black capsule that is always there", IslandConfig.idleVisible) { IslandConfig.idleVisible = it; live() }, bottom = 18)

        c.add(sectionLabel("Motion and look"), bottom = 10)
        c.add(ctx.sliderRow("Bounce", 0f, 100f, 100f - IslandConfig.smooth, 5f, { "${it.toInt()}%" }) { IslandConfig.smooth = 100 - it.toInt() }, bottom = 10)
        c.add(Segmented(ctx, listOf("Solid black", "Glass")).also { it.select(IslandConfig.look, false); it.onSelect = { i -> IslandConfig.look = i; preview.invalidate() } }, bottom = 10)
        c.add(ctx.switchRow(null, "Haptics", "A tick when you touch it", IslandConfig.haptics) { IslandConfig.haptics = it }, bottom = 10)
        c.add(ctx.sliderRow("Auto-hide notifications after", 2f, 15f, IslandConfig.autoHideSec.toFloat(), 1f, { "${it.toInt()} s" }) { IslandConfig.autoHideSec = it.toInt() }, bottom = 18)

        c.add(sectionLabel("What it shows"), bottom = 10)
        c.add(ctx.switchRow(Icon.PLAY, "Music and video", "Controls for whatever is playing", IslandConfig.showMedia) { IslandConfig.showMedia = it }, bottom = 10)
        c.add(ctx.switchRow(Icon.BOLT, "Charging", "When you plug in", IslandConfig.showCharging) { IslandConfig.showCharging = it }, bottom = 10)
        c.add(ctx.switchRow(Icon.PHONE, "Calls", "Answer and hang up from the island", IslandConfig.showCalls) { IslandConfig.showCalls = it }, bottom = 10)
        c.add(ctx.switchRow(Icon.BELL, "Notifications", "A quick peek at new messages", IslandConfig.showNotifs) { IslandConfig.showNotifs = it }, bottom = 10)
        c.add(ctx.switchRow(Icon.LINK, "Bluetooth", "When headphones connect", IslandConfig.showBluetooth) { IslandConfig.showBluetooth = it }, bottom = 10)
        c.add(ctx.switchRow(Icon.SPARK, "Your other devices", "Linked, clipboard, files received", IslandConfig.showEco) { IslandConfig.showEco = it }, bottom = 18)

        c.add(sectionLabel("Gestures"), bottom = 10)
        val g = IslandConfig.gestureNames
        c.add(caption("Tap"), bottom = 6)
        c.add(ChipRow(ctx, g, IslandConfig.onTap) { IslandConfig.onTap = it }, bottom = 12)
        c.add(caption("Long press"), bottom = 6)
        c.add(ChipRow(ctx, g, IslandConfig.onLong) { IslandConfig.onLong = it }, bottom = 12)
        c.add(caption("Swipe up"), bottom = 6)
        c.add(ChipRow(ctx, g, IslandConfig.onSwipeUp) { IslandConfig.onSwipeUp = it }, bottom = 18)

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
        preview.refreshConfig()
    }

    private fun buildPerms() {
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
            row.add(iv, w = 36.dpi, h = 36.dpi, right = 14)
            row.add(label(name, 16f, Theme.TEXT), w = 0, weight = 1f)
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
