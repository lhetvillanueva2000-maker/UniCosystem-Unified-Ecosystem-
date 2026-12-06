package com.unicosystem.app.ui.pages

import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.core.shizuku.Priv
import com.unicosystem.app.feature.remote.Remote
import com.unicosystem.app.feature.windows.AppWindows
import com.unicosystem.app.feature.windows.WinViewer
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassField
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.SheetLayer
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import java.util.concurrent.Executors

/**
 * App windows: open this device's apps in floating windows, see where every window is, and open
 * another device's apps here.
 */
class WindowsPage(ctx: Context) : Page(ctx) {
    private val scaffold = Scaffold(ctx, "App windows", "Any app in a floating window. Drag a window off the edge of the screen to send it to another device.", back = { host.pop() })
    override val view: View get() = scaffold
    private val setup = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val open = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val remote = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val apps = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val search = GlassField(ctx, "Search apps")
    private var shown = false
    private var all: List<Pair<String, String>> = emptyList()
    private val icons = HashMap<String, Drawable?>()
    private val io = Executors.newSingleThreadExecutor()
    private val refresh: () -> Unit = { Ui.post { if (shown) renderOpen() } }
    private val hubL = object : Hub.Listener { override fun onPeersChanged() { Ui.post { if (shown) { renderOpen(); renderRemote() } } } }
    private val privL: () -> Unit = { Ui.post { if (shown) renderSetup() } }

    init {
        val c = scaffold.content
        c.add(setup)
        c.add(sectionLabel("Open windows"), top = 6, bottom = 10)
        c.add(open)
        c.add(sectionLabel("From another device"), top = 14, bottom = 10)
        c.add(remote)
        c.add(sectionLabel("Open an app here in a window"), top = 14, bottom = 10)
        c.add(search, h = 48.dpi, bottom = 10)
        c.add(apps)
        search.edit.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) { renderApps() }
        })
    }

    override fun onShow() {
        shown = true
        AppWindows.start(ctx); WinViewer.start(ctx)
        AppWindows.listeners.add(refresh)
        WinViewer.listeners.add(refresh)
        Hub.listeners.add(hubL)
        Priv.listeners.add(privL)
        renderSetup(); renderOpen(); renderRemote()
        if (all.isEmpty()) loadApps() else renderApps()
    }

    override fun onHide() {
        shown = false
        AppWindows.listeners.remove(refresh)
        WinViewer.listeners.remove(refresh)
        Hub.listeners.remove(hubL)
        Priv.listeners.remove(privL)
    }

    private fun say(s: String) = host.toast(s)

    private fun renderSetup() {
        setup.removeAllViews()
        if (!Priv.isReady) {
            val p = GlassPanel(ctx).apply { cornerDp = 22f; tint = Theme.WARN }
            val col = vbox(); col.setPadding(16.dpi, 14.dpi, 16.dpi, 14.dpi)
            col.add(label("Needs Shizuku on this device", 15f, Theme.TEXT, Theme.medium), bottom = 4)
            col.add(caption("To open this device's apps in windows, UniCosystem makes an extra hidden screen for each app. Android only lets Shizuku do that (Shizuku is not root). Windows sent from your other devices open here without it."), bottom = 10)
            val row = hbox()
            row.add(GlassButton(ctx, "Open Shizuku", primary = true) { Priv.openShizukuApp(ctx) }, w = 0, weight = 1f, right = 6)
            row.add(GlassButton(ctx, "Connect") { Priv.reconnect(); Priv.requestPermission() }, w = 0, weight = 1f)
            col.add(row)
            p.addView(col, FrameLayout.LayoutParams(-1, -2))
            setup.add(p, bottom = 12)
        }
        if (!Perms.canOverlay(ctx)) {
            val r = GlassRow(ctx, Icon.SQUARE, "Allow 'Display over other apps'", "Windows float over everything, so this is needed on every device")
            r.pressable = true
            r.setOnClickListener { Perms.openOverlay(ctx) }
            setup.add(r, bottom = 12)
        }
        val how = GlassPanel(ctx).apply { cornerDp = 22f }
        val col = vbox(); col.setPadding(16.dpi, 12.dpi, 16.dpi, 12.dpi)
        col.add(label("How to send a window", 14f, Theme.TEXT, Theme.medium), bottom = 4)
        col.add(caption("Hold the window's title bar and drag it off the left or right edge, then let go. Or tap the send button under it. The other device shows \"Open\" for 15 seconds; if nobody taps it, the window comes back. The app keeps running here, so nothing is lost. Tap the tab at the edge of this screen (or the phone button over there) to bring it back."))
        how.addView(col, FrameLayout.LayoutParams(-1, -2))
        setup.add(how, bottom = 8)
    }

    private fun renderOpen() {
        open.removeAllViews()
        val mine = AppWindows.list()
        val theirs = WinViewer.list()
        if (mine.isEmpty() && theirs.isEmpty()) { open.add(caption("No windows open."), bottom = 4); return }
        for (w in mine) {
            val where = when (w.where) {
                AppWindows.Where.HERE -> "On this screen"
                AppWindows.Where.OFFERED -> "Waiting for ${w.awayName} to open it"
                AppWindows.Where.AWAY -> "Showing on ${w.awayName} · runs here"
            }
            val p = GlassPanel(ctx).apply { cornerDp = 22f }
            val col = vbox(); col.setPadding(14.dpi, 12.dpi, 14.dpi, 12.dpi)
            val head = hbox()
            head.add(appIcon(w.pkg), w = 34.dpi, h = 34.dpi, right = 10)
            val t = vbox()
            t.add(label(w.label, 15f, Theme.TEXT, Theme.medium))
            t.add(label(where, 12.5f, if (w.where == AppWindows.Where.HERE) Theme.TEXT2 else Theme.GOOD), top = 2)
            head.add(t, w = 0, weight = 1f)
            col.add(head, bottom = 10)
            val row = hbox()
            if (w.where != AppWindows.Where.HERE) row.add(GlassButton(ctx, "Bring here", primary = true) { AppWindows.bringHere(w, null) }, w = 0, weight = 1f, right = 6)
            else row.add(GlassButton(ctx, "Send to…", primary = true) { sendSheet(w) }, w = 0, weight = 1f, right = 6)
            row.add(GlassButton(ctx, "Close app window") { AppWindows.close(w) }, w = 0, weight = 1.3f)
            col.add(row)
            p.addView(col, FrameLayout.LayoutParams(-1, -2))
            open.add(p, bottom = 10)
        }
        for (s in theirs) {
            val r = GlassRow(ctx, Icon.APPS, s.label, "From ${s.link.peerName} · it runs there",
                GlassButton(ctx, "Send back") { s.close(true, "Sent ${s.label} back to ${s.link.peerName}") })
            open.add(r, bottom = 10)
        }
    }

    private fun sendSheet(w: AppWindows.Win) {
        val peers = Hub.peers()
        if (peers.isEmpty()) { say("No linked device to send it to"); return }
        val s = SheetLayer.body(ctx)
        s.add(heading("Send ${w.label} to"), bottom = 12)
        for (p in peers) s.add(GlassButton(ctx, p.peerName, primary = true) { host.sheets.dismiss(); AppWindows.offer(w, p, 1) }, bottom = 8)
        s.add(GlassButton(ctx, "Cancel") { host.sheets.dismiss() })
        host.sheets.show(s)
    }

    private fun renderRemote() {
        remote.removeAllViews()
        val peers = Hub.peers()
        if (peers.isEmpty()) { remote.add(caption("Link another device to open its apps here."), bottom = 4); return }
        for (p in peers) {
            val r = GlassRow(ctx, Icon.APPS, "Open an app from ${p.peerName}", "It runs on ${p.peerName} (needs Shizuku there) and shows here in a window")
            r.pressable = true
            r.setOnClickListener { remoteApps(p) }
            remote.add(r, bottom = 8)
        }
    }

    private fun remoteApps(l: PeerLink) {
        val s = SheetLayer.body(ctx)
        s.add(heading("Apps on ${l.peerName}"), bottom = 4)
        s.add(caption("${l.peerName} asks before showing one here."), bottom = 10)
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
                val row = GlassRow(ctx, null, name, null)
                row.pressable = true
                row.setOnClickListener { host.sheets.dismiss(); WinViewer.pull(ctx, l, pkg, name) { m -> say(m) } }
                list.add(row, bottom = 6)
            }
        }
    }

    // ---- this device's apps ---------------------------------------------------------------------

    private fun loadApps() {
        apps.removeAllViews()
        apps.add(caption("Loading apps…"))
        io.execute {
            val pm = ctx.packageManager
            val l = try {
                pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                    .map { ri: ResolveInfo -> ri.activityInfo.packageName to ri.loadLabel(pm).toString() }
                    .filter { it.first != ctx.packageName }
                    .distinctBy { it.first }
                    .sortedBy { it.second.lowercase() }
            } catch (_: Throwable) { emptyList() }
            Ui.post { all = l; if (shown) renderApps() }
        }
    }

    private fun renderApps() {
        apps.removeAllViews()
        val q = search.text.trim().lowercase()
        val shownApps = if (q.isEmpty()) all else all.filter { it.second.lowercase().contains(q) || it.first.contains(q) }
        if (shownApps.isEmpty()) { apps.add(caption(if (all.isEmpty()) "Loading apps…" else "No app matches.")); return }
        for ((pkg, name) in shownApps.take(150)) {
            val p = GlassPanel(ctx).apply { cornerDp = 18f; pressable = true }
            val row = hbox(); row.setPadding(12.dpi, 8.dpi, 12.dpi, 8.dpi)
            row.add(appIcon(pkg), w = 32.dpi, h = 32.dpi, right = 12)
            row.add(label(name, 15f), w = 0, weight = 1f)
            row.add(IconView(ctx, Icon.EXPAND, Theme.TEXT3, 16f), w = 24.dpi, h = 24.dpi)
            p.addView(row, FrameLayout.LayoutParams(-1, -2))
            p.setOnClickListener {
                val err = AppWindows.open(ctx, pkg)
                if (err != null) say(err) else say("Opening $name in a window…")
            }
            apps.add(p, bottom = 6)
        }
        if (shownApps.size > 150) apps.add(caption("Search to see more apps."), top = 4)
    }

    private fun appIcon(pkg: String): ImageView {
        val iv = ImageView(ctx)
        if (icons.containsKey(pkg)) iv.setImageDrawable(icons[pkg])
        else io.execute {
            val d = try { ctx.packageManager.getApplicationIcon(pkg) } catch (_: Throwable) { null }
            Ui.post { icons[pkg] = d; iv.setImageDrawable(d) }
        }
        return iv
    }
}
