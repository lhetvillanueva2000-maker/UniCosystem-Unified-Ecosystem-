package com.unicosystem.app.feature.windows

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Bundle
import android.text.InputType
import android.util.Base64
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Notif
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
import com.unicosystem.app.feature.remote.Remote
import com.unicosystem.app.feature.screen.ScreenCaptureService
import com.unicosystem.app.feature.screen.ViewerWindow
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassField
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.hbox
import com.unicosystem.app.ui.kit.label
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * The receiving side of app windows: a window another device sent over (or one you pulled from
 * it). Shows the 15-second "Open it here" prompt, then a floating window with the app's picture;
 * your touches and typing go back to the device the app really runs on.
 */
object WinViewer {
    const val NAV_BACK = 1
    const val NAV_TYPE = 101
    const val NAV_SEND_BACK = 102
    const val NAV_ROTATE = 103

    class Offer(val link: PeerLink, val wid: Int, val label: String, val w: Int, val h: Int, val until: Long, val icon: Bitmap?) {
        var view: View? = null
        var text: TextView? = null
        val key get() = "${link.peerId}:$wid"
    }

    private lateinit var app: Context
    private var started = false
    private var wm: WindowManager? = null
    private val offers = ConcurrentHashMap<String, Offer>()
    private val sessions = ConcurrentHashMap<String, Session>()
    val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun list(): List<Session> = sessions.values.toList()
    private fun changed() = Ui.post { for (l in listeners) try { l() } catch (_: Throwable) {} }
    private fun toast(s: String) = Ui.post { Toast.makeText(app, s, Toast.LENGTH_LONG).show() }
    private fun keyOf(peerId: String, wid: Int) = "$peerId:$wid"

    fun start(ctx: Context) {
        app = ctx.applicationContext
        if (started) return
        started = true
        wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        Hub.on(Msg.WIN_CFG) { l, b ->
            try {
                val r = PacketReader(b)
                val wid = r.int(); val w = r.int(); val h = r.int(); val fps = r.int()
                sessions[keyOf(l.peerId, wid)]?.let { s -> Ui.post { s.onCfg(w, h, fps) } }
            } catch (_: Throwable) {}
        }
        Hub.on(Msg.WIN_FRAME) { l, b ->
            if (b.size < 14) return@on
            val wid = ((b[0].toInt() and 0xff) shl 24) or ((b[1].toInt() and 0xff) shl 16) or ((b[2].toInt() and 0xff) shl 8) or (b[3].toInt() and 0xff)
            sessions[keyOf(l.peerId, wid)]?.onFrame(b)
        }
        Hub.listeners.add(object : Hub.Listener {
            override fun onPeersChanged() {
                Ui.post {
                    for (s in sessions.values) if (s.link.isClosed || Hub.link(s.link.peerId) == null) s.close(false, "${s.label} went back to ${s.link.peerName}")
                    for (o in offers.values) if (o.link.isClosed || Hub.link(o.link.peerId) == null) dropOffer(o)
                }
            }
        })
    }

    // ---- the 15-second offer ------------------------------------------------------------------

    /** Another device wants to hand over a window ("offer"). */
    fun offered(c: Context, link: PeerLink, a: JSONObject): Remote.Result {
        start(c)
        if (!Perms.canOverlay(app)) {
            Ui.post { Perms.openOverlay(app) }
            return Remote.Result(Remote.UNAVAILABLE, "${Prefs.deviceName} needs 'Display over other apps' turned on for UniCosystem first")
        }
        val icon = a.optString("icon").takeIf { it.isNotEmpty() }?.let {
            try { val b = Base64.decode(it, Base64.NO_WRAP); BitmapFactory.decodeByteArray(b, 0, b.size) } catch (_: Throwable) { null }
        }
        val ms = a.optLong("ms", AppWindows.PICKUP_MS).coerceIn(3000, 60_000)
        val o = Offer(link, a.optInt("wid"), a.optString("label", "App").take(60), a.optInt("w", 720).coerceIn(64, 4096),
            a.optInt("h", 1280).coerceIn(64, 4096), System.currentTimeMillis() + ms - 400, icon)
        offers.remove(o.key)?.let { dropOffer(it) }
        offers[o.key] = o
        Ui.post { showOffer(o) }
        return Remote.Result(Remote.OK, "Waiting on ${Prefs.deviceName}")
    }

    private fun showOffer(o: Offer) {
        val card = GlassPanel(app).apply { cornerDp = 26f; density = 2f; pressable = true }
        val row = app.hbox()
        row.setPadding(12.dpi, 10.dpi, 10.dpi, 10.dpi)
        if (o.icon != null) row.add(ImageView(app).apply { setImageBitmap(o.icon) }, w = 40.dpi, h = 40.dpi, right = 10)
        val col = LinearLayout(app).apply { orientation = LinearLayout.VERTICAL }
        col.addView(app.label("${o.label} from ${o.link.peerName}", 14f, Theme.TEXT, Theme.medium).also { it.maxLines = 1; it.ellipsize = android.text.TextUtils.TruncateAt.END })
        val t = app.label("Tap to open it here", 12f, Theme.TEXT2)
        col.addView(t)
        row.add(col, w = 0, weight = 1f, right = 8)
        row.add(GlassButton(app, "Open", primary = true) { accept(o.link.peerId, o.wid) }, w = 84.dpi)
        card.addView(row, FrameLayout.LayoutParams(-1, -2))
        card.setOnClickListener { accept(o.link.peerId, o.wid) }
        val b = (app.getSystemService(Context.WINDOW_SERVICE) as WindowManager).currentWindowMetrics.bounds
        val lp = WindowManager.LayoutParams((minOf(b.width(), b.height()) * 0.92f).toInt().coerceAtMost(460.dpi), -2,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        lp.y = 36.dpi
        try {
            wm?.addView(card, lp)
            o.view = card; o.text = t
            card.alpha = 0f; card.translationY = -40f.dp
            card.animate().alpha(1f).translationY(0f).setDuration(260).start()
        } catch (t2: Throwable) { Diag.err("windows", "offer card", t2) }
        // also a heads-up notification: it works with the screen locked, where overlays don't show
        val i = Intent(app, WinPickupActivity::class.java).putExtra("peer", o.link.peerId).putExtra("wid", o.wid)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        val pi = PendingIntent.getActivity(app, 7300 + (o.wid and 0xff), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        Notif.notify(app, notifId(o), Notif.builder(app, Notif.CH_ALERT).setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentTitle("${o.label} from ${o.link.peerName}").setContentText("Tap within 15 seconds to open it here")
            .setContentIntent(pi).setAutoCancel(true).setUsesChronometer(true).setChronometerCountDown(true).setWhen(o.until).setShowWhen(true)
            .setTimeoutAfter((o.until - System.currentTimeMillis()).coerceAtLeast(1000)).build())
        tick(o)
    }

    private fun notifId(o: Offer) = Notif.ID_ALERT_BASE + 600 + (o.wid and 0x3f)

    private fun tick(o: Offer) {
        if (offers[o.key] !== o) return
        val left = ((o.until - System.currentTimeMillis()) / 1000).toInt()
        if (left <= 0) { dropOffer(o); return }
        o.text?.text = "Tap to open it here · $left s"
        Ui.postDelayed(250) { tick(o) }
    }

    private fun dropOffer(o: Offer) {
        offers.remove(o.key, o)
        Notif.cancel(app, notifId(o))
        val v = o.view ?: return
        o.view = null
        v.animate().alpha(0f).translationY(-30f.dp).setDuration(180).withEndAction { try { wm?.removeView(v) } catch (_: Throwable) {} }.start()
    }

    /** Takes the window: it opens here and the other device starts streaming it. */
    fun accept(peerId: String, wid: Int) {
        val o = offers[keyOf(peerId, wid)]
        if (o == null) { toast("It's no longer waiting"); return }
        dropOffer(o)
        if (!Perms.canOverlay(app)) { Perms.openOverlay(app); toast("Allow 'Display over other apps', then send it again"); return }
        // the session exists before the answer, so the first frames (sent right after) aren't lost
        val s = Session(o.link, o.wid, o.label, o.w, o.h)
        sessions[s.key] = s
        s.open()
        Remote.request(o.link, "app_window", "accept", JSONObject().put("wid", wid)) { r ->
            if (!r.ok) s.close(false, r.message.ifEmpty { "${o.link.peerName} took it back" })
            else s.onCfg(r.data.optInt("w", o.w), r.data.optInt("h", o.h), 60)
        }
        changed()
    }

    /** Opens one of [link]'s apps here as a window (it keeps running over there). */
    fun pull(c: Context, link: PeerLink, pkg: String, label: String, say: (String) -> Unit) {
        start(c)
        if (!Perms.canOverlay(app)) { Perms.openOverlay(app); say("Allow 'Display over other apps' first"); return }
        say("Opening $label from ${link.peerName}…")
        Remote.request(link, "app_window", "pull", JSONObject().put("pkg", pkg), timeoutMs = 50_000) { r ->
            if (!r.ok) { say(r.message); return@request }
            val s = Session(link, r.data.optInt("wid"), r.data.optString("label", label), r.data.optInt("w", 720), r.data.optInt("h", 1280))
            sessions[s.key] = s
            s.open()
            changed()
        }
    }

    /**
     * Asks [link] (the device that shared [url]) to play it there and show it here in a window.
     * [fallback] runs when it can't (no Shizuku there, an older version, said no…).
     */
    fun pullUrl(c: Context, link: PeerLink, url: String, pkg: String, landscape: Boolean, say: (String) -> Unit, fallback: () -> Unit) {
        start(c)
        if (!Perms.canOverlay(app)) { say("Allow 'Display over other apps' to show it from ${link.peerName}. Opened it here instead"); fallback(); return }
        Remote.request(link, "app_window", "pull_url", JSONObject().put("url", url).put("pkg", pkg).put("landscape", landscape), timeoutMs = 50_000) { r ->
            if (!r.ok) { say("${r.message.ifEmpty { "${link.peerName} can't play it" }}. Opened it here instead"); fallback(); return@request }
            val s = Session(link, r.data.optInt("wid"), r.data.optString("label", "Link"), r.data.optInt("w", 1280), r.data.optInt("h", 720))
            sessions[s.key] = s
            s.open()
            say("Playing on ${link.peerName}, shown here")
            changed()
        }
    }

    /** Events from the device the app runs on. */
    fun onEvent(c: Context, link: PeerLink, kind: String, d: JSONObject) {
        start(c)
        val k = keyOf(link.peerId, d.optInt("wid"))
        when (kind) {
            "win_cancel" -> offers[k]?.let { Ui.post { dropOffer(it) } }
            "win_closed" -> sessions[k]?.let { s -> Ui.post { s.close(false, "${s.label} went back to ${link.peerName}") } }
        }
    }

    fun sendText(key: String, text: String) { sessions[key]?.sendText(text) }
    fun sendKey(key: String, code: Int) { sessions[key]?.sendKey(code) }
    fun label(key: String): String? = sessions[key]?.label

    // ---- one window shown here ------------------------------------------------------------------

    private class Frame(val flags: Int, val pts: Long, val data: ByteArray) {
        val key: Boolean get() = flags and (ScreenCaptureService.FLAG_KEY or ScreenCaptureService.FLAG_CONFIG) != 0
    }

    class Session(val link: PeerLink, val wid: Int, val label: String, w: Int, h: Int) {
        val key = "${link.peerId}:$wid"
        private var rw = w
        private var rh = h
        private var fps = 60
        var window: ViewerWindow? = null
        private var lp: WindowManager.LayoutParams? = null
        private var surface: Surface? = null
        private val queue = LinkedBlockingQueue<Frame>(48)
        @Volatile private var codec: MediaCodec? = null
        @Volatile private var decoding = false
        @Volatile private var gen = 0
        @Volatile private var needKey = true
        private var lastKeyReq = 0L
        private var plainOnly = false
        @Volatile private var frames = 0
        @Volatile private var dropped = 0
        @Volatile private var closed = false

        fun open() {
            val v = ViewerWindow(app, "$label · ${link.peerName}", true,
                listOf(Icon.BACK to NAV_BACK, Icon.KEYBOARD to NAV_TYPE, Icon.SCREEN to NAV_ROTATE, Icon.PHONE to NAV_SEND_BACK), showFiles = false)
            v.setRemoteSize(rw, rh)
            v.setStatus("Opening…")
            v.listener = object : ViewerWindow.Listener {
                override fun onSurface(st: SurfaceTexture) { surface?.release(); surface = Surface(st); restartDecoder() }
                override fun onSurfaceGone() { stopDecoder(); surface?.release(); surface = null }
                override fun onTouch(ev: MotionEvent, w: Int, h: Int) = sendTouch(ev, w, h)
                override fun onNav(which: Int) {
                    when (which) {
                        NAV_BACK -> sendKey(KeyEvent.KEYCODE_BACK)
                        NAV_TYPE -> app.startActivity(Intent(app, WinTypeActivity::class.java).putExtra("key", key).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        NAV_SEND_BACK -> close(true, "Sent ${label} back to ${link.peerName}")
                        NAV_ROTATE -> input(4)
                    }
                }
                override fun onFiles() {}
                override fun onClose() { close(true, "${label} went back to ${link.peerName}") }
                override fun onMove(dx: Int, dy: Int) {
                    val p = lp ?: return
                    val s = screen()
                    p.x = (p.x + dx).coerceIn(-p.width / 2, s[0] - p.width / 2)
                    p.y = (p.y + dy).coerceIn(0, s[1] - 60)
                    try { wm?.updateViewLayout(window, p) } catch (_: Throwable) {}
                }
                override fun onResize(newWidth: Int) {
                    val p = lp ?: return
                    val s = screen()
                    p.width = newWidth.coerceIn(200.dp.toInt().coerceAtMost(s[0]), s[0])
                    val chrome = window?.chromeHeight() ?: 0
                    val maxW = ((s[1] - 40 - chrome) * rw.toFloat() / rh).toInt() + (window?.sidePadding() ?: 0)
                    if (p.width > maxW) p.width = maxW.coerceAtLeast(200.dpi)
                    try { wm?.updateViewLayout(window, p) } catch (_: Throwable) {}
                }
                override fun onFitWidth() {
                    val p = lp ?: return
                    val s = screen()
                    val chrome = window?.chromeHeight() ?: 0
                    val w = minOf(s[0], ((s[1] - 48.dpi - chrome) * rw.toFloat() / rh).toInt() + (window?.sidePadding() ?: 0))
                    p.width = w; p.x = (s[0] - w) / 2; p.y = 24.dpi
                    try { wm?.updateViewLayout(window, p) } catch (_: Throwable) {}
                }
                override fun onSnap() {
                    val p = lp ?: return
                    val s = screen()
                    p.x = if (p.x + p.width / 2 < s[0] / 2) s[0] - p.width - 12 else 12
                    try { wm?.updateViewLayout(window, p) } catch (_: Throwable) {}
                }
                override fun onTile() {}
                override fun onFocus() {}
            }
            val s = screen()
            val chrome = 120.dpi
            val width = minOf((minOf(s[0], s[1]) * 0.7f).toInt(), ((s[1] * 0.82f - chrome) * rw / rh).toInt() + 16.dpi).coerceAtLeast(220.dpi)
            val p = WindowManager.LayoutParams(width, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT)
            p.gravity = Gravity.TOP or Gravity.START
            val n = sessions.values.count { it.window != null }
            p.x = ((s[0] - width) / 2 + n * 30).coerceIn(0, (s[0] - width).coerceAtLeast(0))
            p.y = (s[1] * 0.06f).toInt() + n * 40
            try {
                wm?.addView(v, p)
                window = v; lp = p
            } catch (t: Throwable) {
                Diag.err("windows", "viewer addView", t)
                close(true, "Couldn't show the window")
            }
            Ui.postDelayed(1000) { stats() }
        }

        private fun screen(): IntArray {
            val b = wm!!.currentWindowMetrics.bounds
            return intArrayOf(b.width(), b.height())
        }

        private fun stats() {
            if (closed) return
            window?.setStats(frames, dropped)
            frames = 0; dropped = 0
            Ui.postDelayed(1000) { stats() }
        }

        fun onCfg(w: Int, h: Int, f: Int) {
            if (closed || w <= 0 || h <= 0) return
            val changed = w != rw || h != rh || codec == null
            rw = w; rh = h; fps = f
            window?.setRemoteSize(w, h)
            if (changed) restartDecoder()
        }

        fun onFrame(b: ByteArray) {
            if (closed) return
            val flags = b[4].toInt() and 0xff
            val pts = java.nio.ByteBuffer.wrap(b, 5, 8).long
            val f = Frame(flags, pts, b.copyOfRange(13, b.size))
            frames++
            if (f.key) {
                if (needKey || queue.size >= 6) { dropped += queue.count { !it.key }; queue.removeIf { !it.key } }
                needKey = false
                if (!queue.offer(f)) { queue.clear(); queue.offer(f) }
                return
            }
            if (needKey) { dropped++; requestKey(); return }
            if (queue.size >= 6 || !queue.offer(f)) { dropped++; needKey = true; requestKey() }
        }

        private fun input(kind: Int, body: PacketWriter.() -> Unit = {}) {
            try { link.send(Msg.WIN_INPUT, PacketWriter().int(wid).byte(kind).apply(body).build()) } catch (_: Throwable) {}
        }

        private fun requestKey() {
            val now = System.currentTimeMillis()
            if (now - lastKeyReq < 300) return
            lastKeyReq = now
            input(3)
        }

        private fun sendTouch(ev: MotionEvent, w: Int, h: Int) {
            if (w <= 0 || h <= 0) return
            val n = ev.pointerCount.coerceAtMost(10)
            input(0) {
                int(ev.action).byte(n)
                for (i in 0 until n) byte(ev.getPointerId(i)).float((ev.getX(i) / w).coerceIn(0f, 1f)).float((ev.getY(i) / h).coerceIn(0f, 1f))
            }
        }

        fun sendKey(code: Int) = input(1) { int(code) }
        fun sendText(text: String) { if (text.isNotEmpty()) input(2) { str(text) } }

        fun close(notify: Boolean, msg: String?) {
            if (closed) return
            closed = true
            if (notify) Remote.request(link, "app_window", "back", JSONObject().put("wid", wid)) {}
            sessions.remove(key, this)
            stopDecoder()
            window?.let { try { wm?.removeView(it) } catch (_: Throwable) {} }
            window = null
            surface?.release(); surface = null
            queue.clear()
            if (msg != null) toast(msg)
            changed()
        }

        // ---- decoding (same approach as screen sharing) --------------------------------------

        private fun restartDecoder() {
            stopDecoder()
            val s = surface ?: return
            if (rw <= 0 || rh <= 0) return
            for (lowLatency in if (plainOnly) booleanArrayOf(false) else booleanArrayOf(true, false)) {
                var c: MediaCodec? = null
                try {
                    val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, rw, rh)
                    if (lowLatency) {
                        fmt.setInteger(MediaFormat.KEY_PRIORITY, 0)
                        fmt.setInteger("low-latency", 1)
                        fmt.setInteger(MediaFormat.KEY_OPERATING_RATE, fps.coerceIn(15, 120))
                    }
                    val name = MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, rw, rh))
                    c = if (name != null) MediaCodec.createByCodecName(name) else MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                    c.configure(fmt, s, null, 0)
                    c.start()
                    codec = c
                    decoding = true
                    val g = ++gen
                    needKey = true
                    queue.clear()
                    Thread({ inputLoop(c, g) }, "uni-win-in").start()
                    Thread({ outputLoop(c, g) }, "uni-win-out").also { it.priority = Thread.MAX_PRIORITY }.start()
                    requestKey()
                    if (!lowLatency) plainOnly = true
                    return
                } catch (t: Throwable) {
                    try { c?.release() } catch (_: Throwable) {}
                    Diag.err("windows", "decoder (lowLatency=$lowLatency) ${rw}x$rh", t)
                }
            }
            window?.setStatus("This device can't show that window")
        }

        private fun stopDecoder() {
            decoding = false
            gen++
            val c = codec
            codec = null
            try { c?.stop() } catch (_: Throwable) {}
            try { c?.release() } catch (_: Throwable) {}
        }

        private fun inputLoop(c: MediaCodec, g: Int) {
            try {
                while (decoding && g == gen) {
                    val f = queue.poll(50, TimeUnit.MILLISECONDS) ?: continue
                    var idx = -1
                    var tries = 0
                    while (decoding && g == gen && idx < 0 && tries < 20) { idx = c.dequeueInputBuffer(5_000); tries++ }
                    if (idx < 0) continue
                    val buf = c.getInputBuffer(idx) ?: continue
                    buf.clear()
                    if (f.data.size > buf.capacity()) { c.queueInputBuffer(idx, 0, 0, f.pts, 0); needKey = true; requestKey(); continue }
                    buf.put(f.data)
                    var cf = 0
                    if (f.flags and ScreenCaptureService.FLAG_CONFIG != 0) cf = cf or MediaCodec.BUFFER_FLAG_CODEC_CONFIG
                    if (f.flags and ScreenCaptureService.FLAG_KEY != 0) cf = cf or MediaCodec.BUFFER_FLAG_KEY_FRAME
                    c.queueInputBuffer(idx, 0, f.data.size, f.pts, cf)
                }
            } catch (t: Throwable) {
                if (decoding && g == gen) Diag.err("windows", "decode in", t)
            }
        }

        private fun outputLoop(c: MediaCodec, g: Int) {
            val info = MediaCodec.BufferInfo()
            var first = true
            try {
                while (decoding && g == gen) {
                    val idx = c.dequeueOutputBuffer(info, 8_000)
                    if (idx >= 0) {
                        c.releaseOutputBuffer(idx, true)
                        if (first) { first = false; window?.setStatus(null) }
                    }
                }
            } catch (t: Throwable) {
                if (decoding && g == gen) {
                    Diag.err("windows", "decode out", t)
                    Ui.post { if (g == gen && !plainOnly) { plainOnly = true; restartDecoder() } }
                }
            }
        }
    }
}

/** Opens a window from the "Open it here" notification (works from the lock screen too). */
class WinPickupActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        WinViewer.start(this)
        val peer = intent?.getStringExtra("peer") ?: ""
        val wid = intent?.getIntExtra("wid", 0) ?: 0
        WinViewer.accept(peer, wid)
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}

/**
 * Typing into a window from another device. Overlay windows can't hold the keyboard, so this small
 * panel does: each letter goes over as you type (or a whole line with "Type as I go" off).
 */
class WinTypeActivity : Activity() {
    private var key = ""

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        key = intent?.getStringExtra("key") ?: ""
        val name = WinViewer.label(key)
        if (name == null) { finish(); return }
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val root = FrameLayout(this)
        root.setOnClickListener { finish() }
        val card = GlassPanel(this).apply { cornerDp = 26f; density = 2f }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16.dpi, 14.dpi, 16.dpi, 14.dpi) }
        col.add(label("Type into $name", 14f, Theme.TEXT, Theme.medium), bottom = 10)
        val live = Prefs.bool("kb_live", true)
        val f = GlassField(this, if (live) "Letters go over as you type" else "Type, then Send", inputType = InputType.TYPE_CLASS_TEXT)
        col.add(f, h = 50.dpi, bottom = 10)
        var prev = ""
        var muted = false
        f.edit.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) {
                if (muted || !live) return
                val now = e?.toString() ?: ""
                var same = 0
                while (same < prev.length && same < now.length && prev[same] == now[same]) same++
                repeat(prev.length - same) { WinViewer.sendKey(key, KeyEvent.KEYCODE_DEL) }
                val added = now.substring(same)
                if (added.isNotEmpty()) {
                    if (added.endsWith("\n")) {
                        if (added.length > 1) WinViewer.sendText(key, added.dropLast(1))
                        WinViewer.sendKey(key, KeyEvent.KEYCODE_ENTER)
                        muted = true; f.edit.setText(""); muted = false; prev = ""; return
                    }
                    WinViewer.sendText(key, added)
                }
                prev = now
            }
        })
        fun sendLine() {
            if (live) { WinViewer.sendKey(key, KeyEvent.KEYCODE_ENTER); muted = true; f.edit.setText(""); muted = false; prev = ""; return }
            val t = f.edit.text.toString()
            if (t.isNotEmpty()) WinViewer.sendText(key, t)
            muted = true; f.edit.setText(""); muted = false; prev = ""
        }
        f.edit.setOnEditorActionListener { _, _, _ -> sendLine(); true }
        val row = hbox()
        row.add(GlassButton(this, if (live) "Enter" else "Send", primary = true) { sendLine() }, w = 0, weight = 1.4f, right = 6)
        row.add(GlassButton(this, "⌫") { WinViewer.sendKey(key, KeyEvent.KEYCODE_DEL) }, w = 0, weight = 1f, right = 6)
        row.add(GlassButton(this, "Done") { finish() }, w = 0, weight = 1f)
        col.add(row)
        card.addView(col, FrameLayout.LayoutParams(-1, -2))
        card.setOnClickListener { }
        root.addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).also { it.setMargins(10.dpi, 0, 10.dpi, 10.dpi) })
        setContentView(root)
        f.edit.requestFocus()
        f.edit.postDelayed({ (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(f.edit, 0) }, 150)
    }
}
