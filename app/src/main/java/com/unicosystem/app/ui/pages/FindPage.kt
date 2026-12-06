package com.unicosystem.app.ui.pages

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.InputType
import android.text.format.DateUtils
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.net.BtLinks
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.Pairing
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.feature.remote.FindDevice
import com.unicosystem.app.feature.remote.FindNet
import com.unicosystem.app.feature.remote.Remote
import com.unicosystem.app.ui.DeviceIcons
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassField
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.GlassProgress
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.SheetLayer
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.caption
import com.unicosystem.app.ui.kit.hbox
import org.json.JSONObject

/**
 * Find my devices: every device you paired, online or not. Online ones can ring, show where they
 * are right now and go into lost mode; offline ones show where and when they were last seen, and
 * can ring or go into lost mode as soon as they come back. Within Bluetooth range a hot/cold meter
 * shows how close it is.
 */
class FindPage(ctx: Context) : Page(ctx) {
    private val scaffold = Scaffold(ctx, "Find my devices", "Ring, locate and lock your devices, even the ones that are offline", back = { host.pop() })
    override val view: View get() = scaffold
    private val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val mine = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private var shown = false
    private val listener: () -> Unit = { Ui.post { if (shown) render() } }
    private val hubL = object : Hub.Listener { override fun onPeersChanged() { Ui.post { if (shown) render() } } }
    private val meters = HashMap<String, Pair<GlassProgress, android.widget.TextView>>()
    private val tick = object : Runnable {
        override fun run() { if (!shown) return; updateMeters(); Ui.main.postDelayed(this, 1000) }
    }

    init {
        scaffold.content.add(list)
        scaffold.content.add(sectionLabel("This device"), top = 10, bottom = 10)
        scaffold.content.add(mine)
    }

    override fun onShow() {
        shown = true
        FindNet.listeners.add(listener)
        Hub.listeners.add(hubL)
        BtLinks.proximityWanted = true
        render()
        Ui.main.removeCallbacks(tick); Ui.main.post(tick)
    }

    override fun onHide() {
        shown = false
        FindNet.listeners.remove(listener)
        Hub.listeners.remove(hubL)
        BtLinks.proximityWanted = false
        Ui.main.removeCallbacks(tick)
    }

    private fun ago(t: Long) = if (t <= 0) "never" else DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

    private fun render() {
        list.removeAllViews()
        meters.clear()
        val devices = Pairing.list()
        if (devices.isEmpty()) list.add(caption("Pair a device in Devices first."), bottom = 10)
        for (d in devices.sortedByDescending { Hub.link(it.id) != null }) list.add(card(d.id, d.name, Hub.link(d.id)), bottom = 12)
        renderMine()
    }

    private fun card(id: String, name: String, link: PeerLink?): View {
        val p = GlassPanel(ctx).apply { cornerDp = 24f; if (FindNet.peerLost(id)) tint = Theme.WARN }
        val col = vbox()
        col.setPadding(16.dpi, 14.dpi, 16.dpi, 14.dpi)
        val head = hbox()
        val ic = if (link != null) DeviceIcons.iconFor(link.info) else Icon.PHONE
        head.add(IconView(ctx, ic, if (link != null) Theme.GOOD else Theme.TEXT3, 22f), w = 28.dpi, h = 28.dpi, right = 10)
        val tc = vbox()
        tc.add(label(name, 17f, Theme.TEXT, Theme.medium))
        val state = when {
            link != null && link.viaBluetooth -> "Connected over Bluetooth"
            link != null -> "Connected"
            else -> "Offline · last seen ${ago(FindNet.lastSeen(id))}"
        }
        val batt = (link?.info?.battery?.takeIf { it >= 0 } ?: FindNet.lastBattery(id)).let { if (it >= 0) " · battery $it%" else "" }
        tc.add(label(state + batt + if (FindNet.peerLost(id)) " · LOST MODE" else "", 12.5f, if (link != null) Theme.GOOD else Theme.TEXT3), top = 2)
        head.add(tc, w = 0, weight = 1f)
        col.add(head, bottom = 10)

        // last known place
        val last = FindNet.lastFor(id)
        if (last != null) {
            val dist = FindNet.distanceText(FindNet.lastKnownHere(), last)
            col.add(body("Last location ${ago(last.time)} · about ${last.acc.toInt()} m accurate" + (dist?.let { " · $it" } ?: "")), bottom = 8)
        } else col.add(caption(if (link != null) "No location shared yet. Tap Locate." else "No location from it yet. It shares its place once it has location access and is linked."), bottom = 8)

        // hot / cold meter (Bluetooth signal), filled in by updateMeters()
        val meterRow = vbox()
        val mText = label("", 12.5f, Theme.TEXT2)
        val bar = GlassProgress(ctx)
        meterRow.add(mText, bottom = 4)
        meterRow.add(bar)
        meterRow.visibility = View.GONE
        col.add(meterRow, bottom = 8)
        meters[id] = bar to mText
        bar.tag = meterRow

        // actions
        val row1 = hbox()
        if (link != null) {
            row1.add(GlassButton(ctx, "Ring", primary = true) { Remote.request(link, "find", "ring") { r -> say(r.message) } }, w = 0, weight = 1f, right = 6)
            row1.add(GlassButton(ctx, "Stop") { Remote.request(link, "find", "stop") { r -> say(r.message) } }, w = 0, weight = 1f, right = 6)
            row1.add(GlassButton(ctx, "Locate") { locate(link) }, w = 0, weight = 1f)
        } else {
            val q = FindNet.pending(id)
            row1.add(GlassButton(ctx, if ("ring" in q) "Will ring ✓" else "Ring when back", primary = "ring" !in q) {
                FindNet.queue(id, "ring", "ring" !in q); render()
            }, w = 0, weight = 1f, right = 6)
            row1.add(GlassButton(ctx, if ("notify" in q) "Will tell you ✓" else "Tell me when back") {
                FindNet.queue(id, "notify", "notify" !in q); render()
            }, w = 0, weight = 1f)
        }
        col.add(row1, bottom = 8)
        val row2 = hbox()
        if (last != null) row2.add(GlassButton(ctx, "Open in maps") {
            try { ctx.startActivity(FindNet.mapsIntent(name, last)) } catch (_: Throwable) { say("No maps app here") }
        }, w = 0, weight = 1f, right = 6)
        val lostNow = FindNet.peerLost(id)
        row2.add(GlassButton(ctx, when {
            lostNow -> "Turn off lost mode"
            link == null && "lost" in FindNet.pending(id) -> "Lost mode waiting ✓"
            else -> "Lost mode"
        }) {
            if (lostNow && link != null) Remote.request(link, "find", "lost_off") { r -> say(r.message); Prefs.set("lost_state_$id", false); render() }
            else if (lostNow) say("$name is offline. It turns off when you unlock it, or from here once it's back")
            else lostSheet(id, name, link)
        }, w = 0, weight = 1f)
        col.add(row2)
        p.addView(col, FrameLayout.LayoutParams(-1, -2))
        return p
    }

    private fun locate(link: PeerLink) {
        say("Asking ${link.peerName} where it is (up to 15 s)…")
        Remote.request(link, "find", "locate", timeoutMs = 25_000) { r ->
            if (!r.ok) { say(r.message); return@request }
            val d = r.data
            val l = FindNet.Last(d.optDouble("lat"), d.optDouble("lon"), d.optDouble("acc").toFloat(),
                System.currentTimeMillis() - d.optLong("age") * 1000, link.info.battery, link.info.charging)
            Prefs.set("lastloc_${link.peerId}", l.toJson().toString())
            say("Found ${link.peerName}")
            render()
            try { ctx.startActivity(FindNet.mapsIntent(link.peerName, l)) } catch (_: Throwable) {}
        }
    }

    private fun lostSheet(id: String, name: String, link: PeerLink?) {
        val s = SheetLayer.body(ctx)
        s.add(heading("Lost mode for $name"), bottom = 6)
        s.add(caption("$name locks itself and shows your message and number full screen, even on the lock screen. It reports where it is every 2 minutes. Only someone who can unlock it can turn it off there." +
            if (link == null) "\n\n$name is offline: lost mode starts as soon as it reconnects." else ""), bottom = 14)
        val msg = GlassField(ctx, "Message (e.g. This phone is lost, please call me)", Prefs.str("lost_last_msg", "This device is lost. Please return it."))
        s.add(msg, bottom = 10)
        val phone = GlassField(ctx, "Phone number to call (optional)", Prefs.str("lost_last_phone", ""), InputType.TYPE_CLASS_PHONE)
        s.add(phone, bottom = 14)
        s.add(GlassButton(ctx, "Turn on lost mode", primary = true) {
            Prefs.set("lost_last_msg", msg.text); Prefs.set("lost_last_phone", phone.text)
            host.sheets.dismiss()
            val args = JSONObject().put("msg", msg.text).put("phone", phone.text)
            if (link != null) Remote.request(link, "find", "lost_on", args) { r -> say(r.message); if (r.ok) { Prefs.set("lost_state_$id", true); render() } }
            else { FindNet.queueLost(id, msg.text, phone.text); say("Lost mode starts when $name reconnects"); render() }
        }, bottom = 8)
        s.add(GlassButton(ctx, "Cancel") { host.sheets.dismiss() })
        host.sheets.show(s)
    }

    /** Bluetooth signal strength as a simple hot/cold meter (only within ~10-30 m). */
    private fun updateMeters() {
        val now = System.currentTimeMillis()
        for ((id, m) in meters) {
            val seen = BtLinks.seen[BtLinks.idHash(id)]
            val row = m.first.tag as? View ?: continue
            if (seen == null || now - seen.at > 8000) { row.visibility = View.GONE; continue }
            row.visibility = View.VISIBLE
            val rssi = seen.rssi
            val f = ((rssi + 95f) / 55f).coerceIn(0.03f, 1f)
            m.first.progress = f
            m.second.text = "Bluetooth signal: " + when {
                rssi > -50 -> "very close, within a metre or two"
                rssi > -65 -> "close, in this room"
                rssi > -80 -> "nearby"
                else -> "far, at the edge of range"
            } + " ($rssi dBm)"
        }
    }

    // ---- this device -------------------------------------------------------------------------

    private fun renderMine() {
        mine.removeAllViews()
        mine.add(ctx.switchRow(Icon.LOCATION, "Share where this device is", "With your linked devices only, every 15 minutes and when the battery gets low", FindNet.shareLocation) { FindNet.shareLocation = it }, bottom = 8)
        val act = ctx as? Activity
        if (!FindNet.hasLocation(ctx)) {
            val r = GlassRow(ctx, Icon.LOCATION, "Allow location", "Needed to share this device's place")
            r.pressable = true
            r.setOnClickListener { act?.requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 74) }
            mine.add(r, bottom = 8)
        } else if (!FindNet.hasBackgroundLocation(ctx)) {
            val r = GlassRow(ctx, Icon.LOCATION, "Allow location all the time", "So it can share its place while it's in a pocket. Android opens the settings: pick \"Allow all the time\"")
            r.pressable = true
            r.setOnClickListener {
                try { act?.requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), 75) }
                catch (_: Throwable) { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }
            }
            mine.add(r, bottom = 8)
        }
        if (FindNet.lost) {
            val r = GlassRow(ctx, Icon.LOCK, "This device is in lost mode", "Tap to turn it off")
            r.pressable = true
            r.setOnClickListener { FindNet.setLost(ctx, false); render() }
            mine.add(r, bottom = 8)
        }
        if (FindDevice.ringing) {
            val r = GlassRow(ctx, Icon.BELL, "Ringing", "Tap to stop")
            r.pressable = true
            r.setOnClickListener { FindDevice.stop(ctx); render() }
            mine.add(r, bottom = 8)
        }
        mine.add(caption("Ringing uses the alarm volume, so it works on silent. Lost mode needs UniCosystem's accessibility service on that device to lock it."), top = 4, bottom = 8)
    }

    private fun say(s: String) = host.toast(s)
}
