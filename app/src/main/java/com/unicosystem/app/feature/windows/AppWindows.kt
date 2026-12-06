package com.unicosystem.app.feature.windows

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.Msg
import com.unicosystem.app.core.net.PacketReader
import com.unicosystem.app.core.net.PacketWriter
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.core.shizuku.Priv
import com.unicosystem.app.feature.island.IslandController
import com.unicosystem.app.feature.remote.Remote
import com.unicosystem.app.feature.screen.ScreenCaptureService
import com.unicosystem.app.feature.screen.ViewerWindow
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.label
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * App windows: any app, running in its own floating window.
 *
 * With Shizuku, UniCosystem makes a hidden extra display, starts the app on it and shows that
 * display in a floating window you can move, resize and rotate. The app really runs on this
 * device; the window is just where you see and touch it.
 *
 * Drag the window off the edge of the screen to send it to another device. It waits 15 seconds
 * for that device to pick it up ("Open it here" on its island); if nobody does, it comes back.
 * Once picked up, the app keeps running here and only its picture and your touches travel
 * (video like screen sharing, over the encrypted link). Send it back from the other device, or
 * tap the tab at the edge of this screen, and it returns.
 */
object AppWindows {
    const val PICKUP_MS = 15_000L
    const val NAV_KEYBOARD = 101
    const val NAV_SEND = 102
    const val NAV_ROTATE = 103

    enum class Where { HERE, OFFERED, AWAY }

    /** [launch]: what `am start` gets after the display options (`-n <component>`, or a link to view). */
    class Win(val id: Int, val pkg: String, val label: String, val launch: String) {
        @Volatile var displayId = -1
        var w = 720
        var h = 1280
        var dpi = 320
        var window: ViewerWindow? = null
        var lp: WindowManager.LayoutParams? = null
        var surface: Surface? = null
        var texture: SurfaceTexture? = null
        @Volatile var where = Where.HERE
        @Volatile var peer: PeerLink? = null
        var stream: Stream? = null
        var tab: View? = null
        var tabText: TextView? = null
        var side = 1
        var offerSeq = 0
        @Volatile var downTime = 0L
        val awayName: String get() = peer?.peerName ?: "another device"
    }

    private lateinit var app: Context
    private var started = false
    private var wm: WindowManager? = null
    private val wins = ConcurrentHashMap<Int, Win>()
    private val nextId = AtomicInteger((System.currentTimeMillis() % 100_000).toInt() * 10)
    private val input = Executors.newSingleThreadExecutor()
    val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun list(): List<Win> = wins.values.sortedBy { it.id }
    private fun changed() { for (l in listeners) try { l() } catch (_: Throwable) {} }
    private fun toast(s: String) = Ui.post { Toast.makeText(app, s, Toast.LENGTH_LONG).show() }

    fun start(ctx: Context) {
        app = ctx.applicationContext
        if (started) return
        started = true
        wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        Hub.on(Msg.WIN_INPUT) { l, b -> onInput(l, b) }
        Hub.listeners.add(object : Hub.Listener {
            override fun onPeersChanged() {
                Ui.post {
                    for (w in wins.values) {
                        val p = w.peer ?: continue
                        if (w.where != Where.HERE && (p.isClosed || Hub.link(p.peerId) == null)) bringHere(w, "Lost the link to ${p.peerName}: ${w.label} came back")
                    }
                }
            }
        })
    }

    private fun screen(): IntArray {
        val b = wm!!.currentWindowMetrics.bounds
        return intArrayOf(b.width(), b.height())
    }

    // ---- opening and closing ------------------------------------------------------------------

    /**
     * Opens [pkg] in a new window. With [sendTo] it isn't shown here at all but streamed straight to
     * that device (it asked for it). Returns an error message, or null when it is opening.
     */
    fun open(ctx: Context, pkg: String, sendTo: PeerLink? = null): String? {
        start(ctx)
        if (!Priv.isReady) return "App windows need Shizuku on ${Prefs.deviceName} (it runs the app in its own window)"
        if (sendTo == null && !Perms.canOverlay(app)) { Perms.openOverlay(app); return "Allow 'Display over other apps' first" }
        val launch = app.packageManager.getLaunchIntentForPackage(pkg) ?: return "That app can't be opened"
        val comp = launch.component?.flattenToShortString() ?: return "That app can't be opened"
        val label = try { app.packageManager.getApplicationLabel(app.packageManager.getApplicationInfo(pkg, 0)).toString() } catch (_: Throwable) { pkg }
        return place(Win(nextId.incrementAndGet(), pkg, label, "-n $comp"), sendTo, false)
    }

    /**
     * Opens a web or video link in a window: in app [pkg] when it is installed here (the app it was
     * shared from, e.g. YouTube), otherwise in whatever opens such links. [landscape] for videos.
     */
    fun openUrl(ctx: Context, url: String, pkg: String, sendTo: PeerLink?, landscape: Boolean): String? {
        start(ctx)
        if (!Priv.isReady) return "Playing it here needs Shizuku on ${Prefs.deviceName}"
        if (sendTo == null && !Perms.canOverlay(app)) { Perms.openOverlay(app); return "Allow 'Display over other apps' first" }
        val u = android.net.Uri.parse(url)
        if (u.scheme !in setOf("http", "https") || url.any { it.isWhitespace() || it.code < 32 }) return "Only web links can be played"
        val view = android.content.Intent(android.content.Intent.ACTION_VIEW, u).addCategory(android.content.Intent.CATEGORY_BROWSABLE)
        val pm = app.packageManager
        val usePkg = pkg.takeIf { it.matches(Regex("[A-Za-z0-9_.]+")) && android.content.Intent(view).setPackage(it).resolveActivity(pm) != null }
        val handler = usePkg ?: view.resolveActivity(pm)?.packageName?.takeIf { it != "android" } ?: ""
        val label = (if (handler.isNotEmpty()) try { pm.getApplicationLabel(pm.getApplicationInfo(handler, 0)).toString() } catch (_: Throwable) { null } else null)
            ?: (u.host ?: "Link").removePrefix("www.")
        val quoted = "'" + url.replace("'", "'\\''") + "'"
        val args = "-a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d $quoted" + (usePkg?.let { " -p $it" } ?: "")
        return place(Win(nextId.incrementAndGet(), handler.ifEmpty { "link" }, label, args), sendTo, landscape)
    }

    private fun place(win: Win, sendTo: PeerLink?, landscape: Boolean): String? {
        val s = screen()
        // a phone-shaped window; the density keeps apps at their normal phone layout
        val short = 720
        val long = (short * 2.0f).toInt() / 16 * 16
        if (landscape) { win.w = (short * 16 / 9) / 16 * 16; win.h = short } else { win.w = short; win.h = long }
        win.dpi = (app.resources.displayMetrics.densityDpi * short / minOf(s[0], s[1]).toFloat()).toInt().coerceIn(200, 480)
        wins[win.id] = win
        if (sendTo == null) showWindow(win)
        else {
            if (!createDisplay(win, null)) return "Couldn't make a window on ${Prefs.deviceName}"
            win.where = Where.AWAY; win.peer = sendTo
            win.side = 1
        }
        changed()
        return null
    }

    private fun createDisplay(win: Win, surface: Surface?): Boolean {
        val (id, err) = Priv.createDisplay("UniCosystem · ${win.label}", win.w, win.h, win.dpi, surface)
        if (id < 0) {
            Diag.log("windows", "virtual display failed: $err")
            toast("Couldn't open ${win.label} in a window: $err")
            close(win, notify = false)
            return false
        }
        win.displayId = id
        Thread({
            val out = Priv.exec("am start --display $id --windowingMode 1 -f 0x18000000 ${win.launch}", 12_000) ?: ""
            if (out.contains("Error", true) || out.contains("Exception")) {
                Diag.log("windows", "launch: $out")
                toast("${win.label} didn't start in a window: ${out.lineSequence().firstOrNull { it.contains("Error", true) } ?: out.take(120)}")
            }
        }, "uni-win-launch").start()
        return true
    }

    fun close(win: Win, notify: Boolean = true) {
        win.stream?.stop(); win.stream = null
        val p = win.peer
        if (notify && p != null && win.where != Where.HERE) Remote.event(p, "win_closed", JSONObject().put("wid", win.id))
        removeWindow(win)
        removeTab(win)
        if (win.displayId >= 0) { val id = win.displayId; win.displayId = -1; input.execute { Priv.releaseDisplay(id) } }
        try { win.surface?.release() } catch (_: Throwable) {}
        win.surface = null
        wins.remove(win.id)
        changed()
    }

    fun closeAll() { for (w in wins.values.toList()) close(w) }

    // ---- the floating window here ------------------------------------------------------------

    private fun showWindow(win: Win) {
        if (win.window != null) return
        val v = ViewerWindow(app, win.label, true,
            listOf(Icon.BACK to NAV_BACK, Icon.SCREEN to NAV_ROTATE, Icon.SEND to NAV_SEND), showFiles = false)
        v.setRemoteSize(win.w, win.h)
        v.listener = object : ViewerWindow.Listener {
            override fun onSurface(st: SurfaceTexture) {
                st.setDefaultBufferSize(win.w, win.h)
                win.texture = st
                try { win.surface?.release() } catch (_: Throwable) {}
                val sf = Surface(st)
                win.surface = sf
                if (win.where != Where.HERE) return
                if (win.displayId < 0) createDisplay(win, sf) else input.execute { Priv.displaySurface(win.displayId, sf) }
            }
            override fun onSurfaceGone() {
                if (win.where == Where.HERE && win.displayId >= 0) { val id = win.displayId; input.execute { Priv.displaySurface(id, null) } }
                try { win.surface?.release() } catch (_: Throwable) {}
                win.surface = null; win.texture = null
            }
            override fun onTouch(ev: MotionEvent, w: Int, h: Int) = localTouch(win, ev, w, h)
            override fun onNav(which: Int) {
                when (which) {
                    NAV_BACK -> key(win, KeyEvent.KEYCODE_BACK)
                    NAV_ROTATE -> rotate(win)
                    NAV_SEND -> pickDevice(win, 1)
                }
            }
            override fun onFiles() {}
            override fun onClose() { close(win) }
            override fun onMove(dx: Int, dy: Int) = moveBy(win, dx, dy)
            override fun onResize(newWidth: Int) {
                val p = win.lp ?: return
                val s = screen()
                p.width = newWidth.coerceIn(200.dp.toInt().coerceAtMost(s[0]), s[0])
                try { wm?.updateViewLayout(win.window, p) } catch (_: Throwable) {}
            }
            override fun onFitWidth() {
                val p = win.lp ?: return
                val s = screen()
                p.width = (minOf(s[0], s[1]) * 0.9f).toInt(); p.x = (s[0] - p.width) / 2; p.y = (s[1] * 0.08f).toInt()
                try { wm?.updateViewLayout(win.window, p) } catch (_: Throwable) {}
            }
            override fun onSnap() {
                val p = win.lp ?: return
                val s = screen()
                p.x = if (p.x + p.width / 2 < s[0] / 2) s[0] - p.width - 12 else 12
                try { wm?.updateViewLayout(win.window, p) } catch (_: Throwable) {}
            }
            override fun onTile() {}
            override fun onFocus() {}
            override fun onDragEnd() { checkEdge(win) }
        }
        val s = screen()
        val width = (minOf(s[0], s[1]) * 0.62f).toInt()
        val p = WindowManager.LayoutParams(width, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT)
        p.gravity = Gravity.TOP or Gravity.START
        val n = wins.values.count { it.window != null }
        p.x = ((s[0] - width) / 2 + n * 30).coerceAtMost(s[0] - width)
        p.y = (s[1] * 0.1f).toInt() + n * 40
        try {
            wm?.addView(v, p)
            win.window = v; win.lp = p
        } catch (t: Throwable) {
            Diag.err("windows", "addView", t)
            toast("Couldn't show the window")
        }
    }

    private fun removeWindow(win: Win) {
        val v = win.window ?: return
        win.window = null
        try { wm?.removeView(v) } catch (_: Throwable) {}
    }

    private fun moveBy(win: Win, dx: Int, dy: Int) {
        val p = win.lp ?: return
        val s = screen()
        // the window may hang off the sides: that is how you send it away
        p.x = (p.x + dx).coerceIn(-p.width + 40.dpi, s[0] - 40.dpi)
        p.y = (p.y + dy).coerceIn(0, s[1] - 60.dpi)
        try { wm?.updateViewLayout(win.window, p) } catch (_: Throwable) {}
        win.window?.setStatus(when {
            p.x < -p.width * 0.35f || p.x + p.width > s[0] + p.width * 0.35f -> "Let go to send it to another device"
            else -> null
        })
    }

    private fun checkEdge(win: Win) {
        val p = win.lp ?: return
        val s = screen()
        win.window?.setStatus(null)
        when {
            p.x < -p.width * 0.35f -> pickDevice(win, -1)
            p.x + p.width > s[0] + p.width * 0.35f -> pickDevice(win, 1)
        }
    }

    private fun snapOnScreen(win: Win) {
        val p = win.lp ?: return
        val s = screen()
        p.x = p.x.coerceIn(8, (s[0] - p.width - 8).coerceAtLeast(8))
        try { wm?.updateViewLayout(win.window, p) } catch (_: Throwable) {}
    }

    private fun localTouch(win: Win, ev: MotionEvent, vw: Int, vh: Int) {
        if (win.displayId < 0 || vw <= 0 || vh <= 0) return
        val n = ev.pointerCount.coerceAtMost(10)
        val ids = IntArray(n) { ev.getPointerId(it) }
        val xs = FloatArray(n) { (ev.getX(it) / vw * win.w).coerceIn(0f, win.w - 1f) }
        val ys = FloatArray(n) { (ev.getY(it) / vh * win.h).coerceIn(0f, win.h - 1f) }
        val action = ev.action
        val down = ev.downTime
        val id = win.displayId
        input.execute { Priv.touchOn(id, action, ids, xs, ys, down) }
    }

    private fun key(win: Win, code: Int) {
        val id = win.displayId
        if (id >= 0) input.execute { Priv.keyOn(id, code) }
    }

    private fun rotate(win: Win) {
        if (win.displayId < 0) return
        val nw = win.h; val nh = win.w
        win.w = nw; win.h = nh
        val id = win.displayId
        input.execute {
            Priv.resizeDisplay(id, nw, nh, win.dpi)
            Ui.post {
                win.texture?.setDefaultBufferSize(nw, nh)
                win.window?.setRemoteSize(nw, nh)
                if (win.where == Where.HERE) win.surface?.let { sf -> input.execute { Priv.displaySurface(id, sf) } }
                val p = win.peer
                if (win.where == Where.AWAY && p != null) { win.stream?.stop(); win.stream = Stream(win, p).also { if (!it.start()) bringHere(win, "Couldn't keep streaming ${win.label}") } }
            }
        }
    }

    // ---- sending it to another device ---------------------------------------------------------

    private fun pickDevice(win: Win, side: Int) {
        val peers = Hub.peers()
        if (peers.isEmpty()) { snapOnScreen(win); toast("No linked device to send it to"); return }
        if (peers.size == 1) { offer(win, peers[0], side); return }
        // several devices: a small chooser at that edge
        val box = GlassPanel(app).apply { cornerDp = 22f; density = 2f }
        val col = LinearLayout(app).apply { orientation = LinearLayout.VERTICAL; setPadding(12.dpi, 12.dpi, 12.dpi, 12.dpi) }
        col.add(app.label("Send ${win.label} to", 13f, Theme.TEXT2), bottom = 8)
        var chooser: View? = null
        fun dismiss() { chooser?.let { try { wm?.removeView(it) } catch (_: Throwable) {} }; chooser = null }
        for (p in peers) col.add(GlassButton(app, p.peerName, primary = true) { dismiss(); offer(win, p, side) }, w = 200.dpi, bottom = 6)
        col.add(GlassButton(app, "Cancel") { dismiss(); snapOnScreen(win) }, w = 200.dpi)
        box.addView(col, FrameLayout.LayoutParams(-2, -2))
        val lp = WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)
        lp.gravity = (if (side < 0) Gravity.START else Gravity.END) or Gravity.CENTER_VERTICAL
        lp.x = 16.dpi
        try { wm?.addView(box, lp); chooser = box } catch (_: Throwable) { offer(win, peers[0], side) }
    }

    /** Offers the window to [link]; it has [PICKUP_MS] to take it. */
    fun offer(win: Win, link: PeerLink, side: Int) {
        win.where = Where.OFFERED
        win.peer = link
        win.side = side
        val seq = ++win.offerSeq
        if (win.displayId >= 0) { val id = win.displayId; input.execute { Priv.displaySurface(id, null) } }
        removeWindow(win)
        showTab(win)
        val until = System.currentTimeMillis() + PICKUP_MS
        Remote.request(link, "app_window", "offer", JSONObject().put("wid", win.id).put("label", win.label).put("pkg", win.pkg)
            .put("w", win.w).put("h", win.h).put("ms", PICKUP_MS).put("icon", iconB64(win.pkg))) { r ->
            if (!r.ok && win.offerSeq == seq && win.where == Where.OFFERED) bringHere(win, r.message.ifEmpty { "${link.peerName} can't take it" })
        }
        // countdown on the tab, then give up
        fun tick() {
            if (win.offerSeq != seq || win.where != Where.OFFERED) return
            val left = ((until - System.currentTimeMillis()) / 1000).toInt()
            if (left <= 0) {
                Remote.event(link, "win_cancel", JSONObject().put("wid", win.id))
                bringHere(win, "${link.peerName} didn't pick up ${win.label}")
                return
            }
            win.tabText?.text = "${link.peerName} · $left"
            Ui.postDelayed(250) { tick() }
        }
        tick()
        IslandController.eco("Sent to ${link.peerName}", "Open it there within 15 s")
        changed()
    }

    private fun iconB64(pkg: String): String = try {
        val d = app.packageManager.getApplicationIcon(pkg)
        val bmp = android.graphics.Bitmap.createBitmap(96, 96, android.graphics.Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, 96, 96); d.draw(android.graphics.Canvas(bmp))
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
    } catch (_: Throwable) { "" }

    private fun showTab(win: Win) {
        removeTab(win)
        val pill = GlassPanel(app).apply { cornerDp = 18f; density = 2f; tint = Theme.accent; pressable = true }
        val t = app.label("", 12.5f, Theme.TEXT, Theme.medium, Gravity.CENTER)
        t.setPadding(14.dpi, 0, 14.dpi, 0)
        pill.addView(t, FrameLayout.LayoutParams(-2, 36.dpi, Gravity.CENTER))
        pill.setOnClickListener { bringHere(win, if (win.where == Where.AWAY) "${win.label} is back" else null) }
        val lp = WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
        lp.gravity = (if (win.side < 0) Gravity.START else Gravity.END) or Gravity.TOP
        lp.y = (screen()[1] * 0.32f).toInt() + (wins.values.count { it.tab != null } * 44).dpi
        lp.x = 4.dpi
        try { wm?.addView(pill, lp); win.tab = pill; win.tabText = t } catch (_: Throwable) {}
    }

    private fun removeTab(win: Win) {
        val t = win.tab ?: return
        win.tab = null; win.tabText = null
        try { wm?.removeView(t) } catch (_: Throwable) {}
    }

    /** The window comes back to this screen (offer expired, sent back, or the link dropped). */
    fun bringHere(win: Win, msg: String?) {
        if (!wins.containsKey(win.id)) return
        val was = win.where
        val p = win.peer
        win.offerSeq++
        win.stream?.stop(); win.stream = null
        if (was == Where.AWAY && p != null && !p.isClosed) Remote.event(p, "win_closed", JSONObject().put("wid", win.id))
        win.where = Where.HERE
        win.peer = null
        removeTab(win)
        if (!Perms.canOverlay(app)) { toast("${win.label} came back, but 'Display over other apps' is off"); return }
        if (win.displayId >= 0) { val id = win.displayId; input.execute { Priv.displaySurface(id, null) } }
        // the new window's surface is handed to the display as soon as it exists (onSurface)
        showWindow(win)
        if (msg != null) toast(msg)
        changed()
    }

    // ---- requests from the other device --------------------------------------------------------

    fun handle(c: Context, link: PeerLink, action: String, a: JSONObject, reply: (Remote.Result) -> Unit) {
        start(c)
        val me = Prefs.deviceName
        when (action) {
            "offer" -> reply(WinViewer.offered(c, link, a))
            "accept" -> {
                val win = wins[a.optInt("wid")]
                if (win == null || win.where != Where.OFFERED || win.peer?.peerId != link.peerId) { reply(Remote.Result(Remote.ERROR, "It isn't waiting any more")); return }
                win.where = Where.AWAY
                win.peer = link
                val st = Stream(win, link)
                if (!st.start()) { bringHere(win, "Couldn't stream ${win.label}"); reply(Remote.Result(Remote.ERROR, "$me couldn't stream it")); return }
                win.stream = st
                win.tabText?.text = "On ${link.peerName} · tap to bring back"
                reply(Remote.Result(Remote.OK, "", JSONObject().put("w", win.w).put("h", win.h)))
                changed()
            }
            "back" -> {
                val win = wins[a.optInt("wid")]
                if (win != null && win.peer?.peerId == link.peerId) bringHere(win, "${win.label} is back from ${link.peerName}")
                reply(Remote.Result(Remote.OK, "Sent back to $me"))
            }
            "close" -> {
                wins[a.optInt("wid")]?.takeIf { it.peer?.peerId == link.peerId }?.let { close(it, notify = false) }
                reply(Remote.Result(Remote.OK, "Closed on $me"))
            }
            "pull" -> {
                // the other device asks for one of this device's apps, in a window over there.
                // That shows this device's app on another screen, so it is always asked here first.
                val pkg = a.optString("pkg")
                if (!pkg.matches(Regex("[A-Za-z0-9_.]+"))) { reply(Remote.Result(Remote.ERROR, "Bad app id")); return }
                if (!Priv.isReady) { reply(Remote.Result(Remote.UNAVAILABLE, "App windows need Shizuku on $me")); return }
                val f = com.unicosystem.app.feature.remote.Features.byId("app_window")
                if (f == null) { reply(Remote.Result(Remote.ERROR, "Not available")); return }
                com.unicosystem.app.feature.remote.ConsentActivity.ask(c, link, f, "pull") { allowed ->
                    if (allowed) pullNow(link, reply) { open(c, pkg, sendTo = link) } else reply(Remote.Result(Remote.DENIED, "$me said no"))
                }
            }
            "pull_url" -> {
                // a link this device shared: it plays here and only the picture goes to the other device
                val url = a.optString("url")
                val pkg = a.optString("pkg")
                if (!Priv.isReady) { reply(Remote.Result(Remote.UNAVAILABLE, "$me needs Shizuku to play it there")); return }
                val go = { pullNow(link, reply) { openUrl(c, url, pkg, link, a.optBoolean("landscape")) } }
                if (com.unicosystem.app.feature.files.Shared.sharedRecently(link.peerId, url)) go()
                else {
                    val f = com.unicosystem.app.feature.remote.Features.byId("app_window")
                    if (f == null) { reply(Remote.Result(Remote.ERROR, "Not available")); return }
                    com.unicosystem.app.feature.remote.ConsentActivity.ask(c, link, f, "pull") { allowed ->
                        if (allowed) go() else reply(Remote.Result(Remote.DENIED, "$me said no"))
                    }
                }
            }
            else -> reply(Remote.Result(Remote.UNAVAILABLE, "Unknown action"))
        }
    }

    private fun pullNow(link: PeerLink, reply: (Remote.Result) -> Unit, opener: () -> String?) {
        val before = nextId.get()
        val err = opener()
        if (err != null) { reply(Remote.Result(Remote.UNAVAILABLE, err)); return }
        val win = wins.values.filter { it.id > before && it.peer?.peerId == link.peerId }.maxByOrNull { it.id }
        if (win == null) { reply(Remote.Result(Remote.ERROR, "Couldn't open it")); return }
        reply(Remote.Result(Remote.OK, "", JSONObject().put("wid", win.id).put("label", win.label).put("w", win.w).put("h", win.h)))
        // a moment for the app to start on its display, and for the other side to set up its window
        Ui.postDelayed(300) {
            if (!wins.containsKey(win.id)) return@postDelayed
            val st = Stream(win, link)
            if (st.start()) { win.stream = st; showTab(win); win.tabText?.text = "On ${link.peerName} · tap to bring back"; changed() }
            else close(win)
        }
    }

    /** Touches, keys and text from the device showing the window. */
    private fun onInput(link: PeerLink, b: ByteArray) {
        try {
            val r = PacketReader(b)
            val win = wins[r.int()] ?: return
            if (win.where != Where.AWAY || win.peer?.peerId != link.peerId || win.displayId < 0) return
            val id = win.displayId
            when (r.byte()) {
                0 -> {
                    val action = r.int()
                    val n = r.byte().coerceIn(1, 10)
                    val ids = IntArray(n); val xs = FloatArray(n); val ys = FloatArray(n)
                    for (i in 0 until n) { ids[i] = r.byte(); xs[i] = r.float().coerceIn(0f, 1f) * (win.w - 1); ys[i] = r.float().coerceIn(0f, 1f) * (win.h - 1) }
                    if (action and MotionEvent.ACTION_MASK == MotionEvent.ACTION_DOWN) win.downTime = SystemClock.uptimeMillis()
                    val down = win.downTime
                    input.execute { Priv.touchOn(id, action, ids, xs, ys, down) }
                }
                1 -> { val code = r.int(); input.execute { Priv.keyOn(id, code) } }
                2 -> typeText(id, r.str())
                3 -> win.stream?.keyFrame()
                4 -> Ui.post { rotate(win) }
            }
        } catch (t: Throwable) { Diag.err("windows", "input", t) }
    }

    private fun typeText(display: Int, text: String) {
        if (text.isEmpty()) return
        input.execute {
            // letters the virtual keyboard map has go in as key presses; anything else is pasted
            val typed = text.all { it.code in 32..126 || it == '\n' } && Priv.textOn(display, text)
            if (!typed) Ui.post {
                try { (app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("UniCosystem", text)) } catch (_: Throwable) {}
                input.execute { Priv.keyOn(display, KeyEvent.KEYCODE_PASTE) }
            }
        }
    }

    private const val NAV_BACK = 1

    // ---- video of one window ------------------------------------------------------------------

    /** Encodes the window's display and sends it to [link]. */
    class Stream(private val win: Win, private val link: PeerLink) {
        @Volatile private var running = false
        private var codec: MediaCodec? = null
        private var surface: Surface? = null
        @Volatile private var config: ByteArray? = null
        @Volatile private var needConfig = false

        fun start(): Boolean {
            val fps = 60
            val bps = Prefs.int("win_mbps", 8) * 1_000_000
            val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, win.w, win.h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bps)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)
                setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1)
            }
            for (extras in booleanArrayOf(true, false)) {
                var c: MediaCodec? = null
                try {
                    if (extras) { fmt.setInteger(MediaFormat.KEY_PRIORITY, 0); fmt.setInteger("low-latency", 1) }
                    else { fmt.removeKey(MediaFormat.KEY_PRIORITY); fmt.removeKey("low-latency"); fmt.removeKey(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES) }
                    val name = MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, win.w, win.h))
                    c = if (name != null) MediaCodec.createByCodecName(name) else MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                    c.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    val s = c.createInputSurface()
                    c.start()
                    codec = c; surface = s
                    running = true
                    if (!Priv.displaySurface(win.displayId, s)) { stop(); return false }
                    link.send(Msg.WIN_CFG, PacketWriter().int(win.id).int(win.w).int(win.h).int(fps).build())
                    Thread({ drain(c) }, "uni-win-enc").also { it.priority = Thread.MAX_PRIORITY }.start()
                    return true
                } catch (t: Throwable) {
                    try { c?.release() } catch (_: Throwable) {}
                    codec = null
                    Diag.err("windows", "encoder (extras=$extras)", t)
                }
            }
            return false
        }

        private fun drain(c: MediaCodec) {
            val info = MediaCodec.BufferInfo()
            try {
                while (running) {
                    val idx = c.dequeueOutputBuffer(info, 20_000)
                    if (idx < 0) continue
                    val buf = c.getOutputBuffer(idx)
                    if (buf != null && info.size > 0) {
                        val data = ByteArray(info.size)
                        buf.position(info.offset); buf.get(data, 0, info.size)
                        val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        val isKey = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                        if (isConfig) config = data
                        if (isKey && needConfig) { config?.let { send(ScreenCaptureService.FLAG_CONFIG, 0, it, true) }; needConfig = false }
                        val flags = (if (isConfig) ScreenCaptureService.FLAG_CONFIG else 0) or (if (isKey) ScreenCaptureService.FLAG_KEY else 0)
                        send(flags, info.presentationTimeUs, data, isConfig || isKey)
                    }
                    c.releaseOutputBuffer(idx, false)
                }
            } catch (t: Throwable) {
                if (running) Diag.err("windows", "encode", t)
            }
        }

        private fun send(flags: Int, pts: Long, data: ByteArray, important: Boolean) {
            val body = PacketWriter().int(win.id).byte(flags).long(pts).raw(data).build()
            if (important) link.send(Msg.WIN_FRAME, body) else link.sendDroppable(Msg.WIN_FRAME, body, 6)
        }

        fun keyFrame() {
            needConfig = true
            try { codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) } catch (_: Throwable) {}
        }

        fun stop() {
            running = false
            val c = codec; codec = null
            try { c?.stop() } catch (_: Throwable) {}
            try { c?.release() } catch (_: Throwable) {}
            try { surface?.release() } catch (_: Throwable) {}
            surface = null
        }
    }
}
