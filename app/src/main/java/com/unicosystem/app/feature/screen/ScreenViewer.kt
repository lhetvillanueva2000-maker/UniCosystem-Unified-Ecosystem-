package com.unicosystem.app.feature.screen

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.Msg
import com.unicosystem.app.core.net.PacketReader
import com.unicosystem.app.core.net.PacketWriter
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.feature.files.RemoteBrowserActivity
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Viewer side of screen sharing: shows the other device's screen in a small floating window that
 * you can drag, resize and touch. Touches travel back to the host.
 */
object ScreenViewer {
    private class Frame(val flags: Int, val pts: Long, val data: ByteArray)

    private lateinit var app: Context
    private var started = false
    private var peer: PeerLink? = null
    private var window: ViewerWindow? = null
    private var wm: WindowManager? = null
    private var lp: WindowManager.LayoutParams? = null
    private var waiting = false

    private var remoteW = 0
    private var remoteH = 0
    private var remoteFps = 60
    private var control = false

    private val queue = LinkedBlockingQueue<Frame>(24)
    private var codec: MediaCodec? = null
    private var inputThread: Thread? = null
    private var outputThread: Thread? = null
    @Volatile private var decoding = false
    private var surface: Surface? = null
    private var lastKeyReq = 0L

    val active: Boolean get() = window != null
    val activePeerId: String? get() = peer?.peerId

    fun start(ctx: Context) {
        if (started) return
        started = true
        app = ctx.applicationContext
        Hub.on(Msg.SCREEN_CFG) { l, b -> onCfg(l, b) }
        Hub.on(Msg.SCREEN_FRAME) { l, b -> onFrame(l, b) }
        Hub.on(Msg.SCREEN_STOP) { l, _ -> if (peer?.peerId == l.peerId) Ui.post { close(false) } }
        Hub.on(Msg.SCREEN_DENY) { l, _ ->
            if (peer?.peerId == l.peerId && waiting) {
                waiting = false; peer = null
                Ui.post { Toast.makeText(app, "${l.peerName} declined or can't share right now", Toast.LENGTH_LONG).show() }
            }
        }
        Hub.listeners.add(object : Hub.Listener {
            override fun onPeersChanged() { val p = peer; if (p != null && (p.isClosed || !p.established)) close(false) }
        })
    }

    /** Ask [link] to share its screen. Returns false when the overlay permission is missing. */
    fun request(link: PeerLink): Boolean {
        if (!Perms.canOverlay(app)) { Perms.openOverlay(app); return false }
        if (active || waiting) close(true)
        peer = link
        waiting = true
        control = Prefs.bool("scr_control", true)
        link.send(
            Msg.SCREEN_REQ,
            PacketWriter().int(Prefs.int("scr_fps", 60)).int(Prefs.int("scr_short", 1080)).int(Prefs.int("scr_mbps", 16)).bool(control).build()
        )
        Toast.makeText(app, "Waiting for ${link.peerName}…", Toast.LENGTH_SHORT).show()
        return true
    }

    fun stop() { close(true) }

    // ---- session -----------------------------------------------------------------------------

    private fun onCfg(link: PeerLink, b: ByteArray) {
        if (peer?.peerId != link.peerId) return
        val r = PacketReader(b)
        val w = r.int(); val h = r.int(); val fps = r.int(); r.int()
        val ctl = r.bool()
        Ui.post {
            val first = window == null
            remoteW = w; remoteH = h; remoteFps = fps; control = ctl
            waiting = false
            ScreenState.viewingPeer = link.peerId
            if (first) openWindow(link) else window?.setRemoteSize(w, h)
            restartDecoder()
        }
    }

    private fun openWindow(link: PeerLink) {
        val w = ViewerWindow(app, link.peerName, control)
        w.setRemoteSize(remoteW, remoteH)
        w.listener = object : ViewerWindow.Listener {
            override fun onSurface(st: SurfaceTexture) { surface?.release(); surface = Surface(st); restartDecoder() }
            override fun onSurfaceGone() { stopDecoder(); surface?.release(); surface = null }
            override fun onTouch(ev: MotionEvent, w: Int, h: Int) = sendTouch(ev, w, h)
            override fun onNav(which: Int) { peer?.send(Msg.INPUT, PacketWriter().byte(InputInjector.KIND_NAV).byte(which).build()) }
            override fun onFiles() {
                app.startActivity(Intent(app, RemoteBrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            override fun onClose() { close(true) }
            override fun onMove(dx: Int, dy: Int) { moveWindow(dx, dy) }
            override fun onResize(newWidth: Int) { resizeWindow(newWidth) }
        }
        val dm = app.resources.displayMetrics
        val width = (dm.widthPixels * Prefs.int("scr_win_pct", 40) / 100f).toInt().coerceAtLeast(300)
        val p = WindowManager.LayoutParams(
            width, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        )
        p.gravity = Gravity.TOP or Gravity.START
        p.x = dm.widthPixels - width - 24
        p.y = (dm.heightPixels * 0.14f).toInt()
        wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        try {
            wm!!.addView(w, p)
            window = w; lp = p
        } catch (t: Throwable) {
            Diag.err("viewer", "addView", t)
            close(true)
        }
    }

    private fun moveWindow(dx: Int, dy: Int) {
        val p = lp ?: return
        p.x += dx; p.y += dy
        try { wm?.updateViewLayout(window, p) } catch (_: Throwable) {}
    }

    private fun resizeWindow(newWidth: Int) {
        val p = lp ?: return
        val dm = app.resources.displayMetrics
        p.width = newWidth.coerceIn(280, dm.widthPixels)
        try { wm?.updateViewLayout(window, p) } catch (_: Throwable) {}
        Prefs.set("scr_win_pct", (p.width * 100 / dm.widthPixels).coerceIn(15, 100))
    }

    private fun close(notify: Boolean) {
        if (notify) peer?.send(Msg.SCREEN_STOP)
        stopDecoder()
        window?.let { try { wm?.removeView(it) } catch (_: Throwable) {} }
        window = null
        surface?.release(); surface = null
        ScreenState.viewingPeer = null
        waiting = false
        peer = null
        queue.clear()
    }

    // ---- touch -------------------------------------------------------------------------------

    private fun sendTouch(ev: MotionEvent, w: Int, h: Int) {
        val l = peer ?: return
        if (!control || w <= 0 || h <= 0) return
        val n = ev.pointerCount.coerceAtMost(10)
        val pw = PacketWriter().byte(InputInjector.KIND_TOUCH).int(ev.action).byte(n)
        for (i in 0 until n) {
            pw.byte(ev.getPointerId(i)).float((ev.getX(i) / w).coerceIn(0f, 1f)).float((ev.getY(i) / h).coerceIn(0f, 1f))
        }
        l.send(Msg.INPUT, pw.build())
    }

    // ---- decoding ----------------------------------------------------------------------------

    private fun onFrame(link: PeerLink, b: ByteArray) {
        if (peer?.peerId != link.peerId || b.size < 10) return
        val flags = b[0].toInt()
        val pts = ByteBuffer.wrap(b, 1, 8).long
        val f = Frame(flags, pts, b.copyOfRange(9, b.size))
        if (!queue.offer(f)) {
            // decoder can't keep up: drop everything not key and ask for a fresh keyframe
            queue.clear()
            requestKey()
            if (flags and ScreenCaptureService.FLAG_KEY != 0 || flags and ScreenCaptureService.FLAG_CONFIG != 0) queue.offer(f)
        }
    }

    private fun requestKey() {
        val now = System.currentTimeMillis()
        if (now - lastKeyReq < 300) return
        lastKeyReq = now
        peer?.send(Msg.SCREEN_KEYREQ)
    }

    private fun restartDecoder() {
        stopDecoder()
        val s = surface ?: return
        if (remoteW <= 0 || remoteH <= 0) return
        try {
            val c = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, remoteW, remoteH)
            fmt.setInteger(MediaFormat.KEY_PRIORITY, 0)
            fmt.setInteger("low-latency", 1)
            fmt.setInteger(MediaFormat.KEY_OPERATING_RATE, if (remoteFps > 0) remoteFps else 60)
            c.configure(fmt, s, null, 0)
            c.start()
            codec = c
            decoding = true
            queue.clear()
            inputThread = Thread({ inputLoop(c) }, "uni-dec-in").also { it.start() }
            outputThread = Thread({ outputLoop(c) }, "uni-dec-out").also { it.priority = Thread.MAX_PRIORITY; it.start() }
            requestKey()
        } catch (t: Throwable) {
            Diag.err("viewer", "decoder", t)
        }
    }

    private fun stopDecoder() {
        decoding = false
        try { inputThread?.join(300) } catch (_: Throwable) {}
        try { outputThread?.join(300) } catch (_: Throwable) {}
        inputThread = null; outputThread = null
        try { codec?.stop() } catch (_: Throwable) {}
        try { codec?.release() } catch (_: Throwable) {}
        codec = null
    }

    private fun inputLoop(c: MediaCodec) {
        try {
            while (decoding && c === codec) {
                val f = queue.poll(50, TimeUnit.MILLISECONDS) ?: continue
                var idx = -1
                var tries = 0
                while (decoding && idx < 0 && tries < 20) { idx = c.dequeueInputBuffer(5_000); tries++ }
                if (idx < 0) continue
                val buf = c.getInputBuffer(idx) ?: continue
                buf.clear()
                buf.put(f.data)
                var cf = 0
                if (f.flags and ScreenCaptureService.FLAG_CONFIG != 0) cf = cf or MediaCodec.BUFFER_FLAG_CODEC_CONFIG
                if (f.flags and ScreenCaptureService.FLAG_KEY != 0) cf = cf or MediaCodec.BUFFER_FLAG_KEY_FRAME
                c.queueInputBuffer(idx, 0, f.data.size, f.pts, cf)
            }
        } catch (t: Throwable) {
            if (decoding && c === codec) Diag.err("viewer", "decode in", t)
        }
    }

    private fun outputLoop(c: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        try {
            while (decoding && c === codec) {
                val idx = c.dequeueOutputBuffer(info, 8_000)
                if (idx >= 0) c.releaseOutputBuffer(idx, true)
            }
        } catch (t: Throwable) {
            if (decoding && c === codec) Diag.err("viewer", "decode out", t)
        }
    }
}
