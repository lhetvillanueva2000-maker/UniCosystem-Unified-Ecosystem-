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
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.view.Surface
import android.view.WindowManager
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Notif
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.Msg
import com.unicosystem.app.core.net.PacketWriter
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.core.shizuku.Priv
import java.nio.ByteBuffer

/**
 * Host side of screen sharing: MediaProjection -> VirtualDisplay -> hardware H.264 encoder -> link.
 *
 * Latency choices: low-latency / realtime-priority encoder flags, no B-frames, 1 s GOP with
 * on-demand keyframes, a tiny send queue (late frames are dropped, then a keyframe is requested)
 * and a bitrate controller that backs off when the Wi-Fi gets congested.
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
    }

    private var projection: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var codec: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var drain: Thread? = null
    @Volatile private var running = false
    private var link: PeerLink? = null
    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler

    private var width = 0
    private var height = 0
    private var dpi = 320
    private var fps = 60
    private var targetBps = 16_000_000
    private var curBps = 16_000_000
    private var shortSide = 1080
    private var lastKeyReq = 0L
    private var needKey = false
    private var drops = 0
    private var cleanSeconds = 0
    private var lastRotation = -1
    @Volatile private var cfgBytes: ByteArray? = null

    private val dm by lazy { getSystemService(Context.DISPLAY_SERVICE) as DisplayManager }
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != 0 || !running) return
            val rot = dm.getDisplay(0)?.rotation ?: return
            if (rot != lastRotation) { lastRotation = rot; handler.postDelayed({ reconfigure() }, 150) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("uni-screen").also { it.start() }
        handler = Handler(thread.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startSession(intent)
            ACTION_STOP -> endSession(true)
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
            if (Build.VERSION.SDK_INT >= 29) startForeground(Notif.ID_SCREEN, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            else startForeground(Notif.ID_SCREEN, n)
        } catch (t: Throwable) {
            Diag.err("screen", "startForeground", t)
            l.send(Msg.SCREEN_DENY)
            stopSelf(); return
        }
        fps = i.getIntExtra(EXTRA_FPS, 60)
        shortSide = i.getIntExtra(EXTRA_SHORT, 1080)
        targetBps = i.getIntExtra(EXTRA_MBPS, 16) * 1_000_000
        curBps = targetBps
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

                measure()
                val surface = buildCodec()
                val display = mp.createVirtualDisplay(
                    "UniScreen", width, height, dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, handler
                )
                vd = display
                lastRotation = dm.getDisplay(0)?.rotation ?: 0
                dm.registerDisplayListener(displayListener, handler)
                running = true
                ScreenState.hostingPeer = l.peerId
                sendCfg()
                startDrain()
                scheduleController()
                Diag.log("screen", "hosting ${width}x$height @${fps}fps ${curBps / 1_000_000}Mbps for ${l.peerName}")
            } catch (t: Throwable) {
                Diag.err("screen", "start failed", t)
                l.send(Msg.SCREEN_DENY)
                endSession(false)
            }
        }
    }

    // ---- sizing / codec ---------------------------------------------------------------------

    private fun measure() {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val b = wm.maximumWindowMetrics.bounds
        var w = b.width()
        var h = b.height()
        dpi = resources.displayMetrics.densityDpi
        val sh = minOf(w, h)
        if (sh > shortSide) {
            val s = shortSide.toFloat() / sh
            w = (w * s).toInt()
            h = (h * s).toInt()
        }
        width = w and 1.inv()
        height = h and 1.inv()
    }

    private fun format(w: Int, h: Int, f: Int, bps: Int, extras: Boolean): MediaFormat {
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h)
        fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, bps)
        fmt.setInteger(MediaFormat.KEY_FRAME_RATE, f)
        fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        fmt.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
        if (extras) {
            fmt.setInteger(MediaFormat.KEY_PRIORITY, 0)
            fmt.setInteger(MediaFormat.KEY_LATENCY, 1)
            fmt.setInteger("low-latency", 1)
            fmt.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            fmt.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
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
                        c.configure(format(w, h, f, curBps, extras), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                        val s = c.createInputSurface()
                        c.start()
                        codec = c
                        inputSurface = s
                        width = w; height = h; fps = f
                        return s
                    } catch (t: Throwable) {
                        lastError = t
                    }
                }
            }
            // step down: first frame rate, then resolution
            if (f > 30) f = if (f > 60) 60 else 30
            else { w = (w * 3 / 4) and 1.inv(); h = (h * 3 / 4) and 1.inv() }
        }
        throw IllegalStateException("no H.264 encoder accepted the format", lastError)
    }

    private fun sendCfg() {
        link?.send(
            Msg.SCREEN_CFG,
            PacketWriter().int(width).int(height).int(fps).int(curBps).bool(ScreenHost.controlAllowed).build()
        )
    }

    private fun reconfigure() {
        if (!running) return
        try {
            val old = codec
            stopDrain()
            measure()
            val s = buildCodec()
            vd?.resize(width, height, dpi)
            vd?.surface = s
            try { old?.stop() } catch (_: Throwable) {}
            try { old?.release() } catch (_: Throwable) {}
            cfgBytes = null
            sendCfg()
            startDrain()
            Diag.log("screen", "reconfigured ${width}x$height")
        } catch (t: Throwable) {
            Diag.err("screen", "reconfigure", t)
            endSession(true)
        }
    }

    // ---- drain / send -----------------------------------------------------------------------

    private fun startDrain() {
        running = true
        val c = codec ?: return
        val t = Thread({ drainLoop(c) }, "uni-encode-drain")
        t.priority = Thread.MAX_PRIORITY
        drain = t
        t.start()
    }

    private fun stopDrain() {
        val d = drain
        running = false
        try { d?.join(400) } catch (_: Throwable) {}
        drain = null
        running = true
    }

    private fun drainLoop(c: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        try {
            while (running && c === codec) {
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
            if (running && c === codec) Diag.err("screen", "drain", t)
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
            }
            else -> {
                if (needKey) { drops++; return }          // waiting for a clean keyframe
                if (!l.sendDroppable(Msg.SCREEN_FRAME, out, 3)) { drops++; needKey = true; requestKey() }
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

    // ---- adaptive bitrate -------------------------------------------------------------------

    private fun scheduleController() {
        handler.postDelayed(object : Runnable {
            override fun run() {
                if (!running) return
                val d = drops
                drops = 0
                var next = curBps
                if (d > 2) { next = (curBps * 0.8).toInt().coerceAtLeast(3_000_000); cleanSeconds = 0 }
                else if (d == 0) { cleanSeconds++; if (cleanSeconds >= 5 && curBps < targetBps) { next = (curBps * 1.1).toInt().coerceAtMost(targetBps); cleanSeconds = 0 } }
                if (next != curBps) {
                    curBps = next
                    try {
                        codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, curBps) })
                    } catch (_: Throwable) {}
                }
                handler.postDelayed(this, 1000)
            }
        }, 1000)
    }

    // ---- teardown ---------------------------------------------------------------------------

    private fun endSession(notifyPeer: Boolean) {
        val wasRunning = running
        running = false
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
        ScreenState.hostingPeer = null
        link = null
        handler.removeCallbacksAndMessages(null)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        Diag.log("screen", "session ended")
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        if (running || projection != null) endSession(true)
        thread.quitSafely()
        super.onDestroy()
    }

    init { instance = this }
}
