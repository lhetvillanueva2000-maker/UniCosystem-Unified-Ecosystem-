package com.unicosystem.app.ui.pages

import android.content.Context
import android.text.format.DateUtils
import android.view.View
import android.widget.LinearLayout
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.feature.clipboard.ClipHistory
import com.unicosystem.app.feature.clipboard.ClipboardSync
import com.unicosystem.app.feature.remote.Remote
import com.unicosystem.app.ui.kit.ChipRow
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.SheetLayer
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.caption
import org.json.JSONObject

/**
 * Universal clipboard history: what you copied on every one of your devices, newest first, in one
 * list. Tap a clip to copy it here; hold it to paste it on another device instead.
 */
class ClipboardPage(ctx: Context) : Page(ctx) {
    private val scaffold = Scaffold(ctx, "Clipboard", "Everything you copied on all your devices", back = { host.pop() })
    override val view: View get() = scaffold
    private val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val status = ctx.caption("")
    /** Clips per device name ("" = this device), as last loaded. */
    private val byDevice = LinkedHashMap<String, List<ClipHistory.Item>>()
    private var filter = 0
    private var shown = false

    init {
        val c = scaffold.content
        c.add(status, bottom = 10)
        c.add(list)
        val row = hbox()
        row.add(GlassButton(ctx, "Refresh") { load() }, w = 0, weight = 1f, right = 8)
        row.add(GlassButton(ctx, "Clear this device") { ClipHistory.clear(); load() }, w = 0, weight = 1f)
        c.add(row, top = 12, bottom = 8)
        c.add(ctx.switchRow(Icon.HISTORY, "Keep history", "On this device. Each device keeps its own 40 clips", Prefs.bool("clip_history_on", true)) { Prefs.set("clip_history_on", it) }, bottom = 8)
    }

    override fun onShow() { shown = true; load() }
    override fun onHide() { shown = false }

    private fun load() {
        byDevice.clear()
        byDevice[""] = ClipHistory.all()
        val peers = Hub.peers()
        status.text = if (peers.isEmpty()) "Only this device is linked right now." else "Loading from ${peers.joinToString { it.peerName }}…"
        render()
        var pending = peers.size
        for (p in peers) {
            Remote.request(p, "clip_history", "list", timeoutMs = 8000) { r ->
                pending--
                if (r.ok) {
                    val a = r.data.optJSONArray("items")
                    val items = ArrayList<ClipHistory.Item>()
                    if (a != null) for (i in 0 until a.length()) a.optJSONObject(i)?.let { items.add(ClipHistory.Item.of(it)) }
                    byDevice[p.peerName] = items.map { ClipHistory.Item(it.text, it.source, it.time, it.device.ifEmpty { p.peerName }) }
                }
                if (pending <= 0) status.text = "${byDevice.values.sumOf { it.size }} clips from ${byDevice.size} device${if (byDevice.size == 1) "" else "s"}"
                if (shown) render()
            }
        }
    }

    private fun merged(): List<ClipHistory.Item> {
        val seen = HashSet<String>()
        val all = byDevice.values.flatten().sortedByDescending { it.time }
        return all.filter { seen.add(it.text) }
    }

    private fun render() {
        list.removeAllViews()
        val names = listOf("All") + byDevice.keys.map { it.ifEmpty { "This device" } }
        if (filter >= names.size) filter = 0
        if (names.size > 2) list.add(ChipRow(ctx, names, filter) { filter = it; render() }, bottom = 12)
        val items = if (filter == 0) merged() else byDevice.values.elementAt(filter - 1)
        if (items.isEmpty()) { list.add(body("Nothing copied yet. Copy something on any of your devices.")); return }
        for (item in items) {
            val where = item.device.ifEmpty { Prefs.deviceName }
            val url = com.unicosystem.app.feature.files.Shared.firstUrl(item.text)
            val openBtn = url?.let { GlassButton(ctx, "Open") { com.unicosystem.app.feature.files.Shared.openHere(ctx, com.unicosystem.app.feature.files.Shared.classify(item.text)) } }
            val r = GlassRow(ctx, if (url != null) Icon.LINK else Icon.CLIPBOARD, item.text.take(160).replace('\n', ' '), "$where · ${DateUtils.getRelativeTimeSpanString(item.time)}", openBtn)
            r.titleView.maxLines = 3
            r.pressable = true
            r.setOnClickListener { ClipboardSync.setLocal(item.text) }
            r.setOnLongClickListener { more(item); true }
            list.add(r, bottom = 8)
        }
        list.add(caption("Tap to copy here. Hold for more (paste on another device)."), top = 4)
    }

    private fun more(item: ClipHistory.Item) {
        val s = SheetLayer.body(ctx)
        s.add(heading("Clip"), bottom = 4)
        s.add(caption(item.text.take(400)), bottom = 14)
        fun action(icon: Icon, title: String, run: () -> Unit) {
            val r = GlassRow(ctx, icon, title)
            r.pressable = true
            r.setOnClickListener { host.sheets.dismiss(); Ui.post(run) }
            s.add(r, bottom = 8)
        }
        action(Icon.CLIPBOARD, "Copy here") { ClipboardSync.setLocal(item.text) }
        if (com.unicosystem.app.feature.files.Shared.firstUrl(item.text) != null) {
            action(Icon.LINK, "Open link here") { com.unicosystem.app.feature.files.Shared.openHere(ctx, com.unicosystem.app.feature.files.Shared.classify(item.text)) }
            for (p in Hub.peers()) action(Icon.SEND, "Open on ${p.peerName}") {
                com.unicosystem.app.feature.files.Shared.send(p, item.text, "") { m -> host.toast(m) }
            }
        }
        for (p in Hub.peers()) action(Icon.SEND, "Copy on ${p.peerName}") {
            Remote.request(p, "clip_history", "put", JSONObject().put("text", item.text)) { r -> host.toast(r.message.ifEmpty { "Done" }) }
        }
        if (byDevice[""]?.any { it.text == item.text && it.time == item.time } == true) action(Icon.TRASH, "Delete from this device") { ClipHistory.remove(item.text, item.time); load() }
        host.sheets.show(s)
    }
}
