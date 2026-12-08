package com.unicosystem.app.feature.screen

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.view.Surface
import android.view.WindowManager
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Notif
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.Msg
import com.unicosystem.app.core.net.PacketReader
import com.unicosystem.app.core.net.PacketWriter
import com.unicosystem.app.core.net.PeerLink
import java.nio.ByteBuffer

/**
 * Host side of screen sharing: MediaProjection -> VirtualDisplay -> hardware H.264 encoder -> link.
 *
 * v2 changes
 *  - Adaptive ladder: the viewer reports what arrived every second (SCREEN_FEEDBACK). Two laggy
 *    seconds in a row move one rung down (less bitrate, then fewer fps, then a smaller picture);
 *    eight calm seconds move one rung back up.
 *  - Viewer limits: when the viewer's decoder can't handle our size (tall phone screens on some
 *    tablets) it sends SCREEN_LIMIT(w, h) and we re-encode at that size.
 *  - Compatibility mode (Settings): plain baseline-profile, VBR encoder config.
 *  - Wi-Fi and CPU locks while sharing; the session ends as soon as the link drops.
 */
class ScreenCaptureService : Service() {
    companion object {
        const val ACTION_START = "uni.screen.start"
        const val ACTION_STOP = "uni.screen.stop"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val EXTRA_PEER = "peer"
        const val EXTRA_FPS = "fps"
        const val EXTRA_SHORT = "short"
        const val EXTRA_MBPS = "mbps"

        const val FLAG_KEY = 1
        const val FLAG_CONFIG = 2

        @Volatile var instance: ScreenCaptureService? = null

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, ScreenCaptureService::class.java).setAction(ACTION_STOP))
        }

        /** One rung of the quality ladder. */
        private class Rung(val bitrate: Float, val fpsCap: Int, val scale: Float)

        private val LADDER = arrayOf(
            Rung(1.00f, 999, 1.00f),
            Rung(0.75f, 999, 1.00f),
            Rung(0.55f, 45, 1.00f),
            Rung(0.45f, 30, 0.85f),
            Rung(0.35f, 30, 0.72f),
            Rung(0.25f, 24, 0.60f)
        )

        private fun align(v: Int): Int = (v / 16 * 16).coerceAtLeast(16)
    }

    private var projection: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    @Volatile private var codec: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var drain: Thread? = null
    @Volatile private var running = false
    @Volatile private var drainGen = 0
    private var link: PeerLink? = null
    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler

    // what the viewer asked for
    private var baseShort = 1080
    private var baseFps = 60
    private var baseBps = 16_000_000
    private var compat = false

    // ladder state
    private var level = 0
    private var lagStreak = 0
    private var calmSeconds = 0
    private var limitW = 0
    private var limitH = 0
    private var lastReconfig = 0L

    // current encoder setup
    private var width = 0
    private var height = 0
    private var dpi = 320
    private var fps = 60
    private var curBps = 16_000_000
    private var lastKeyReq = 0L
    @Volatile private var needKey = false
    @Volatile private var drops = 0
    @Volatile private var sentFrames = 0
    private var lastRotation = -1
    @Volatile private var cfgBytes: ByteArray? = null

    // viewer feedback of the last second
    @Volatile private var fbDropped = 0
    @Volatile private var fbBacklog = 0
    @Volatile private var fbAt = 0L

    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private val dm by lazy { getSystemService(Context.DISPLAY_SERVICE) as DisplayManager }
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != 0 || !running) return
            val rot = dm.getDisplay(0)?.rotation ?: return
            if (rot != lastRotation) { lastRotation = rot; handler.postDelayed({ reconfigure("rotation") }, 150) }
        }
    }

    private val hubListener = object : Hub.Listener {
        override fun onPeersChanged() {
            val l = link ?: return
            if (running && (l.isClosed || Hub.link(l.peerId) == null)) {
                Diag.log("screen", "viewer link dropped, ending share")
                handler.post { endSession(false) }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        thread = HandlerThread("uni-screen").also { it.start() }
        handler = Handler(thread.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startSession(intent)
            ACTION_STOP -> handler.post { endSession(true) }
            else -> if (!running) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun notification(peerName: String): Notification {
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ScreenCaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notif.builder(this, Notif.CH_SCREEN)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Sharing your screen")
            .setContentText("Viewed by $peerName")
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    private fun startSession(i: Intent) {
        val peerId = i.getStringExtra(EXTRA_PEER) ?: return stopSelf()
        val l = Hub.link(peerId)
        if (l == null) { stopSelf(); return }
        link = l
        try {
            val n = notification(l.peerName)
            startForeground(Notif.ID_SCREEN, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } catch (t: Throwable) {
            Diag.err("screen", "startForeground", t)
            l.send(Msg.SCREEN_DENY)
            stopSelf(); return
        }
        baseFps = i.getIntExtra(EXTRA_FPS, 60)
        // Saver (older phone, low battery): encoding 60 frames a second is the costly part
        if (com.unicosystem.app.core.Power.saver) baseFps = minOf(baseFps, 30)
        baseShort = i.getIntExtra(EXTRA_SHORT, 1080)
        baseBps = i.getIntExtra(EXTRA_MBPS, 16) * 1_000_000
        compat = Prefs.bool("scr_compat", false)
        level = 0; lagStreak = 0; calmSeconds = 0; limitW = 0; limitH = 0
        val code = i.getIntExtra(EXTRA_CODE, 0)
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(EXTRA_DATA, Intent::class.java) else i.getParcelableExtra(EXTRA_DATA)
        if (data == null) { l.send(Msg.SCREEN_DENY); endSession(false); return }

        handler.post {
            try {
                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                val mp = mpm.getMediaProjection(code, data)
                projection = mp
                mp.registerCallback(object : MediaProjection.Callback() {
                    override fun onStop() { handler.post { endSession(true) } }
                }, handler)

                applyRung()
                val surface = buildCodec()
                val display = mp.createVirtualDisplay(
                    "UniScreen", width, height, dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, handler
                )
                vd = display
                lastRotation = dm.getDisplay(0)?.rotation ?: 0
                dm.registerDisplayListener(displayListener, handler)
                running = true
                acquireLocks()
                Hub.listeners.add(hubListener)
                ScreenState.hostingPeer = l.peerId
                sendCfg()
                startDrain()
                scheduleController()
                Diag.log("screen", "hosting ${width}x$height @${fps}fps ${curBps / 1_000_000}Mbps for ${l.peerName}" + if (compat) " (compat)" else "")
            } catch (t: Throwable) {
                Diag.err("screen", "start failed", t)
                l.send(Msg.SCREEN_DENY)
                endSession(false)
            }
        }
    }

    private fun acquireLocks() {
        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = wm.createWifiLock(mode, "uni:screen").also { it.setReferenceCounted(false); it.acquire() }
        } catch (t: Throwable) { Diag.err("screen", "wifi lock", t) }
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "uni:screen").also { it.setReferenceCounted(false); it.acquire(6 * 60 * 60 * 1000L) }
        } catch (t: Throwable) { Diag.err("screen", "wake lock", t) }
    }

    private fun releaseLocks() {
        try { wifiLock?.release() } catch (_: Throwable) {}
        try { wakeLock?.release() } catch (_: Throwable) {}
        wifiLock = null; wakeLock = null
    }

    // ---- sizing / codec ---------------------------------------------------------------------

    /** Works out width / height / fps / bitrate for the current rung, viewer limit and rotation. */
    private fun applyRung() {
        val rung = LADDER[level.coerceIn(0, LADDER.size - 1)]
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val b = wm.maximumWindowMetrics.bounds
        var w = b.width().toFloat()
        var h = b.height().toFloat()
        dpi = resources.displayMetrics.densityDpi
        val wantShort = baseShort * rung.scale
        val sh = minOf(w, h)
        if (sh > wantShort) { val s = wantShort / sh; w *= s; h *= s }
        if (limitW > 0 && limitH > 0) {
            // The limit is "the biggest picture the viewer can decode"; match it to our orientation.
            val maxLong = maxOf(limitW, limitH).toFloat()
            val maxShort = minOf(limitW, limitH).toFloat()
            val long = maxOf(w, h)
            val short = minOf(w, h)
            val s = minOf(1f, maxLong / long, maxShort / short)
            w *= s; h *= s
        }
        width = align(w.toInt())
        height = align(h.toInt())
        fps = minOf(baseFps, rung.fpsCap)
        curBps = (baseBps * rung.bitrate).toInt().coerceAtLeast(1_500_000)
    }

    private fun format(w: Int, h: Int, f: Int, bps: Int, extras: Boolean): MediaFormat {
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h)
        fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, bps)
        fmt.setInteger(MediaFormat.KEY_FRAME_RATE, f)
        fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        if (compat) {
            fmt.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            if (extras) fmt.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
            return fmt
        }
        fmt.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
        if (extras) {
            fmt.setInteger(MediaFormat.KEY_PRIORITY, 0)
            fmt.setInteger(MediaFormat.KEY_LATENCY, 1)
            fmt.setInteger("low-latency", 1)
            fmt.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            fmt.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
            fmt.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, f.toFloat())
            fmt.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 1_000_000L / f * 3)
        }
        return fmt
    }

    /** Creates + starts the encoder, stepping fps / size down until the hardware accepts it. */
    private fun buildCodec(): Surface {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        var f = fps
        var w = width
        var h = height
        var lastError: Throwable? = null
        repeat(6) {
            val probe = format(w, h, f, curBps, false)
            val name = list.findEncoderForFormat(probe)
            if (name != null) {
                for (extras in booleanArrayOf(true, false)) {
                    try {
                        val c = MediaCodec.createByCodecName(name)
                        try {
                            c.configure(format(w, h, f, curBps, extras), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                            val s = c.createInputSurface()
                            c.start()
                            codec = c
                            inputSurface = s
                            width = w; height = h; fps = f
                            return s
                        } catch (t: Throwable) {
                            try { c.release() } catch (_: Throwable) {}
                            throw t
                        }
                    } catch (t: Throwable) {
                        lastError = t
                    }
                }
            }
            // step down: first frame rate, then resolution
            if (f > 30) f = if (f > 60) 60 else 30
            else { w = align(w * 3 / 4); h = align(h * 3 / 4) }
        }
        throw IllegalStateException("no H.264 encoder accepted the format", lastError)
    }

    private fun sendCfg() {
        link?.send(
            Msg.SCREEN_CFG,
            PacketWriter().int(width).int(height).int(fps).int(curBps).bool(ScreenHost.controlAllowed).build()
        )
    }

    /** Rebuilds the encoder for a new size / frame rate (rotation, ladder step, viewer limit). */
    private fun reconfigure(why: String) {
        if (!running) return
        try {
            val old = codec
            val oldSurface = inputSurface
            stopDrain()
            applyRung()
            val s = buildCodec()
            vd?.resize(width, height, dpi)
            vd?.surface = s
            try { old?.stop() } catch (_: Throwable) {}
            try { old?.release() } catch (_: Throwable) {}
            try { oldSurface?.release() } catch (_: Throwable) {}
            cfgBytes = null
            needKey = false
            lastReconfig = System.currentTimeMillis()
            sendCfg()
            startDrain()
            Diag.log("screen", "reconfigured ($why) ${width}x$height @${fps}fps ${curBps / 1_000_000}Mbps level $level")
        } catch (t: Throwable) {
            Diag.err("screen", "reconfigure", t)
            endSession(true)
        }
    }

    // ---- drain / send -----------------------------------------------------------------------

    private fun startDrain() {
        val c = codec ?: return
        val gen = ++drainGen
        val t = Thread({ drainLoop(c, gen) }, "uni-encode-drain")
        t.priority = Thread.MAX_PRIORITY
        drain = t
        t.start()
    }

    private fun stopDrain() {
        val d = drain
        drainGen++
        try { d?.join(400) } catch (_: Throwable) {}
        drain = null
    }

    private fun drainLoop(c: MediaCodec, gen: Int) {
        val info = MediaCodec.BufferInfo()
        try {
            while (running && gen == drainGen) {
                val idx = c.dequeueOutputBuffer(info, 8_000)
                if (idx < 0) continue
                val buf: ByteBuffer? = c.getOutputBuffer(idx)
                if (buf != null && info.size > 0) {
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    val payload = ByteArray(info.size)
                    buf.get(payload)
                    emit(info.flags, info.presentationTimeUs, payload)
                }
                c.releaseOutputBuffer(idx, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } catch (t: Throwable) {
            if (running && gen == drainGen) Diag.err("screen", "drain", t)
        }
    }

    private fun emit(codecFlags: Int, pts: Long, data: ByteArray) {
        val l = link ?: return
        val isConfig = codecFlags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
        val isKey = codecFlags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
        var flags = 0
        if (isConfig) { flags = flags or FLAG_CONFIG; cfgBytes = data }
        if (isKey) flags = flags or FLAG_KEY
        val out = ByteArray(1 + 8 + data.size)
        out[0] = flags.toByte()
        ByteBuffer.wrap(out, 1, 8).putLong(pts)
        System.arraycopy(data, 0, out, 9, data.size)
        when {
            isConfig -> l.send(Msg.SCREEN_FRAME, out)
            isKey -> {
                val c = cfgBytes
                if (c != null) {
                    val cf = ByteArray(1 + 8 + c.size)
                    cf[0] = FLAG_CONFIG.toByte()
                    System.arraycopy(c, 0, cf, 9, c.size)
                    l.send(Msg.SCREEN_FRAME, cf)
                }
                l.send(Msg.SCREEN_FRAME, out)
                needKey = false
                sentFrames++
            }
            else -> {
                if (needKey) { drops++; return }          // waiting for a clean keyframe
                if (!l.sendDroppable(Msg.SCREEN_FRAME, out, 3)) { drops++; needKey = true; requestKey() }
                else sentFrames++
            }
        }
    }

    fun requestKey() {
        val now = System.currentTimeMillis()
        if (now - lastKeyReq < 250) return
        lastKeyReq = now
        try {
            codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        } catch (_: Throwable) {}
    }

    // ---- viewer messages --------------------------------------------------------------------

    /** The viewer re-opened its window: send the setup again and start from a keyframe. */
    fun resync() {
        handler.post { if (running) { sendCfg(); lastKeyReq = 0; requestKey() } }
    }

    /** SCREEN_FEEDBACK: int received, int dropped, int backlog, int rendered, int decodeMs. */
    fun onFeedback(body: ByteArray) {
        try {
            val r = PacketReader(body)
            r.int()
            fbDropped += r.int()
            fbBacklog = r.int()
            fbAt = System.currentTimeMillis()
        } catch (_: Throwable) {}
    }

    /** SCREEN_LIMIT: the viewer's decoder can't take our size; re-encode at most w x h. */
    fun onViewerLimit(w: Int, h: Int) {
        if (w < 64 || h < 64) return
        handler.post {
            limitW = w; limitH = h
            Diag.log("screen", "viewer can decode up to ${w}x$h, re-encoding")
            reconfigure("viewer limit")
        }
    }

    // ---- adaptive ladder --------------------------------------------------------------------

    private fun scheduleController() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                if (!running) return
                val d = drops
                drops = 0
                val vDropped = fbDropped
                fbDropped = 0
                val backlog = fbBacklog
                val queued = link?.queuedAt(1) ?: 0
                val feedbackFresh = System.currentTimeMillis() - fbAt < 3000
                val lag = d > 2 || queued >= 3 || (feedbackFresh && (vDropped > 1 || backlog >= 4))
                if (lag) { lagStreak++; calmSeconds = 0 } else { lagStreak = 0; calmSeconds++ }

                val since = System.currentTimeMillis() - lastReconfig
                if (lagStreak >= 2 && level < LADDER.size - 1) {
                    lagStreak = 0
                    stepTo(level + 1, since)
                } else if (calmSeconds >= 8 && level > 0) {
                    calmSeconds = 0
                    stepTo(level - 1, since)
                }
                handler.postDelayed(this, 1000)
            }
        }, 1000)
    }

    private fun stepTo(next: Int, sinceReconfigMs: Long) {
        val oldRung = LADDER[level]
        val newRung = LADDER[next]
        val needsRebuild = oldRung.scale != newRung.scale || minOf(baseFps, oldRung.fpsCap) != minOf(baseFps, newRung.fpsCap)
        if (needsRebuild && sinceReconfigMs < 3000) return
        level = next
        if (needsRebuild) { reconfigure("ladder") ; return }
        curBps = (baseBps * newRung.bitrate).toInt().coerceAtLeast(1_500_000)
        try {
            codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, curBps) })
        } catch (_: Throwable) {}
        Diag.log("screen", "ladder level $level -> ${curBps / 1_000_000} Mbps")
    }

    // ---- teardown ---------------------------------------------------------------------------

    private fun endSession(notifyPeer: Boolean) {
        val wasRunning = running
        running = false
        drainGen++
        Hub.listeners.remove(hubListener)
        try { dm.unregisterDisplayListener(displayListener) } catch (_: Throwable) {}
        try { drain?.join(300) } catch (_: Throwable) {}
        drain = null
        if (notifyPeer && wasRunning) link?.send(Msg.SCREEN_STOP)
        try { vd?.release() } catch (_: Throwable) {}
        vd = null
        try { codec?.stop() } catch (_: Throwable) {}
        try { codec?.release() } catch (_: Throwable) {}
        codec = null
        try { inputSurface?.release() } catch (_: Throwable) {}
        inputSurface = null
        try { projection?.stop() } catch (_: Throwable) {}
        projection = null
        releaseLocks()
        ScreenState.hostingPeer = null
        link = null
        handler.removeCallbacksAndMessages(null)
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Throwable) {}
        stopSelf()
        if (wasRunning) Diag.log("screen", "session ended")
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        if (running || projection != null) endSession(true)
        releaseLocks()
        thread.quitSafely()
        super.onDestroy()
    }
}
