package com.unicosystem.app.ui.pages

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.provider.Settings
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.feature.remote.Category
import com.unicosystem.app.feature.remote.Feature
import com.unicosystem.app.feature.remote.Features
import com.unicosystem.app.feature.remote.Policy
import com.unicosystem.app.feature.remote.Support
import com.unicosystem.app.ui.DeviceIcons
import com.unicosystem.app.ui.MainActivity
import com.unicosystem.app.ui.kit.ChipRow
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.GlassProgress
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.Segmented
import com.unicosystem.app.ui.kit.SheetLayer
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add

/**
 * Tools tab: the full feature catalogue with an honest per-device label for each
 * (Supported / Limited / Experimental / Unavailable), the reason, a fix button and the
 * ALLOW / ASK / NEVER policy for things other devices can do here.
 */
class ToolsPage(ctx: Context) : Page(ctx) {
    private val scaffold = Scaffold(ctx, "Tools", "Everything UniCosystem can do, and how well it works on this device")
    override val view: View get() = scaffold
    private val list = vbox()
    private var live = false

    init { scaffold.content.add(list) }

    override fun onShow() { live = true; rebuild() }
    override fun onHide() { live = false }

    private fun rebuild() {
        list.removeAllViews()
        val statuses = Features.all.associate { it.id to Features.status(ctx, it.id) }
        // summary
        val counts = Support.values().associateWith { s -> statuses.values.count { it.support == s } }
        val sum = GlassPanel(ctx).apply { cornerDp = 22f; tint = Theme.accent }
        val sr = hbox(); sr.setPadding(14.dpi, 12.dpi, 14.dpi, 12.dpi)
        for (s in Support.values()) {
            val c = vbox(); c.gravity = Gravity.CENTER_HORIZONTAL
            c.add(label("${counts[s]}", 22f, s.color, Theme.light, Gravity.CENTER))
            c.add(label(s.label, 10.5f, Theme.TEXT2, Theme.regular, Gravity.CENTER), top = 2)
            sr.add(c, w = 0, weight = 1f)
        }
        sum.addView(sr, FrameLayout.LayoutParams(-1, -2))
        list.add(sum, bottom = 8)
        list.add(caption("Labels are for this ${if (DeviceIcons.isTablet(ctx)) "tablet" else "phone"} right now. Tap a feature to see why and to fix it."), bottom = 18)

        for (cat in Category.values()) {
            val feats = Features.all.filter { it.category == cat }
            list.add(sectionLabel(cat.title), bottom = 2)
            list.add(caption(cat.blurb), bottom = 10)
            for (f in feats) list.add(row(f, statuses[f.id]!!.support), bottom = 8)
            list.add(View(ctx), h = 12.dpi)
        }
    }

    private fun row(f: Feature, sup: Support): View {
        val tag = label(if (!Features.enabled(f.id)) "Off" else sup.label, 11.5f, if (!Features.enabled(f.id)) Theme.TEXT3 else sup.color, Theme.medium)
        val r = GlassRow(ctx, f.icon, f.title, f.desc, tag)
        r.subtitleView.maxLines = 2
        r.subtitleView.ellipsize = android.text.TextUtils.TruncateAt.END
        r.pressable = true
        r.setOnClickListener { detail(f) }
        return r
    }

    // ---- detail sheet ------------------------------------------------------------------------

    private fun detail(f: Feature) {
        val st = Features.status(ctx, f.id)
        val s = SheetLayer.body(ctx)
        val head = hbox()
        head.add(IconView(ctx, f.icon, Theme.TEXT, 26f, animated = true), w = 38.dpi, h = 38.dpi, right = 10)
        val hc = vbox()
        hc.add(heading(f.title))
        hc.add(label(st.support.label, 12.5f, st.support.color, Theme.medium), top = 2)
        head.add(hc, w = 0, weight = 1f)
        s.add(head, bottom = 12)
        s.add(body(f.desc), bottom = 8)
        s.add(caption(st.reason), bottom = 14)

        val canToggle = f.id !in setOf("battery", "info", "link_monitor", "clip_history_none")
        if (canToggle) {
            s.add(ctx.switchRow(Icon.CHECK, "Use this feature", if (f.remote) "Off: other devices can't use it here either" else null, Features.enabled(f.id)) { on ->
                Features.setEnabled(f.id, on)
                if (f.id == "notif_mirror" || f.id == "sound_sync" || f.id == "dnd_sync") com.unicosystem.app.feature.remote.Syncs.start(ctx)
            }, bottom = 10)
        }
        if (f.remote) {
            s.add(caption("When another of your devices asks to do this here"), bottom = 6)
            val seg = Segmented(ctx, Policy.values().map { it.label })
            seg.select(Features.policy(f.id).ordinal, false)
            seg.onSelect = { i -> Features.setPolicy(f.id, Policy.values()[i]) }
            s.add(seg, h = com.unicosystem.app.core.Metrics.SEGMENT_H.dpi, bottom = 6)
            s.add(caption("'Ask me' shows Allow / Deny on this device. An allowed request stays allowed for 10 minutes."), bottom = 12)
        }
        for (b in fixes(f)) s.add(b, bottom = 8)
        for (b in opens(f)) s.add(b, bottom = 8)
        host.sheets.show(s) { if (live) Ui.post { rebuild() } }
    }

    private fun act(): Activity? = ctx as? Activity

    private fun perm(vararg p: String) { act()?.requestPermissions(arrayOf(*p), 71) }

    private fun settings(action: String, withPkg: Boolean = false) {
        try {
            val i = if (withPkg) Intent(action, Uri.parse("package:${ctx.packageName}")) else Intent(action)
            ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Throwable) { Perms.openAppDetails(ctx) }
    }

    private fun granted(p: String) = ctx.checkSelfPermission(p) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Buttons that fix whatever keeps a feature from being fully Supported. */
    private fun fixes(f: Feature): List<View> {
        val out = ArrayList<View>()
        fun fix(t: String, a: () -> Unit) { out.add(GlassButton(ctx, t) { host.sheets.dismiss(); a() }) }
        val a11y = Perms.accessibilityOn(ctx)
        val overlay = Perms.canOverlay(ctx)
        when (f.id) {
            "clipboard", "open_link", "apps", "wake", "aod", "touchpad", "island" -> if (!overlay) fix("Allow 'Display over other apps'") { Perms.openOverlay(ctx) }
        }
        when (f.id) {
            "screen", "remote_keyboard", "lock", "remote_screenshot", "voice_gestures", "island", "touchpad" -> if (!a11y) fix("Turn on the accessibility service") { Perms.openAccessibility(ctx) }
        }
        when (f.id) {
            "notif_mirror", "media_remote" -> if (!Perms.notificationListenerOn(ctx)) fix("Allow notification access") { Perms.openNotificationListener(ctx) }
            "browse" -> if (!Perms.mediaImages(ctx)) fix("Allow photos and videos") { perm(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO) }
            "call_relay" -> if (!Perms.phoneState(ctx) || !Perms.answerCalls(ctx)) fix("Allow phone") { perm(Manifest.permission.READ_PHONE_STATE, Manifest.permission.ANSWER_PHONE_CALLS) }
            "remote_camera", "air_remote", "offscreen" -> if (!Perms.camera(ctx)) fix("Allow the camera") { perm(Manifest.permission.CAMERA) }
            "voice_gestures", "intercom" -> if (!granted(Manifest.permission.RECORD_AUDIO)) fix("Allow the microphone") { perm(Manifest.permission.RECORD_AUDIO) }
            "find" -> if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) fix("Allow location") { perm(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION) }
            "toggles" -> {
                if (!Features.canWriteSettings(ctx)) fix("Allow 'Modify system settings' (brightness)") { settings(Settings.ACTION_MANAGE_WRITE_SETTINGS, true) }
                if (!Features.policyAccess(ctx)) fix("Allow Do Not Disturb access") { settings(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS) }
            }
            "sound_sync", "dnd_sync" -> if (!Features.policyAccess(ctx)) fix("Allow Do Not Disturb access") { settings(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS) }
            "timer" -> {
                val am = ctx.getSystemService(android.app.AlarmManager::class.java)
                if (android.os.Build.VERSION.SDK_INT >= 31 && am != null && !am.canScheduleExactAlarms())
                    fix("Allow exact alarms (rings on time)") { settings(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, true) }
            }
        }
        if (f.id in setOf("toggles", "lock", "wake", "screen", "remote_keyboard") && !com.unicosystem.app.core.shizuku.Priv.isReady)
            out.add(caption("Optional: Shizuku makes this faster and more complete. Shizuku is not root, and Android still asks for some permissions yourself."))
        return out
    }

    /** "Open" buttons for features that have their own screen or panel here. */
    private fun opens(f: Feature): List<View> {
        val out = ArrayList<View>()
        fun open(t: String, a: () -> Unit) { out.add(GlassButton(ctx, t, primary = true) { host.sheets.dismiss(); Ui.post(a) }) }
        when (f.id) {
            "clip_history" -> open("Open clipboard history") { host.push(ClipboardPage(ctx)) }
            "notif_center" -> open("Open the Alerts tab") { host.selectTab(MainActivity.TAB_ALERTS) }
            "handoff" -> {
                val ho = com.unicosystem.app.feature.handoff.Handoff
                out.add(ctx.switchRow(Icon.LINK, "Web pages", "The page open in your browser", ho.shareWeb) { ho.shareWeb = it })
                out.add(ctx.switchRow(Icon.MUSIC, "Music and video", "What's playing, and where you were in it", ho.shareMedia) { ho.shareMedia = it })
                out.add(ctx.switchRow(Icon.PEN, "Notes", "The note you're typing in a notes app", ho.shareNotes) { ho.shareNotes = it })
                out.add(ctx.switchRow(Icon.ISLAND, "Ask on the island", "\"Continue on this device?\" when you pick up another device. Off: only listed on Home", ho.offer) { ho.offer = it })
            }
            "battery" -> open("Open battery dashboard") { batterySheet() }
            "link_monitor" -> open("Open link monitor") { monitorSheet() }
            "info" -> open("Open device report") { host.selectTab(MainActivity.TAB_CONTROL) }
            "timer" -> open("Start a timer") { host.selectTab(MainActivity.TAB_CONTROL) }
            "island" -> open("Island settings") { host.selectTab(MainActivity.TAB_ISLAND) }
            "voice_gestures" -> open("Open voice gestures") { host.push(VoicePage(ctx)) }
            "offscreen", "air_remote" -> {
                open("Open air gestures") { host.push(GesturesPage(ctx)) }
                if (f.id == "air_remote") out.add(GlassButton(ctx, "Which device gestures control") { host.sheets.dismiss(); Ui.post { targetSheet() } })
            }
            "aod", "udf" -> open("Open display settings") { host.push(DisplayPage(ctx)) }
            "find" -> open("Open Find my devices") { host.push(FindPage(ctx)) }
            "app_window" -> open("Open app windows") { host.push(WindowsPage(ctx)) }
            "shortcuts" -> open("Open shortcuts") { host.push(ShortcutsPage(ctx)) }
            "share_in" -> {
                val sh = com.unicosystem.app.feature.files.Shared
                out.add(ctx.switchRow(Icon.LINK, "Open shared things automatically", "Off: links and videos get an Open button. Text is always just copied", sh.autoOpen) { sh.autoOpen = it })
                out.add(ctx.switchRow(Icon.SCREEN, "Play on the device that shared it", "It runs there and only shows here (needs Shizuku there)", sh.playOnSender) { sh.playOnSender = it })
            }
            "screen", "browse", "remote_camera", "media_remote", "remote_keyboard", "touchpad", "remote_screenshot", "lock",
            "toggles", "apps", "wake", "intercom", "open_link", "call_relay" -> open("Use it on another device") { host.selectTab(MainActivity.TAB_CONTROL) }
            "files" -> open("Send files now") { pickDevice(ctx, host, "Send files to") { host.pickFiles(it) } }
            "notif_mirror" -> out.add(ctx.switchRow(Icon.BELL, "Show notifications from my other devices", null, Prefs.bool("mirror_receive", true)) { Prefs.set("mirror_receive", it) })
        }
        return out
    }

    private fun batterySheet() {
        val s = SheetLayer.body(ctx)
        s.add(heading("Battery"), bottom = 14)
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val lvl = i?.let { (it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100) / it.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1) } ?: -1
        val chg = (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val temp = (i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        fun card(icon: Icon, name: String, level: Int, charging: Boolean, extra: String) {
            val p = GlassPanel(ctx).apply { cornerDp = 20f }
            val r = hbox(); r.setPadding(14.dpi, 12.dpi, 14.dpi, 12.dpi)
            r.add(IconView(ctx, icon, Theme.TEXT, 22f), w = 32.dpi, h = 32.dpi, right = 10)
            val c = vbox()
            val top = hbox()
            top.add(label(name, 14.5f, Theme.TEXT, Theme.medium), w = 0, weight = 1f)
            top.add(label(if (level >= 0) "$level%" else "?", 15f, if (level in 0..15 && !charging) 0xFFFF6B7A.toInt() else Theme.TEXT, Theme.medium))
            c.add(top)
            val bar = GlassProgress(ctx); bar.progress = if (level >= 0) level / 100f else 0f
            c.add(bar, top = 6)
            c.add(caption(listOf(if (charging) "Charging" else "On battery", extra).filter { it.isNotEmpty() }.joinToString(" · ")), top = 4)
            r.add(c, w = 0, weight = 1f)
            p.addView(r, FrameLayout.LayoutParams(-1, -2))
            s.add(p, bottom = 8)
        }
        card(if (DeviceIcons.isTablet(ctx)) Icon.TABLET else Icon.PHONE, "${Prefs.deviceName} (this)", lvl, chg, if (temp > 0) "%.1f °C".format(temp) else "")
        for (l in Hub.peers()) card(DeviceIcons.iconFor(l.info), l.peerName, l.info.battery, l.info.charging, if (!l.info.screenOn) "screen off" else "")
        if (Hub.peers().isEmpty()) s.add(caption("Link another device to see its battery here."))
        host.sheets.show(s)
    }

    private fun monitorSheet() {
        val s = SheetLayer.body(ctx)
        s.add(heading("Link monitor"), bottom = 4)
        s.add(caption("Updates every second while open."), bottom = 12)
        val col = vbox()
        s.add(col)
        val prev = HashMap<String, Pair<Long, Long>>()
        var open = true
        fun fmt(b: Long): String = when { b > 1_000_000 -> "%.1f MB".format(b / 1e6); b > 1000 -> "%.0f kB".format(b / 1e3); else -> "$b B" }
        val tick = object : Runnable {
            override fun run() {
                if (!open) return
                col.removeAllViews()
                val peers = Hub.peers()
                if (peers.isEmpty()) col.add(body("No device linked."))
                for (l in peers) {
                    val tx = l.txBytes.get(); val rx = l.rxBytes.get()
                    val p = prev[l.peerId]
                    val up = if (p != null) tx - p.first else 0L
                    val down = if (p != null) rx - p.second else 0L
                    prev[l.peerId] = tx to rx
                    val row = GlassRow(ctx, DeviceIcons.iconFor(l.info), l.peerName,
                        "${if (l.rttMs >= 0) "${l.rttMs} ms" else "…"} · ↑ ${fmt(up)}/s ↓ ${fmt(down)}/s · queue ${l.queued}\nTotal ↑ ${fmt(tx)} ↓ ${fmt(rx)} · ${l.remoteIp}")
                    row.subtitleView.maxLines = 3
                    col.add(row, bottom = 8)
                }
                col.postDelayed(this, 1000)
            }
        }
        host.sheets.show(s) { open = false }
        tick.run()
    }

    private fun targetSheet() {
        val s = SheetLayer.body(ctx)
        s.add(heading("Gestures control…"), bottom = 4)
        s.add(caption("Pick the action 'Do it on my other device' for a gesture in Air gestures. It goes to this device."), bottom = 12)
        val peers = Hub.peers()
        val names = listOf("First linked device") + peers.map { it.peerName }
        val cur = Prefs.str("air_remote_target", "")
        val idx = (peers.indexOfFirst { it.peerId == cur } + 1).coerceAtLeast(0)
        s.add(ChipRow(ctx, names, idx) { i -> Prefs.set("air_remote_target", if (i == 0) "" else peers[i - 1].peerId) }, bottom = 10)
        host.sheets.show(s)
    }
}
