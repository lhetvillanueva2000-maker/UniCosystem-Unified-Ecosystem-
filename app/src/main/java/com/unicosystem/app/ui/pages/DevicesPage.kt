package com.unicosystem.app.ui.pages

import android.content.Context
import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.net.BtLinks
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.PairedDevice
import com.unicosystem.app.core.net.Pairing
import com.unicosystem.app.core.net.PeerInfo
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.feature.clipboard.ClipboardSync
import com.unicosystem.app.feature.screen.ScreenViewer
import com.unicosystem.app.ui.DeviceIcons
import com.unicosystem.app.ui.kit.Blip
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassField
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.RadarView
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.SheetLayer
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.body
import com.unicosystem.app.ui.kit.caption
import com.unicosystem.app.ui.kit.heading
import com.unicosystem.app.ui.kit.hbox
import com.unicosystem.app.ui.kit.label
import com.unicosystem.app.ui.kit.sectionLabel
import com.unicosystem.app.ui.pair.PairPage

/** "Connections": a radar of everything around you plus the lists behind it. */
class DevicesPage(ctx: Context, private val asSub: Boolean = false) : Page(ctx) {
    private val scaffold = Scaffold(ctx, "Connections", "Your devices on Wi-Fi, hotspot or Bluetooth", back = if (asSub) ({ host.pop() }) else null)
    override val view: View get() = scaffold
    private val radar = RadarView(ctx)
    private val lists = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val listener = object : Hub.Listener {
        override fun onPeersChanged() { rebuild() }
        override fun onPairFinished(name: String, ok: Boolean) { rebuild() }
    }

    init {
        val radarCard = GlassPanel(ctx).apply { cornerDp = 32f; density = 0.9f }
        radarCard.addView(radar, android.widget.FrameLayout.LayoutParams(-1, 330.dpi))
        scaffold.content.add(radarCard, bottom = 18)
        scaffold.content.add(lists)
        radar.onTap = { b -> openSheetFor(b.id) }
        rebuild()
    }

    override fun onShow() { Hub.listeners.add(listener); rebuild() }
    override fun onHide() { Hub.listeners.remove(listener) }

    private fun subtitle(info: PeerInfo, rtt: Long, ip: String): String = buildString {
        append(if (ip == "Bluetooth") "Bluetooth only · slower, may not be smooth" else ip)
        if (rtt >= 0) append(" · ${rtt} ms")
        if (info.battery >= 0) append(" · ${info.battery}%" + if (info.charging) " ⚡" else "")
        if (info.shizuku) append(" · Shizuku")
    }

    private fun rebuild() {
        Ui.post {
            lists.removeAllViews()
            val linked = Hub.peers()
            val linkedIds = linked.map { it.peerId }.toSet()
            val nearby = Hub.discovered.values.filter { it.id !in linkedIds }.sortedBy { it.name }
            val nearbyIds = nearby.map { it.id }.toSet()
            val known = Pairing.list().filter { it.id !in linkedIds && it.id !in nearbyIds }

            val blips = ArrayList<Blip>()
            for (l in linked) blips.add(Blip(l.peerId, l.peerName, Blip.LINKED, DeviceIcons.iconFor(l.info), ""))
            for (d in nearby) blips.add(Blip(d.id, d.name, Blip.NEARBY, Icon.PHONE, ""))
            for (k in known) blips.add(Blip(k.id, k.name, Blip.OFFLINE, Icon.PHONE, ""))
            radar.blips = blips

            lists.add(GlassButton(ctx, "Add a device", primary = true) { host.push(PairPage(ctx)) }, bottom = 16)
            if (linked.any { it.viaBluetooth }) {
                lists.add(GlassRow(ctx, Icon.BLUETOOTH, "Connected over Bluetooth only",
                    "It works, but screen sharing, files and other features are slower and may not be smooth. Put both devices on the same Wi-Fi (or a hotspot) for the best experience."), bottom = 14)
            }

            if (linked.isNotEmpty()) {
                lists.add(sectionLabel("Linked"), bottom = 10)
                for (l in linked) {
                    val r = GlassRow(ctx, DeviceIcons.iconFor(l.info), l.peerName, subtitle(l.info, l.rttMs, l.remoteIp))
                    r.pressable = true
                    r.setOnClickListener { deviceSheet(l.peerId) }
                    lists.add(r, bottom = 10)
                }
                lists.add(ctx.spacer8())
            }
            if (nearby.isNotEmpty()) {
                lists.add(sectionLabel("Nearby"), bottom = 10)
                for (d in nearby) {
                    val paired = Pairing.isPaired(d.id)
                    val r = GlassRow(ctx, Icon.PHONE, d.name, d.ip + when {
                        paired -> " · paired"
                        d.pairOpen -> " · showing a pairing code · tap to enter it"
                        else -> " · not paired · tap to pair with a code"
                    })
                    r.pressable = true
                    r.setOnClickListener {
                        if (paired) { Hub.connect(d.ip, d.port, d.id); host.toast("Connecting to ${d.name}…") }
                        else host.push(PairPage(ctx, startOnJoin = true))
                    }
                    lists.add(r, bottom = 10)
                }
                lists.add(ctx.spacer8())
            }
            if (known.isNotEmpty()) {
                lists.add(sectionLabel("Paired, not around"), bottom = 10)
                for (k in known) {
                    val r = GlassRow(ctx, Icon.LINK, k.name, if (k.lastIp.isNotEmpty()) "Last seen at ${k.lastIp}" else "Offline")
                    r.pressable = true
                    r.setOnClickListener { offlineSheet(k) }
                    lists.add(r, bottom = 10)
                }
            }
            val btCodes = BtLinks.seen.values.count { it.pairOpen }
            if (btCodes > 0) {
                val r = GlassRow(ctx, Icon.BLUETOOTH, "Bluetooth device showing a code", "Tap to enter its code")
                r.pressable = true
                r.setOnClickListener { host.push(PairPage(ctx, startOnJoin = true)) }
                lists.add(r, bottom = 10)
            }
            if (linked.isEmpty() && nearby.isEmpty() && known.isEmpty()) {
                lists.add(body("Nothing found yet. Tap Add a device on both devices: show the code on one, type or scan it on the other. Same Wi-Fi or hotspot is best; Bluetooth works too."), bottom = 14)
            }
            lists.add(GlassButton(ctx, "Reconnect by IP address") { ipSheet() }, top = 10)
        }
    }

    private fun Context.spacer8(): View = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, 8.dpi) }

    private fun openSheetFor(id: String) {
        if (Hub.link(id) != null) deviceSheet(id)
        else {
            val d = Hub.discovered[id]
            if (d != null) { Hub.connect(d.ip, d.port, d.id); host.toast("Connecting to ${d.name}…") }
            else Pairing.list().firstOrNull { it.id == id }?.let { offlineSheet(it) }
        }
    }

    // ---- sheets ------------------------------------------------------------------------------

    private fun deviceSheet(id: String) {
        val link = Hub.link(id) ?: return
        val s = SheetLayer.body(ctx)
        s.add(heading(link.peerName), bottom = 4)
        s.add(caption(subtitle(link.info, link.rttMs, link.remoteIp)), bottom = 16)
        fun action(icon: Icon, title: String, sub: String, run: () -> Unit) {
            val r = GlassRow(ctx, icon, title, sub)
            r.pressable = true
            r.setOnClickListener { host.sheets.dismiss(); run() }
            s.add(r, bottom = 10)
        }
        action(Icon.SCREEN, "View their screen", "Opens a floating, touchable window") { ScreenViewer.request(link) }
        action(Icon.FILES, "Send files", "Choose files to send") { host.pickFiles(link) }
        action(Icon.CLIPBOARD, "Send my clipboard", "Paste it on ${link.peerName}") {
            if (!ClipboardSync.sendCurrentNow()) host.toast("Nothing to send — copy something first")
        }
        action(Icon.CLOSE, "Disconnect", "Stay paired, just drop the link") { Hub.disconnect(id) }
        action(Icon.TRASH, "Forget this device", "Removes the pairing on this side") { Pairing.forget(id); Hub.disconnect(id); rebuild() }
        host.sheets.show(s)
    }

    private fun offlineSheet(k: PairedDevice) {
        val s = SheetLayer.body(ctx)
        s.add(heading(k.name), bottom = 4)
        s.add(caption("Paired, but not on this network right now."), bottom = 16)
        if (k.lastIp.isNotEmpty()) {
            val r = GlassRow(ctx, Icon.LINK, "Try last address", k.lastIp)
            r.pressable = true
            r.setOnClickListener { host.sheets.dismiss(); Hub.connect(k.lastIp, Hub.PORT, k.id) }
            s.add(r, bottom = 10)
        }
        val f = GlassRow(ctx, Icon.TRASH, "Forget this device", "Removes the pairing on this side")
        f.pressable = true
        f.setOnClickListener { Pairing.forget(k.id); host.sheets.dismiss(); rebuild() }
        s.add(f)
        host.sheets.show(s)
    }

    private fun ipSheet() {
        val s = SheetLayer.body(ctx)
        s.add(heading("Connect by IP address"), bottom = 4)
        s.add(caption("For a device you already paired that does not show up on its own. New devices: use Add a device."), bottom = 16)
        val f = GlassField(ctx, "e.g. 192.168.43.1", "", InputType.TYPE_CLASS_PHONE)
        s.add(f, bottom = 16)
        s.add(GlassButton(ctx, "Connect", primary = true) {
            val ip = f.text
            if (ip.isNotEmpty()) { host.sheets.dismiss(); Hub.connect(ip); host.toast("Connecting…") }
        })
        host.sheets.show(s)
    }
}
