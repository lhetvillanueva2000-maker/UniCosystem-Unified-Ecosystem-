package com.unicosystem.app.feature.remote

import android.app.Activity
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Range
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Notif
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.Msg
import com.unicosystem.app.core.net.PacketReader
import com.unicosystem.app.core.net.PacketWriter
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.ui.Edge
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.hbox
import com.unicosystem.app.ui.kit.label
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Remote camera: the host streams small JPEG frames (about 640×480, 10-15 fps) as CAM_FRAME
 * (int rotation, bool front, bytes jpeg); the viewer shows them and can save one.
 */
object RemoteCamera {
    // ---- host ------------------------------------------------------------------------------
    @Volatile var hostLink: PeerLink? = null
        private set
    @Volatile var front = false

    fun hostStart(ctx: Context, link: PeerLink, wantFront: Boolean): Remote.Result {
        if (!Perms.camera(ctx)) return Remote.Result(Remote.UNAVAILABLE, "Allow the camera for UniCosystem on ${Prefs.deviceName}")
        hostLink = link
        front = wantFront
        // a camera service may only start while UniCosystem is in front; a tiny invisible activity does that
        val i = Intent(ctx, CamTrampolineActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        val started = try { ctx.startActivity(i); true } catch (_: Throwable) { false }
        if (!started) try { ctx.startForegroundService(Intent(ctx, CamHostService::class.java)) } catch (t: Throwable) {
            hostLink = null
            return Remote.Result(Remote.UNAVAILABLE, "${Prefs.deviceName} can't start the camera from the background. Open UniCosystem there, or allow 'Display over other apps'")
        }
        return Remote.Result(Remote.OK, "Camera starting")
    }

    fun hostSwitch() { front = !front; CamHostService.instance?.reopen() }

    fun hostStop(ctx: Context) {
        hostLink = null
        try { ctx.stopService(Intent(ctx, CamHostService::class.java)) } catch (_: Throwable) {}
    }

    // ---- viewer ----------------------------------------------------------------------------
    @Volatile var viewerPeer: String? = null
    @Volatile var onFrame: ((Bitmap) -> Unit)? = null

    /** CAM_FRAME (network thread). */
    fun onFrameMsg(link: PeerLink, body: ByteArray) {
        if (link.peerId != viewerPeer) return
        val cb = onFrame ?: return
        try {
            val r = PacketReader(body)
            val rot = r.int()
            val fr = r.bool()
            val jpg = r.bytes()
            val raw = BitmapFactory.decodeByteArray(jpg, 0, jpg.size) ?: return
            val m = Matrix()
            m.postRotate(rot.toFloat())
            if (fr) m.postScale(-1f, 1f)
            val bmp = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
            if (bmp !== raw) raw.recycle()
            cb(bmp)
        } catch (_: Throwable) {}
    }
}

class CamTrampolineActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        try { startForegroundService(Intent(this, CamHostService::class.java)) } catch (t: Throwable) { Diag.err("cam", "start", t) }
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}

class CamHostService : Service() {
    companion object { @Volatile var instance: CamHostService? = null }

    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var sensorRot = 90
    private var lastSent = 0L
    private val startedAt = SystemClock.uptimeMillis()

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        thread = HandlerThread("uni-cam-host").also { it.start() }
        handler = Handler(thread.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val link = RemoteCamera.hostLink
        val n = Notif.builder(this, Notif.CH_SCREEN)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Camera shared with ${link?.peerName ?: "your device"}")
            .setContentText("Live preview is being sent")
            .setOngoing(true).build()
        try { startForeground(Notif.ID_SCREEN + 5, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA) } catch (t: Throwable) {
            Diag.err("cam", "fgs", t)
            link?.let { Remote.event(it, "cam_err", JSONObject().put("m", "${Prefs.deviceName} couldn't start its camera now")) }
            stopSelf(); return START_NOT_STICKY
        }
        if (link == null) { stopSelf(); return START_NOT_STICKY }
        handler.post { open() }
        return START_NOT_STICKY
    }

    fun reopen() { handler.post { close(); open() } }

    @Suppress("MissingPermission")
    private fun open() {
        try {
            val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val want = if (RemoteCamera.front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
            val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == want } ?: cm.cameraIdList.first()
            val ch = cm.getCameraCharacteristics(id)
            sensorRot = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
            val sizes = map.getOutputSizes(ImageFormat.YUV_420_888)
            val size = sizes.filter { it.width <= 800 && it.height <= 600 }.maxByOrNull { it.width * it.height } ?: sizes.minByOrNull { it.width * it.height }!!
            val fpsRanges = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: emptyArray()
            val fps = fpsRanges.filter { it.upper in 15..30 }.minByOrNull { it.upper - it.lower } ?: Range(15, 30)
            val r = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 3)
            r.setOnImageAvailableListener({ rd -> rd.acquireLatestImage()?.let { img -> try { onImage(img) } finally { img.close() } } }, handler)
            reader = r
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    device = d
                    val cfg = SessionConfiguration(SessionConfiguration.SESSION_REGULAR, listOf(OutputConfiguration(r.surface)),
                        { c -> handler.post(c) }, object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(s: CameraCaptureSession) {
                                session = s
                                val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                                req.addTarget(r.surface)
                                req.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fps)
                                req.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                                try { s.setRepeatingRequest(req.build(), null, handler) } catch (t: Throwable) { Diag.err("cam", "repeat", t) }
                            }
                            override fun onConfigureFailed(s: CameraCaptureSession) { stopSelf() }
                        })
                    d.createCaptureSession(cfg)
                }
                override fun onDisconnected(d: CameraDevice) { d.close(); device = null }
                override fun onError(d: CameraDevice, e: Int) { d.close(); device = null; Diag.log("cam", "error $e") }
            }, handler)
        } catch (t: Throwable) {
            Diag.err("cam", "open", t)
            RemoteCamera.hostLink?.let { Remote.event(it, "cam_err", JSONObject().put("m", "Camera unavailable on ${Prefs.deviceName}")) }
            stopSelf()
        }
    }

    private fun onImage(img: Image) {
        val link = RemoteCamera.hostLink
        if (link == null || link.isClosed || SystemClock.uptimeMillis() - startedAt > 15 * 60_000) { Ui.post { stopSelf() }; return }
        val now = SystemClock.uptimeMillis()
        if (now - lastSent < 66 || link.queuedAt(1) >= 3) return
        lastSent = now
        val jpg = toJpeg(img, 60) ?: return
        val rot = if (RemoteCamera.front) (360 - sensorRot) % 360 else sensorRot
        link.sendDroppable(Msg.CAM_FRAME, PacketWriter().int(rot).bool(RemoteCamera.front).bytes(jpg).build(), 3)
    }

    private fun toJpeg(img: Image, q: Int): ByteArray? = try {
        val w = img.width; val h = img.height
        val nv21 = ByteArray(w * h * 3 / 2)
        val yP = img.planes[0]; val uP = img.planes[1]; val vP = img.planes[2]
        val yBuf = yP.buffer; val yRow = yP.rowStride
        var pos = 0
        for (row in 0 until h) { yBuf.position(row * yRow); yBuf.get(nv21, pos, w); pos += w }
        val uBuf = uP.buffer; val vBuf = vP.buffer
        val cRow = uP.rowStride; val cPix = uP.pixelStride
        for (row in 0 until h / 2) for (col in 0 until w / 2) {
            val i = row * cRow + col * cPix
            nv21[pos++] = vBuf.get(i)
            nv21[pos++] = uBuf.get(i)
        }
        val out = ByteArrayOutputStream()
        YuvImage(nv21, ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), q, out)
        out.toByteArray()
    } catch (t: Throwable) { null }

    private fun close() {
        try { session?.close() } catch (_: Throwable) {}
        try { device?.close() } catch (_: Throwable) {}
        try { reader?.close() } catch (_: Throwable) {}
        session = null; device = null; reader = null
    }

    override fun onDestroy() {
        instance = null
        handler.post { close(); thread.quitSafely() }
        super.onDestroy()
    }
}

/** Viewer for another device's camera. */
class RemoteCameraActivity : Activity() {
    private var link: PeerLink? = null
    private lateinit var image: ImageView
    private lateinit var status: TextView
    private var last: Bitmap? = null
    private var front = false
    private var frames = 0
    private val errListener = Remote.EventListener { l, kind, d -> if (kind == "cam_err" && l.peerId == link?.peerId) status.text = d.optString("m") }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val l = Hub.link(intent.getStringExtra("peer") ?: "")
        if (l == null) { finish(); return }
        link = l
        val root = FrameLayout(this)
        root.setBackgroundColor(0xFF000000.toInt())
        image = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        root.addView(image, FrameLayout.LayoutParams(-1, -1))
        status = label("Asking ${l.peerName}…", 14f, Theme.TEXT2, gravity = Gravity.CENTER)
        root.addView(status, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        val bar = hbox()
        bar.gravity = Gravity.CENTER
        bar.add(GlassButton(this, "Switch") { Remote.request(l, "remote_camera", "switch"); front = !front }, right = 8)
        bar.add(GlassButton(this, "Save photo", primary = true) { save() }, right = 8)
        bar.add(GlassButton(this, "Close") { finish() })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.add(label(l.peerName, 15f, Theme.TEXT, Theme.medium, Gravity.CENTER), bottom = 12)
        col.add(bar)
        root.addView(col, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).also { it.bottomMargin = 28.dpi })
        setContentView(root)
        Edge.apply(this, root)
        Remote.eventListeners.add(errListener)
        RemoteCamera.viewerPeer = l.peerId
        RemoteCamera.onFrame = { bmp -> Ui.post { show(bmp) } }
        Remote.request(l, "remote_camera", "start", JSONObject().put("front", false), timeoutMs = 45_000) { r ->
            if (!r.ok) status.text = r.message else if (frames == 0) status.text = "Starting the camera…"
        }
    }

    private fun show(bmp: Bitmap) {
        frames++
        if (status.visibility != android.view.View.GONE) status.visibility = android.view.View.GONE
        image.setImageBitmap(bmp)
        last = bmp
    }

    private fun save() {
        val bmp = last ?: return
        try {
            val v = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "UniCosystem_${System.currentTimeMillis() / 1000}.jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/UniCosystem")
            }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: return
            contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            android.widget.Toast.makeText(this, "Saved to Pictures/UniCosystem", android.widget.Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) { android.widget.Toast.makeText(this, "Couldn't save", android.widget.Toast.LENGTH_SHORT).show() }
    }

    override fun onDestroy() {
        Remote.eventListeners.remove(errListener)
        RemoteCamera.onFrame = null
        RemoteCamera.viewerPeer = null
        link?.let { Remote.request(it, "remote_camera", "stop") }
        super.onDestroy()
    }
}
