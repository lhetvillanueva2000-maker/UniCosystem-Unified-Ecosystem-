package com.unicosystem.app.feature.screen

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.net.wifi.WifiManager
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.WindowManager
import android.widget.Toast
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.Msg
import com.unicosystem.app.core.net.PacketReader
import com.unicosystem.app.core.net.PacketWriter
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.feature.files.RemoteBrowserActivity
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Viewer side of screen sharing. Every device you watch gets its own [Session]: a floating window
 * you can drag, resize, snap and tile, with its own decoder. Touches travel back to the host.
 *
 * Decoder safety (v2): before decoding, the size is checked with MediaCodecList. If this device's
 * H.264 decoder can't take it (tall phone screens on some tablets) the picture is shrunk in 10 %
 * steps until it fits and the host is asked (SCREEN_LIMIT) to send that size. A watchdog also
 * catches decoders that accept the size but never output a frame.
 */
object ScreenViewer {
    private class Frame(val flags: Int, val pts: Long, val data: ByteArray) {
        val key: Boolean get() = flags and (ScreenCaptureService.FLAG_KEY or ScreenCaptureService.FLAG_CONFIG) != 0
    }

    private const val BACKLOG_LIMIT = 6

    private lateinit var app: Context
    private var started = false
    private val sessions = ConcurrentHashMap<String, Session>()
    /** The viewer window currently in front (when several devices are open at once). */
    @Volatile private var topPeer: String? = null
    private var wm: WindowManager? = null
    private var wifiLock: WifiManager.WifiLock? = null

    val active: Boolean get() = sessions.values.any { it.window != null }
    val activePeerId: String? get() = ScreenState.viewingPeer
    fun sessionCount(): Int = sessions.size

    fun start(ctx: Context) {
        if (started) return
        started = true
        app = ctx.applicationContext
        Hub.on(Msg.SCREEN_CFG) { l, b -> sessions[l.peerId]?.onCfg(b) }
        Hub.on(Msg.SCREEN_FRAME) { l, b -> sessions[l.peerId]?.onFrame(b) }
        Hub.on(Msg.SCREEN_STOP) { l, _ -> sessions[l.peerId]?.let { s -> Ui.post { s.close(false) } } }
        Hub.on(Msg.SCREEN_DENY) { l, _ ->
            val s = sessions[l.peerId]
            if (s != null && s.waiting) {
                Ui.post {
                    s.close(false)
                    Toast.makeText(app, "${l.peerName} declined or can't share right now", Toast.LENGTH_LONG).show()
                }
            }
        }
        Hub.listeners.add(object : Hub.Listener {
            override fun onPeersChanged() {
                for (s in sessions.values) if (s.link.isClosed || Hub.link(s.link.peerId) == null) s.close(false)
            }
        })
    }

    /** Ask [link] to share its screen. Returns false when the overlay permission is missing. */
    fun request(link: PeerLink): Boolean {
        if (!Perms.canOverlay(app)) { Perms.openOverlay(app); return false }
        sessions[link.peerId]?.close(true)
        val s = Session(link)
        sessions[link.peerId] = s
        s.control = Prefs.bool("scr_control", true)
        link.send(
            Msg.SCREEN_REQ,
            PacketWriter().int(Prefs.int("scr_fps", 60)).int(Prefs.int("scr_short", 1080)).int(Prefs.int("scr_mbps", 16)).bool(s.control).build()
        )
        Toast.makeText(app, "Waiting for ${link.peerName}…", Toast.LENGTH_SHORT).show()
        Ui.postDelayed(45_000) { if (s.waiting && sessions[link.peerId] === s) s.close(true) }
        return true
    }

    /** Close every viewer window. */
    fun stop() { for (s in sessions.values) s.close(true) }
    fun stop(peerId: String) { sessions[peerId]?.close(true) }

    private fun holdWifi(on: Boolean) {
        try {
            if (on && wifiLock == null) {
                val w = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
                @Suppress("DEPRECATION")
                val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
                wifiLock = w.createWifiLock(mode, "uni:viewer").also { it.setReferenceCounted(false); it.acquire() }
            } else if (!on) {
                wifiLock?.release(); wifiLock = null
            }
        } catch (_: Throwable) {}
    }

    // ---- window arrangement -------------------------------------------------------------------

    private fun screen(): IntArray {
        val b = (app.getSystemService(Context.WINDOW_SERVICE) as WindowManager).currentWindowMetrics.bounds
        return intArrayOf(b.width(), b.height())
    }

    /** Lays every open window out in a grid that fills the screen. */
    fun tileAll() {
        val list = sessions.values.filter { it.window != null }
        if (list.isEmpty()) return
        val s = screen()
        val landscape = s[0] > s[1]
        val n = list.size
        val cols = if (n == 1) 1 else if (landscape) minOf(n, 3) else if (n <= 2) 1 else 2
        val rows = (n + cols - 1) / cols
        val margin = 8f.dp.toInt()
        val top = 28f.dp.toInt()
        val cellW = (s[0] - margin * (cols + 1)) / cols
        val cellH = (s[1] - top - margin * (rows + 1)) / rows
        list.forEachIndexed { i, ses ->
            val c = i % cols
            val r = i / cols
            val w = ses.widthForHeight(cellH).coerceAtMost(cellW)
            ses.place(margin + c * (cellW + margin) + (cellW - w) / 2, top + margin + r * (cellH + margin), w)
        }
    }

    // ---- one session per watched device ---------------------------------------------------------

    class Session(val link: PeerLink) {
        @Volatile var waiting = true
        var control = false
        var window: ViewerWindow? = null
        private var lp: WindowManager.LayoutParams? = null

        private var remoteW = 0
        private var remoteH = 0
        private var remoteFps = 60
        /** Size the decoder was set up for (may be smaller than the stream while a limit is pending). */
        private var decW = 0
        private var decH = 0
        private var limitSentW = 0
        private var limitSentH = 0
        private var limitSentAt = 0L
        private var plainOnly = Prefs.bool("scr_compat", false)

        private val queue = LinkedBlockingQueue<Frame>(48)
        @Volatile private var codec: MediaCodec? = null
        @Volatile private var decoding = false
        @Volatile private var decGen = 0
        private var surface: Surface? = null
        private var lastKeyReq = 0L
        @Volatile private var needKey = true

        // stats for feedback / watchdog
        @Volatile private var received = 0
        @Volatile private var dropped = 0
        @Volatile private var rendered = 0
        @Volatile private var fed = 0
        @Volatile private var decoderStartedAt = 0L
        @Volatile private var lastRenderAt = 0L
        private var snapIndex = 0

        // ---- protocol ------------------------------------------------------------------------

        fun onCfg(b: ByteArray) {
            val r = PacketReader(b)
            val w = r.int(); val h = r.int(); val fps = r.int(); r.int()
            val ctl = r.bool()
            Ui.post {
                val first = window == null
                remoteW = w; remoteH = h; remoteFps = fps; control = ctl
                waiting = false
                ScreenState.viewingPeer = link.peerId
                if (first) openWindow() else window?.setRemoteSize(w, h)
                restartDecoder()
            }
        }

        fun onFrame(b: ByteArray) {
            if (b.size < 10) return
            val flags = b[0].toInt()
            val pts = ByteBuffer.wrap(b, 1, 8).long
            val f = Frame(flags, pts, b.copyOfRange(9, b.size))
            received++
            if (f.key) {
                // A clean start point: anything older is no longer worth decoding.
                if (needKey || queue.size >= BACKLOG_LIMIT) { dropped += queue.count { !it.key }; queue.removeIf { !it.key } }
                needKey = false
                if (!queue.offer(f)) { queue.clear(); queue.offer(f) }
                return
            }
            if (needKey) { dropped++; return }
            // Backlog governor: the decoder is behind, drop and ask for a fresh keyframe.
            if (queue.size >= BACKLOG_LIMIT || !queue.offer(f)) {
                dropped++
                needKey = true
                requestKey()
            }
        }

        private fun requestKey() {
            val now = System.currentTimeMillis()
            if (now - lastKeyReq < 300) return
            lastKeyReq = now
            link.send(Msg.SCREEN_KEYREQ)
        }

        // ---- window --------------------------------------------------------------------------

        private fun openWindow() {
            val w = ViewerWindow(app, link.peerName, control)
            w.setRemoteSize(remoteW, remoteH)
            w.listener = object : ViewerWindow.Listener {
                override fun onSurface(st: SurfaceTexture) { surface?.release(); surface = Surface(st); restartDecoder() }
                override fun onSurfaceGone() { stopDecoder(); surface?.release(); surface = null }
                override fun onTouch(ev: MotionEvent, w: Int, h: Int) = sendTouch(ev, w, h)
                override fun onNav(which: Int) { link.send(Msg.INPUT, PacketWriter().byte(InputInjector.KIND_NAV).byte(which).build()) }
                override fun onFiles() {
                    ScreenState.viewingPeer = link.peerId
                    app.startActivity(Intent(app, RemoteBrowserActivity::class.java).putExtra("peer", link.peerId).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                override fun onClose() { close(true) }
                override fun onMove(dx: Int, dy: Int) { moveBy(dx, dy) }
                override fun onResize(newWidth: Int) { resize(newWidth) }
                override fun onFitWidth() { fitWidth() }
                override fun onSnap() { snapCycle() }
                override fun onTile() { tileAll() }
                override fun onFocus() { ScreenState.viewingPeer = link.peerId }
                override fun onRaise() { ScreenState.viewingPeer = link.peerId; raise() }
            }
            val s = screen()
            val width = (s[0] * Prefs.int("scr_win_pct", 40) / 100f).toInt().coerceIn(260.dp.toInt().coerceAtMost(s[0]), s[0])
            val p = WindowManager.LayoutParams(
                width, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            )
            p.gravity = Gravity.TOP or Gravity.START
            val n = sessions.values.count { it.window != null }
            p.x = (s[0] - width - 24 - n * 36).coerceAtLeast(0)
            p.y = (s[1] * 0.12f).toInt() + n * 48
            val manager = wm ?: (app.getSystemService(Context.WINDOW_SERVICE) as WindowManager).also { wm = it }
            try {
                manager.addView(w, p)
                window = w; lp = p
                topPeer = link.peerId
                holdWifi(true)
                updateTileButtons()
            } catch (t: Throwable) {
                Diag.err("viewer", "addView", t)
                close(true)
            }
        }

        fun widthForHeight(h: Int): Int {
            if (remoteW <= 0 || remoteH <= 0) return h / 2
            val chrome = window?.chromeHeight() ?: 0
            return (((h - chrome).coerceAtLeast(80)) * remoteW.toFloat() / remoteH).toInt() + (window?.sidePadding() ?: 0)
        }

        fun place(x: Int, y: Int, width: Int) {
            val p = lp ?: return
            p.x = x; p.y = y; p.width = width
            try { wm?.updateViewLayout(window, p) } catch (_: Throwable) {}
        }

        private fun moveBy(dx: Int, dy: Int) {
            val p = lp ?: return
            val s = screen()
            p.x = (p.x + dx).coerceIn(-p.width / 2, s[0] - p.width / 2)
            p.y = (p.y + dy).coerceIn(0, s[1] - 60)
            try { wm?.updateViewLayout(window, p) } catch (_: Throwable) {}
        }

        private fun resize(newWidth: Int) {
            val p = lp ?: return
            val s = screen()
            p.width = newWidth.coerceIn(220.dp.toInt().coerceAtMost(s[0]), s[0])
            // never let the window grow taller than the screen
            val maxW = widthForHeight(s[1] - 40)
            if (p.width > maxW) p.width = maxW
            try { wm?.updateViewLayout(window, p) } catch (_: Throwable) {}
            Prefs.set("scr_win_pct", (p.width * 100 / s[0]).coerceIn(15, 100))
        }

        /** Full screen width, or as wide as fits the height in landscape. */
        fun fitWidth() {
            val s = screen()
            val w = minOf(s[0], widthForHeight(s[1] - 32f.dp.toInt()))
            place((s[0] - w) / 2, 24f.dp.toInt(), w)
        }

        /** Cycles: top-right, top-left, bottom-left, bottom-right, left half, right half. */
        fun snapCycle() {
            val s = screen()
            val m = 10f.dp.toInt()
            val small = (minOf(s[0], s[1]) * 0.45f).toInt().coerceAtMost(widthForHeight(s[1] / 2))
            val halfW = minOf(s[0] / 2 - m * 2, widthForHeight(s[1] - 48f.dp.toInt()))
            val h = window?.height ?: 0
            snapIndex = (snapIndex + 1) % 6
            when (snapIndex) {
                0 -> place(s[0] - small - m, 32f.dp.toInt(), small)
                1 -> place(m, 32f.dp.toInt(), small)
                2 -> place(m, (s[1] - h - m * 4).coerceAtLeast(32), small)
                3 -> place(s[0] - small - m, (s[1] - h - m * 4).coerceAtLeast(32), small)
                4 -> place(m, 32f.dp.toInt(), halfW)
                else -> place(s[0] - halfW - m, 32f.dp.toInt(), halfW)
            }
        }

        /** Brings this window in front of the others. Only needed with 2+ viewer windows. */
        private fun raise() {
            val w = window ?: return
            val p = lp ?: return
            if (topPeer == link.peerId || sessions.values.count { it.window != null } < 2) { topPeer = link.peerId; return }
            w.keepSurface = true
            try {
                wm?.removeViewImmediate(w); wm?.addView(w, p)
                topPeer = link.peerId
            } catch (_: Throwable) {
                w.keepSurface = false
            }
        }

        fun close(notify: Boolean) {
            if (notify) link.send(Msg.SCREEN_CLOSE)
            if (sessions[link.peerId] === this) sessions.remove(link.peerId)
            stopDecoder()
            window?.let { try { wm?.removeView(it) } catch (_: Throwable) {} }
            window = null
            surface?.release(); surface = null
            if (ScreenState.viewingPeer == link.peerId) ScreenState.viewingPeer = sessions.keys.firstOrNull()
            waiting = false
            queue.clear()
            if (sessions.isEmpty()) holdWifi(false)
            updateTileButtons()
        }

        // ---- touch ---------------------------------------------------------------------------

        private fun sendTouch(ev: MotionEvent, w: Int, h: Int) {
            if (!control || w <= 0 || h <= 0) return
            val n = ev.pointerCount.coerceAtMost(10)
            val pw = PacketWriter().byte(InputInjector.KIND_TOUCH).int(ev.action).byte(n)
            for (i in 0 until n) {
                pw.byte(ev.getPointerId(i)).float((ev.getX(i) / w).coerceIn(0f, 1f)).float((ev.getY(i) / h).coerceIn(0f, 1f))
            }
            link.send(Msg.INPUT, pw.build())
        }

        // ---- decoding ------------------------------------------------------------------------

        /** Biggest size <= w x h (shrinking 10 % at a time, down to 30 %) this device can decode. */
        private fun decodableSize(w: Int, h: Int): IntArray? {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            var s = 1f
            while (s >= 0.3f) {
                val ww = if (s == 1f) w else (w * s).toInt() / 16 * 16
                val hh = if (s == 1f) h else (h * s).toInt() / 16 * 16
                if (ww >= 64 && hh >= 64) {
                    val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, ww, hh)
                    if (list.findDecoderForFormat(f) != null) return intArrayOf(ww, hh)
                }
                s *= 0.9f
            }
            return null
        }

        private fun askForSize(w: Int, h: Int) {
            val now = System.currentTimeMillis()
            if (w == limitSentW && h == limitSentH && now - limitSentAt < 4000) return
            limitSentW = w; limitSentH = h; limitSentAt = now
            Diag.log("viewer", "${link.peerName}: decoder can't show ${remoteW}x$remoteH, asking for ${w}x$h")
            link.send(Msg.SCREEN_LIMIT, PacketWriter().int(w).int(h).build())
            window?.setStatus("Adjusting size for this device…")
        }

        private fun shrinkAndAsk() {
            val w = ((if (decW > 0) decW else remoteW) * 0.9f).toInt() / 16 * 16
            val h = ((if (decH > 0) decH else remoteH) * 0.9f).toInt() / 16 * 16
            val fit = decodableSize(w, h)
            if (fit != null && fit[0] >= 64) askForSize(fit[0], fit[1])
            else window?.setStatus("This device can't decode that screen")
        }

        fun restartDecoder() {
            stopDecoder()
            val s = surface ?: return
            if (remoteW <= 0 || remoteH <= 0) return
            val fit = decodableSize(remoteW, remoteH)
            if (fit == null) { window?.setStatus("No video decoder for this size"); return }
            if (fit[0] != remoteW || fit[1] != remoteH) {
                askForSize(fit[0], fit[1])
                // If the host is too old to answer, try the real size anyway after a moment.
                val gen = decGen
                Ui.postDelayed(3500) { if (gen == decGen && codec == null && window != null) startCodec(s, remoteW, remoteH) }
                return
            }
            startCodec(s, remoteW, remoteH)
        }

        private fun startCodec(s: Surface, w: Int, h: Int) {
            for (lowLatency in if (plainOnly) booleanArrayOf(false) else booleanArrayOf(true, false)) {
                var c: MediaCodec? = null
                try {
                    val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h)
                    if (lowLatency) {
                        fmt.setInteger(MediaFormat.KEY_PRIORITY, 0)
                        fmt.setInteger("low-latency", 1)
                        fmt.setInteger(MediaFormat.KEY_OPERATING_RATE, if (remoteFps > 0) remoteFps else 60)
                    }
                    val name = MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h))
                    c = if (name != null) MediaCodec.createByCodecName(name) else MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                    c.configure(fmt, s, null, 0)
                    c.start()
                    codec = c
                    decW = w; decH = h
                    decoding = true
                    val gen = ++decGen
                    needKey = true
                    queue.clear()
                    fed = 0; rendered = 0
                    decoderStartedAt = System.currentTimeMillis()
                    lastRenderAt = 0L
                    Thread({ inputLoop(c, gen) }, "uni-dec-in").also { it.start() }
                    Thread({ outputLoop(c, gen) }, "uni-dec-out").also { it.priority = Thread.MAX_PRIORITY; it.start() }
                    requestKey()
                    scheduleTicks(gen)
                    window?.setStatus(null)
                    if (!lowLatency) plainOnly = true
                    return
                } catch (t: Throwable) {
                    try { c?.release() } catch (_: Throwable) {}
                    Diag.err("viewer", "decoder (lowLatency=$lowLatency) ${w}x$h", t)
                }
            }
            // Both configs failed at this size: shrink and ask the host for less.
            shrinkAndAsk()
        }

        /** Once a second: report to the host, and check the decoder is really producing frames. */
        private fun scheduleTicks(gen: Int) {
            Ui.postDelayed(1000) {
                if (gen != decGen || !decoding) return@postDelayed
                val now = System.currentTimeMillis()
                link.send(Msg.SCREEN_FEEDBACK, PacketWriter().int(received).int(dropped).int(queue.size).int(rendered).int(0).build())
                window?.setStats(received, dropped)
                received = 0; dropped = 0
                // Watchdog: frames are going in but nothing comes out -> the decoder failed silently.
                val stuck = fed >= 20 && lastRenderAt == 0L && now - decoderStartedAt > 2500
                val stalled = lastRenderAt > 0 && fed > 0 && now - lastRenderAt > 6000 && queue.size >= BACKLOG_LIMIT
                if (stuck || stalled) {
                    Diag.log("viewer", "${link.peerName}: decoder produced no picture (fed $fed), falling back")
                    if (!plainOnly) { plainOnly = true; restartDecoder() } else { stopDecoder(); shrinkAndAsk() }
                    return@postDelayed
                }
                rendered = 0
                scheduleTicks(gen)
            }
        }

        private fun stopDecoder() {
            decoding = false
            decGen++
            val c = codec
            codec = null
            try { c?.stop() } catch (_: Throwable) {}
            try { c?.release() } catch (_: Throwable) {}
        }

        private fun inputLoop(c: MediaCodec, gen: Int) {
            try {
                while (decoding && gen == decGen) {
                    val f = queue.poll(50, TimeUnit.MILLISECONDS) ?: continue
                    var idx = -1
                    var tries = 0
                    while (decoding && gen == decGen && idx < 0 && tries < 20) { idx = c.dequeueInputBuffer(5_000); tries++ }
                    if (idx < 0) continue
                    val buf = c.getInputBuffer(idx) ?: continue
                    buf.clear()
                    if (f.data.size > buf.capacity()) { c.queueInputBuffer(idx, 0, 0, f.pts, 0); needKey = true; requestKey(); continue }
                    buf.put(f.data)
                    var cf = 0
                    if (f.flags and ScreenCaptureService.FLAG_CONFIG != 0) cf = cf or MediaCodec.BUFFER_FLAG_CODEC_CONFIG
                    if (f.flags and ScreenCaptureService.FLAG_KEY != 0) cf = cf or MediaCodec.BUFFER_FLAG_KEY_FRAME
                    c.queueInputBuffer(idx, 0, f.data.size, f.pts, cf)
                    fed++
                }
            } catch (t: Throwable) {
                if (decoding && gen == decGen) Diag.err("viewer", "decode in", t)
            }
        }

        private fun outputLoop(c: MediaCodec, gen: Int) {
            val info = MediaCodec.BufferInfo()
            try {
                while (decoding && gen == decGen) {
                    val idx = c.dequeueOutputBuffer(info, 8_000)
                    if (idx >= 0) {
                        c.releaseOutputBuffer(idx, true)
                        rendered++
                        lastRenderAt = System.currentTimeMillis()
                    }
                }
            } catch (t: Throwable) {
                if (decoding && gen == decGen) {
                    Diag.err("viewer", "decode out", t)
                    Ui.post { if (gen == decGen) { if (!plainOnly) { plainOnly = true; restartDecoder() } else shrinkAndAsk() } }
                }
            }
        }
    }

    private fun updateTileButtons() {
        val many = sessions.values.count { it.window != null } > 1
        for (s in sessions.values) s.window?.setTileVisible(many)
    }
}
