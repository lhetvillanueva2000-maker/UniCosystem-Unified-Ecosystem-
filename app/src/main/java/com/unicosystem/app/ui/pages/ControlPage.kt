package com.unicosystem.app.ui.pages

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.feature.remote.Features
import com.unicosystem.app.feature.remote.Intercom
import com.unicosystem.app.feature.remote.Remote
import com.unicosystem.app.feature.remote.RemoteCameraActivity
import com.unicosystem.app.feature.remote.Support
import com.unicosystem.app.feature.remote.Timers
import com.unicosystem.app.feature.screen.ScreenViewer
import com.unicosystem.app.ui.DeviceIcons
import com.unicosystem.app.ui.MainActivity
import com.unicosystem.app.ui.kit.ChipRow
import com.unicosystem.app.ui.kit.FlowGrid
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassField
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.GlassProgress
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.GlassSlider
import com.unicosystem.app.ui.kit.GlassSwitch
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.SheetLayer
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import org.json.JSONObject

/** Control tab: pick one of your linked devices and use it from here. */
class ControlPage(ctx: Context) : Page(ctx) {
    private val scaffold = Scaffold(ctx, "Control", "Reach into your other devices")
    override val view: View get() = scaffold
    private val body = vbox()
    private var peerId: String? = null
    private var live = false
    private val hubListener = object : Hub.Listener { override fun onPeersChanged() { Ui.post { if (live) rebuildIfPeersChanged() } } }
    private var shownPeers = emptyList<String>()

    // live widgets (rebuilt per device)
    private var nowPlaying: TextView? = null
    private var toggleBox: LinearLayout? = null

    init { scaffold.content.add(body) }

    override fun onShow() {
        live = true
        Hub.listeners.add(hubListener)
        rebuild()
    }

    override fun onHide() {
        live = false
        Hub.listeners.remove(hubListener)
    }

    private fun rebuildIfPeersChanged() {
        val ids = Hub.peers().map { it.peerId }
        if (ids != shownPeers) rebuild() else refreshHeader()
    }

    private fun link(): PeerLink? = peerId?.let { Hub.link(it) }

    private fun say(s: String) = host.toast(s)

    private fun rebuild() {
        body.removeAllViews()
        val peers = Hub.peers()
        shownPeers = peers.map { it.peerId }
        if (peers.isEmpty()) {
            val p = GlassPanel(ctx).apply { cornerDp = 24f }
            val col = vbox(); col.setPadding(20.dpi, 20.dpi, 20.dpi, 20.dpi); col.gravity = Gravity.CENTER_HORIZONTAL
            col.add(IconView(ctx, Icon.CONTROL, Theme.TEXT2, 34f, animated = true), w = 46.dpi, h = 46.dpi, bottom = 10)
            col.add(heading("No device linked"), bottom = 4)
            col.add(body("Link your other phone or tablet first. Both need UniCosystem and the same Wi-Fi."), bottom = 14)
            col.add(GlassButton(ctx, "Open Connections", primary = true) { host.selectTab(MainActivity.TAB_DEVICES) })
            p.addView(col, FrameLayout.LayoutParams(-1, -2))
            body.add(p)
            return
        }
        if (peerId == null || peers.none { it.peerId == peerId }) peerId = peers[0].peerId
        if (peers.size > 1) {
            body.add(ChipRow(ctx, peers.map { it.peerName }, peers.indexOfFirst { it.peerId == peerId }.coerceAtLeast(0)) { i ->
                peerId = peers[i].peerId; rebuild()
            }, bottom = 12)
        }
        val l = link() ?: return
        body.add(header(l), bottom = 14)
        val actions = vbox()
        body.add(actions)
        if (Remote.caps[l.peerId] == null) {
            actions.add(caption("Checking what ${l.peerName} supports…"), bottom = 10)
            Remote.loadCaps(l) { if (live && peerId == l.peerId) { actions.removeAllViews(); buildActions(actions, l) } }
        } else buildActions(actions, l)
    }

    private var headerBattery: TextView? = null
    private var headerBar: GlassProgress? = null

    private fun header(l: PeerLink): View {
        val p = GlassPanel(ctx).apply { cornerDp = 24f; tint = Theme.accent }
        val row = hbox(); row.setPadding(16.dpi, 14.dpi, 16.dpi, 14.dpi)
        row.add(IconView(ctx, DeviceIcons.iconFor(l.info), Theme.TEXT, 28f, animated = true), w = 42.dpi, h = 42.dpi, right = 12)
        val col = vbox()
        col.add(label(l.peerName, 17f, Theme.TEXT, Theme.medium))
        col.add(caption(listOf(l.info.model, if (l.rttMs >= 0) "${l.rttMs} ms" else "", if (l.info.shizuku) "Shizuku" else "").filter { it.isNotEmpty() }.joinToString(" · ")), top = 2)
        val bat = caption(""); headerBattery = bat
        col.add(bat, top = 6)
        val bar = GlassProgress(ctx); headerBar = bar
        col.add(bar, top = 4)
        row.add(col, w = 0, weight = 1f)
        p.addView(row, FrameLayout.LayoutParams(-1, -2))
        refreshHeader()
        return p
    }

    private fun refreshHeader() {
        val l = link() ?: return
        val b = l.info.battery
        headerBattery?.text = if (b >= 0) "Battery $b%${if (l.info.charging) " · charging" else ""}${if (!l.info.screenOn) " · screen off" else ""}" else "Battery unknown"
        headerBar?.progress = if (b >= 0) b / 100f else 0f
    }

    private fun support(l: PeerLink, id: String): Support = Remote.caps[l.peerId]?.get(id) ?: Support.UNAVAILABLE

    private fun tile(l: PeerLink, icon: Icon, title: String, feature: String?, click: () -> Unit): View {
        val sup = if (feature == null) Support.SUPPORTED else support(l, feature)
        val p = GlassPanel(ctx).apply { cornerDp = 20f; pressable = true }
        val col = vbox(); col.setPadding(12.dpi, 12.dpi, 12.dpi, 12.dpi)
        val top = hbox()
        top.add(IconView(ctx, icon, Theme.TEXT, 21f, animated = true), w = 30.dpi, h = 30.dpi)
        top.add(View(ctx), w = 0, weight = 1f)
        if (sup != Support.SUPPORTED) top.add(label(sup.label, 10.5f, sup.color, Theme.medium))
        col.add(top)
        col.add(label(title, 13.5f, Theme.TEXT, Theme.medium), top = 8)
        p.addView(col, FrameLayout.LayoutParams(-1, -2))
        p.alpha = if (sup == Support.UNAVAILABLE) 0.55f else 1f
        p.setOnClickListener {
            if (sup == Support.UNAVAILABLE && feature != null) say("${Features.byId(feature)?.title ?: "That"} is off or not possible on ${l.peerName} (see Tools there)")
            else click()
        }
        return p
    }

    private fun buildActions(box: LinearLayout, l: PeerLink) {
        box.add(sectionLabel("Actions"), bottom = 10)
        val g = FlowGrid(ctx, minCellDp = 104, maxCols = 6, gapDp = 8)
        g.addView(tile(l, Icon.LOCATION, "Find", "find") { findSheet(l) })
        g.addView(tile(l, Icon.SCREEN, "View screen", "screen") { ScreenViewer.request(l) })
        g.addView(tile(l, Icon.FILES, "Send files", null) { host.pickFiles(l) })
        g.addView(tile(l, Icon.CAMERA, "Camera", "remote_camera") { ctx.startActivity(Intent(ctx, RemoteCameraActivity::class.java).putExtra("peer", l.peerId)) })
        g.addView(tile(l, Icon.SCREENSHOT, "Screenshot", "remote_screenshot") { say("Asking ${l.peerName}…"); Remote.requestSimple(l, "remote_screenshot", "take", say = ::say) })
        g.addView(tile(l, Icon.LOCK, "Lock", "lock") { Remote.requestSimple(l, "lock", "now", say = ::say) })
        g.addView(tile(l, Icon.BRIGHTNESS, "Wake", "wake") { Remote.requestSimple(l, "wake", "now", say = ::say) })
        g.addView(tile(l, Icon.KEYBOARD, "Keyboard and mouse", "touchpad") { inputSheet(l) })
        g.addView(tile(l, Icon.LINK, "Open link", "open_link") { linkSheet(l) })
        g.addView(tile(l, Icon.APPS, "Apps", "apps") { appsSheet(l) })
        g.addView(tile(l, Icon.MIC, "Intercom", "intercom") { intercomSheet(l) })
        g.addView(tile(l, Icon.TIMER, "Timer", "timer") { timerSheet() })
        g.addView(tile(l, Icon.INFO, "Report", "info") { reportSheet(l) })
        box.add(g, bottom = 18)

        // media
        box.add(sectionLabel("Media on ${l.peerName}"), bottom = 10)
        val mp = GlassPanel(ctx).apply { cornerDp = 22f }
        val mc = vbox(); mc.setPadding(14.dpi, 12.dpi, 14.dpi, 12.dpi)
        val np = label("…", 14f, Theme.TEXT, Theme.medium); nowPlaying = np
        mc.add(np, bottom = 8)
        val mr = hbox(); mr.gravity = Gravity.CENTER
        fun mbtn(i: Icon, a: String) = IconView(ctx, i, Theme.TEXT, 22f).apply {
            setOnClickListener { Remote.request(l, "media_remote", a) { r -> if (r.ok) showNow(r.data) else say(r.message) } }
        }
        mr.add(mbtn(Icon.VOLUME, "vol_down").also { it.alpha = 0.7f }, w = 0, h = 40.dpi, weight = 1f)
        mr.add(mbtn(Icon.PREV, "prev"), w = 0, h = 40.dpi, weight = 1f)
        mr.add(mbtn(Icon.PLAY, "play_pause"), w = 0, h = 40.dpi, weight = 1f)
        mr.add(mbtn(Icon.NEXT, "next"), w = 0, h = 40.dpi, weight = 1f)
        mr.add(mbtn(Icon.VOLUME, "vol_up"), w = 0, h = 40.dpi, weight = 1f)
        mc.add(mr)
        mc.add(caption("Left speaker = quieter, right = louder."), top = 4)
        mp.addView(mc, FrameLayout.LayoutParams(-1, -2))
        box.add(mp, bottom = 18)
        Remote.request(l, "media_remote", "get") { r -> if (r.ok) showNow(r.data) else nowPlaying?.text = "Media: ${r.message}" }

        // toggles
        box.add(sectionLabel("Quick toggles on ${l.peerName}"), bottom = 10)
        val tb = vbox(); toggleBox = tb
        tb.add(caption("Loading…"))
        box.add(tb, bottom = 18)
        Remote.request(l, "toggles", "state") { r -> if (r.ok) buildToggles(l, r.data) else { tb.removeAllViews(); tb.add(caption(r.message)) } }
    }

    private fun showNow(d: JSONObject) {
        val t = d.optString("title")
        nowPlaying?.text = when {
            t.isNotEmpty() -> "${if (d.optBoolean("playing")) "▶" else "❚❚"}  $t${d.optString("artist").let { if (it.isNotEmpty()) " · $it" else "" }}"
            d.optBoolean("active") -> "Something is playing"
            else -> "Nothing playing · volume ${d.optInt("vol")}/${d.optInt("volMax")}"
        }
    }

    private fun buildToggles(l: PeerLink, s: JSONObject) {
        val tb = toggleBox ?: return
        tb.removeAllViews()
        fun sw(icon: Icon, title: String, sub: String?, on: Boolean, enabled: Boolean, act: String) {
            val r = ctx.switchRow(icon, title, sub, on) { v ->
                Remote.request(l, "toggles", act, JSONObject().put("on", v)) { res -> if (!res.ok) { say(res.message); Remote.request(l, "toggles", "state") { st -> if (st.ok) buildToggles(l, st.data) } } }
            }
            if (!enabled) r.alpha = 0.6f
            tb.add(r, bottom = 8)
        }
        if (s.optBoolean("hasTorch")) sw(Icon.FLASHLIGHT, "Flashlight", null, s.optBoolean("torch"), true, "torch")
        sw(Icon.MOON, "Do Not Disturb", if (s.optBoolean("canDnd")) null else "Needs DND access on ${l.peerName}", s.optBoolean("dnd"), s.optBoolean("canDnd"), "dnd")
        sw(Icon.WIFI, "Wi-Fi", if (s.optBoolean("canRadio")) "Turning it off disconnects UniCosystem" else "Needs Shizuku on ${l.peerName}", s.optBoolean("wifi"), s.optBoolean("canRadio"), "wifi")
        sw(Icon.BLUETOOTH, "Bluetooth", if (s.optBoolean("canRadio")) null else "Needs Shizuku on ${l.peerName}", s.optBoolean("bt"), s.optBoolean("canRadio"), "bt")
        tb.add(caption("Sound mode"), top = 4, bottom = 6)
        val mode = s.optInt("ringer", 2)
        tb.add(ChipRow(ctx, listOf("Silent", "Vibrate", "Sound"), mode.coerceIn(0, 2)) { i ->
            Remote.request(l, "toggles", "ringer", JSONObject().put("mode", i)) { r -> if (!r.ok) say(r.message) }
        }, bottom = 10)
        fun slider(title: String, max: Float, value: Float, act: String, build: (Float) -> JSONObject) {
            var last = 0L
            tb.add(ctx.sliderRow(title, 0f, max, value, 1f, { "${it.toInt()}" }) { v ->
                val now = SystemClock.uptimeMillis()
                if (now - last > 120) { last = now; Remote.request(l, "toggles", act, build(v)) { r -> if (!r.ok) say(r.message) } }
            }, bottom = 8)
        }
        slider("Media volume", s.optInt("musicMax", 15).toFloat(), s.optInt("music").toFloat(), "volume") { JSONObject().put("stream", "music").put("value", it.toInt()) }
        val br = s.optDouble("brightness", -1.0)
        if (br >= 0 && s.optBoolean("canBrightness")) slider("Brightness", 100f, (br * 100).toFloat(), "brightness") { JSONObject().put("value", it / 100.0) }
        else tb.add(caption("Brightness: allow 'Modify system settings' on ${l.peerName} (Tools → Remote quick toggles)"), bottom = 8)
    }

    // ---- sheets ------------------------------------------------------------------------------

    private fun sheet(title: String, sub: String? = null): LinearLayout {
        val s = SheetLayer.body(ctx)
        s.add(heading(title), bottom = if (sub == null) 14 else 4)
        if (sub != null) s.add(caption(sub), bottom = 14)
        return s
    }

    private fun findSheet(l: PeerLink) {
        val s = sheet("Find ${l.peerName}", "It rings loudly even on silent, flashes its light and shows a full-screen \"Found it\" button.")
        val status = body("")
        val row = hbox()
        row.add(GlassButton(ctx, "Ring", primary = true) { Remote.request(l, "find", "ring") { r -> status.text = r.message } }, w = 0, weight = 1f, right = 8)
        row.add(GlassButton(ctx, "Stop") { Remote.request(l, "find", "stop") { r -> status.text = r.message } }, w = 0, weight = 1f)
        s.add(row, bottom = 10)
        val loc = GlassButton(ctx, "Where is it?") {
            status.text = "Asking for its location (up to 15 s)…"
            Remote.request(l, "find", "locate", timeoutMs = 25_000) { r ->
                if (!r.ok) { status.text = r.message; return@request }
                val lat = r.data.optDouble("lat"); val lon = r.data.optDouble("lon")
                status.text = "About ${r.data.optDouble("acc").toInt()} m accurate, ${r.data.optLong("age")} s old\n%.5f, %.5f".format(lat, lon)
                s.add(GlassButton(ctx, "Open in maps") {
                    try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lon?q=$lat,$lon(${Uri.encode(l.peerName)})"))) } catch (_: Throwable) { say("No maps app") }
                }, top = 10)
            }
        }
        s.add(loc, bottom = 10)
        s.add(GlassButton(ctx, "Map, lost mode and offline devices") { host.sheets.dismiss(); Ui.post { host.push(FindPage(ctx)) } }, bottom = 10)
        s.add(status)
        host.sheets.show(s)
    }

    /**
     * Keyboard and mouse in one: a touchpad that moves a pointer on the other device, and a text
     * box that types there live, letter by letter (or a whole line at once with Send).
     */
    private fun inputSheet(l: PeerLink) {
        val s = sheet("Keyboard and mouse", "For ${l.peerName}. One finger moves the pointer, tap to click, hold to long-press, two fingers scroll. Type below and it appears there.")
        val status = caption("Connecting…")
        s.add(status, bottom = 8)
        val pad = TouchpadView(ctx, l)
        val padBox = GlassPanel(ctx).apply { cornerDp = 22f; density = 0.6f }
        padBox.addView(pad, FrameLayout.LayoutParams(-1, -1))
        s.add(padBox, h = (minOf(ctx.resources.displayMetrics.heightPixels * 0.34f, 360f.dp)).toInt(), bottom = 10)
        val nav = hbox()
        nav.add(GlassButton(ctx, "Back") { Remote.event(l, "tp", JSONObject().put("a", "back")) }, w = 0, weight = 1f, right = 6)
        nav.add(GlassButton(ctx, "Home") { Remote.event(l, "tp", JSONObject().put("a", "home")) }, w = 0, weight = 1f, right = 6)
        nav.add(GlassButton(ctx, "Recents") { Remote.event(l, "tp", JSONObject().put("a", "recents")) }, w = 0, weight = 1f)
        s.add(nav, bottom = 12)

        // keyboard
        val live = Prefs.bool("kb_live", true)
        val f = GlassField(ctx, if (live) "Type here, it appears there as you type" else "Type a line, then Send", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        s.add(f, bottom = 10)
        fun key(k: String) = Remote.request(l, "remote_keyboard", "key", JSONObject().put("key", k)) { r -> if (!r.ok) say(r.message) }
        fun type(t: String) = Remote.request(l, "remote_keyboard", "type", JSONObject().put("text", t)) { r -> if (!r.ok) say(r.message) }
        var prev = ""
        var muted = false
        f.edit.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) {
                if (muted || !Prefs.bool("kb_live", true)) return
                val now = e?.toString() ?: ""
                var same = 0
                while (same < prev.length && same < now.length && prev[same] == now[same]) same++
                repeat(prev.length - same) { key("backspace") }
                val added = now.substring(same)
                if (added.isNotEmpty()) {
                    if (added.endsWith("\n")) { if (added.length > 1) type(added.dropLast(1)); key("enter"); muted = true; f.edit.setText(""); muted = false; prev = ""; return }
                    type(added)
                }
                prev = now
            }
        })
        fun sendLine() {
            val t = f.edit.text.toString()
            if (Prefs.bool("kb_live", true)) { key("enter"); muted = true; f.edit.setText(""); muted = false; prev = ""; return }
            if (t.isEmpty()) return
            type(t)
            f.edit.setText("")
        }
        f.edit.setOnEditorActionListener { _, _, _ -> sendLine(); true }
        val row = hbox()
        row.add(GlassButton(ctx, if (live) "Enter" else "Send", primary = true) { sendLine() }, w = 0, weight = 1.4f, right = 6)
        row.add(GlassButton(ctx, "⌫") { key("backspace") }, w = 0, weight = 1f, right = 6)
        row.add(GlassButton(ctx, "Space") { type(" ") }, w = 0, weight = 1f)
        s.add(row, bottom = 10)
        s.add(ctx.switchRow(null, "Type as I go", "Each letter is sent right away. Off: type a whole line, then Send", live) {
            Prefs.set("kb_live", it); host.sheets.dismiss(); Ui.post { inputSheet(l) }
        })
        host.sheets.show(s) { Remote.request(l, "touchpad", "stop") }
        Remote.request(l, "touchpad", "start") { r -> status.text = r.message }
    }

    private fun linkSheet(l: PeerLink) {
        val s = sheet("Open on ${l.peerName}", "A web link opens in its browser. Anything else lands on its clipboard.")
        val clip = try { (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString() ?: "" } catch (_: Throwable) { "" }
        val f = GlassField(ctx, "https://… or any text", if (clip.startsWith("http")) clip else "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        s.add(f, bottom = 10)
        s.add(GlassButton(ctx, "Send", primary = true) {
            val t = f.text
            if (t.isEmpty()) return@GlassButton
            val isUrl = Regex("^(https?|geo|tel|mailto|market):.+", RegexOption.IGNORE_CASE).matches(t) || Regex("^[\\w-]+(\\.[\\w-]+)+(/\\S*)?$").matches(t)
            val args = if (isUrl) JSONObject().put("url", if (t.contains(":")) t else "https://$t") else JSONObject().put("text", t)
            Remote.request(l, "open_link", "open", args) { r -> say(r.message.ifEmpty { "Sent" }); if (r.ok) host.sheets.dismiss() }
        })
        host.sheets.show(s)
    }

    private fun appsSheet(l: PeerLink) {
        val s = sheet("Apps on ${l.peerName}")
        val list = vbox()
        list.add(caption("Loading…"))
        val sv = ScrollView(ctx); sv.addView(list)
        s.add(sv, h = (ctx.resources.displayMetrics.heightPixels * 0.55f).toInt())
        host.sheets.show(s)
        Remote.request(l, "apps", "list", timeoutMs = 45_000) { r ->
            list.removeAllViews()
            if (!r.ok) { list.add(body(r.message)); return@request }
            val a = r.data.optJSONArray("apps") ?: return@request
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val name = o.optString("l"); val pkg = o.optString("p")
                val win = GlassButton(ctx, "Window here") { host.sheets.dismiss(); com.unicosystem.app.feature.windows.WinViewer.pull(ctx, l, pkg, name) { m -> say(m) } }
                val row = GlassRow(ctx, null, name, null, win)
                row.pressable = true
                row.setOnClickListener { Remote.request(l, "apps", "launch", JSONObject().put("pkg", pkg)) { res -> say(res.message.ifEmpty { "Opening" }) } }
                list.add(row, bottom = 6)
            }
        }
    }

    private fun intercomSheet(l: PeerLink) {
        val s = sheet("Intercom to ${l.peerName}", "Hold the button and talk. Your voice plays on ${l.peerName} right away.")
        val talker = Intercom.Talker(ctx, l)
        val status = caption(if (talker.canTalk()) "Connecting…" else "Allow the microphone first")
        s.add(status, bottom = 12)
        val btn = GlassPanel(ctx).apply { cornerDp = 60f; tint = Theme.accent; density = 1.4f }
        val iv = IconView(ctx, Icon.MIC, Theme.WHITE, 40f, animated = true)
        btn.addView(iv, FrameLayout.LayoutParams(-1, -1))
        var allowed = false
        btn.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!talker.canTalk()) { (ctx as? android.app.Activity)?.requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 97); return@setOnTouchListener true }
                    if (!allowed) { say("Wait for ${l.peerName} to accept"); return@setOnTouchListener true }
                    talker.start(); btn.animate().scaleX(1.08f).scaleY(1.08f).setDuration(120).start(); status.text = "Talking…"
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { talker.stop(); btn.animate().scaleX(1f).scaleY(1f).setDuration(160).start(); if (allowed) status.text = "Hold to talk" }
            }
            true
        }
        val wrap = LinearLayout(ctx).apply { gravity = Gravity.CENTER }
        wrap.add(btn, w = 120.dpi, h = 120.dpi)
        s.add(wrap, bottom = 8)
        host.sheets.show(s) { talker.stop(); Remote.request(l, "intercom", "end") }
        Remote.request(l, "intercom", "open", timeoutMs = 45_000) { r -> allowed = r.ok; status.text = if (r.ok) "Hold to talk" else r.message }
    }

    private fun timerSheet() {
        val s = sheet("Timer on all devices", "Counts down on the island of every linked device and rings when done.")
        val name = GlassField(ctx, "Name (optional)", "")
        s.add(name, bottom = 10)
        val mins = listOf(1, 3, 5, 10, 15, 25, 45, 60)
        var pick = 3
        s.add(ChipRow(ctx, mins.map { "$it min" }, pick) { pick = it }, bottom = 12)
        val row = hbox()
        row.add(GlassButton(ctx, "Start", primary = true) {
            Timers.start(ctx, mins[pick] * 60L, name.text.ifEmpty { "Timer" }, com.unicosystem.app.core.Prefs.deviceName, broadcast = true)
            host.sheets.dismiss(); say("Timer started everywhere")
        }, w = 0, weight = 1f, right = 8)
        row.add(GlassButton(ctx, "Cancel running") { Timers.cancel(ctx, broadcast = true); host.sheets.dismiss() }, w = 0, weight = 1f)
        s.add(row)
        host.sheets.show(s)
    }

    private fun reportSheet(l: PeerLink) {
        val s = sheet("${l.peerName} report")
        val list = vbox()
        list.add(caption("Loading…"))
        s.add(list)
        host.sheets.show(s)
        Remote.request(l, "info", "get") { r ->
            list.removeAllViews()
            if (!r.ok) { list.add(body(r.message)); return@request }
            val names = linkedMapOf("model" to "Model", "android" to "System", "patch" to "Security patch", "battery" to "Battery", "storage" to "Storage",
                "memory" to "Memory", "screen" to "Screen", "wifi" to "Wi-Fi signal", "uptime" to "Up for", "helpers" to "Helpers")
            for ((k, t) in names) {
                val v = r.data.optString(k)
                if (v.isEmpty()) continue
                val row = hbox(); row.gravity = Gravity.TOP
                row.add(label(t, 13f, Theme.TEXT3), w = 110.dpi)
                row.add(label(v, 13.5f, Theme.TEXT), w = 0, weight = 1f)
                list.add(row, bottom = 8)
            }
        }
    }
}

/** A trackpad surface that sends relative moves, taps and two-finger scrolls as "tp" events. */
class TouchpadView(ctx: Context, private val link: PeerLink) : View(ctx) {
    private var lx = 0f
    private var ly = 0f
    private var downAt = 0L
    private var moved = 0f
    private var fingers = 1
    private var accX = 0f
    private var accY = 0f
    private var lastSend = 0L
    private val density = resources.displayMetrics.density
    private val longPress = Runnable { if (moved < 10f * density) { send("long"); performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) } }

    private fun send(a: String, extra: JSONObject.() -> Unit = {}) {
        val o = JSONObject().put("a", a); o.extra(); Remote.event(link, "tp", o)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lx = e.x; ly = e.y; downAt = SystemClock.uptimeMillis(); moved = 0f; fingers = 1; postDelayed(longPress, 550) }
            MotionEvent.ACTION_POINTER_DOWN -> { fingers = e.pointerCount; removeCallbacks(longPress); lx = avgX(e); ly = avgY(e) }
            MotionEvent.ACTION_MOVE -> {
                val x = avgX(e); val y = avgY(e)
                val dx = (x - lx) / density; val dy = (y - ly) / density
                lx = x; ly = y
                moved += kotlin.math.abs(dx) + kotlin.math.abs(dy)
                if (moved > 10f) removeCallbacks(longPress)
                accX += dx; accY += dy
                val now = SystemClock.uptimeMillis()
                if (now - lastSend >= 16) {
                    lastSend = now
                    if (fingers >= 2) { if (kotlin.math.abs(accY) > 2f) { val v = -accY * 3f; send("scroll") { put("dy", v) }; accX = 0f; accY = 0f } }
                    else if (accX != 0f || accY != 0f) { val ax = accX; val ay = accY; send("move") { put("dx", ax); put("dy", ay) }; accX = 0f; accY = 0f }
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (SystemClock.uptimeMillis() - downAt < 250 && moved < 8f && fingers == 1) { send("tap"); performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY) }
            }
            MotionEvent.ACTION_CANCEL -> removeCallbacks(longPress)
        }
        return true
    }

    private fun avgX(e: MotionEvent): Float { var s = 0f; for (i in 0 until e.pointerCount) s += e.getX(i); return s / e.pointerCount }
    private fun avgY(e: MotionEvent): Float { var s = 0f; for (i in 0 until e.pointerCount) s += e.getY(i); return s / e.pointerCount }
}
