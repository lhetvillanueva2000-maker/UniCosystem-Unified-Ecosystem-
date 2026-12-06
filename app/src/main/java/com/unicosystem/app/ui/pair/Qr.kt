package com.unicosystem.app.ui.pair

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.dp
import com.unicosystem.app.ui.kit.Theme
import kotlin.math.abs
import kotlin.math.max

/** Draws a QR code (dark modules on white, rounded quiet zone). */
object QrImage {
    fun render(text: String, sizePx: Int): Bitmap? = try {
        val hints = mapOf(EncodeHintType.MARGIN to 1, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.CHARACTER_SET to "UTF-8")
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
        val n = m.width
        val cell = (sizePx / n).coerceAtLeast(1)
        val size = cell * n
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0B1020.toInt() }
        val r = cell * 0.42f
        for (y in 0 until n) for (x in 0 until n) if (m.get(x, y)) {
            c.drawRoundRect(x * cell.toFloat(), y * cell.toFloat(), (x + 1) * cell.toFloat(), (y + 1) * cell.toFloat(), r, r, p)
        }
        bmp
    } catch (t: Throwable) { Diag.err("qr", "render", t); null }
}

/**
 * Live camera preview that reads QR codes (Camera2 + ZXing, no Google services). Calls [onCode]
 * once, on the main thread, with the first QR text it reads.
 */
@SuppressLint("MissingPermission")
class QrScanView(ctx: Context, private val onCode: (String) -> Unit) : FrameLayout(ctx), TextureView.SurfaceTextureListener {
    private val tv = TextureView(ctx)
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var previewSize = Size(1280, 720)
    @Volatile private var done = false
    @Volatile private var wanted = false
    private var lastDecode = 0L
    private var rowBuf = ByteArray(0)
    private val zx = MultiFormatReader().apply {
        setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true))
    }

    /** The viewfinder corners drawn on top of the camera. */
    private val frame = object : View(ctx) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f.dp; strokeCap = Paint.Cap.ROUND; color = Color.WHITE }
        override fun onDraw(c: Canvas) {
            val s = minOf(width, height) * 0.62f
            val l = (width - s) / 2f; val t = (height - s) / 2f; val k = s * 0.18f
            p.color = Theme.withAlpha(Color.WHITE, 0.92f)
            val r = RectF(l, t, l + s, t + s)
            c.drawLine(r.left, r.top, r.left + k, r.top, p); c.drawLine(r.left, r.top, r.left, r.top + k, p)
            c.drawLine(r.right, r.top, r.right - k, r.top, p); c.drawLine(r.right, r.top, r.right, r.top + k, p)
            c.drawLine(r.left, r.bottom, r.left + k, r.bottom, p); c.drawLine(r.left, r.bottom, r.left, r.bottom - k, p)
            c.drawLine(r.right, r.bottom, r.right - k, r.bottom, p); c.drawLine(r.right, r.bottom, r.right, r.bottom - k, p)
        }
    }

    init {
        setBackgroundColor(Color.BLACK)
        addView(tv, LayoutParams(-1, -1))
        addView(frame, LayoutParams(-1, -1))
        tv.surfaceTextureListener = this
    }

    fun hasPermission(): Boolean = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    fun start() {
        wanted = true
        done = false
        if (tv.isAvailable) open()
    }

    fun stop() {
        wanted = false
        try { session?.close() } catch (_: Throwable) {}
        try { device?.close() } catch (_: Throwable) {}
        try { reader?.close() } catch (_: Throwable) {}
        session = null; device = null; reader = null
        thread?.quitSafely(); thread = null; handler = null
    }

    override fun onDetachedFromWindow() { stop(); super.onDetachedFromWindow() }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { if (wanted) open() }
    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { transform() }
    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { stop(); return true }
    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}

    private fun open() {
        if (device != null || !hasPermission()) return
        try {
            val cm = context.getSystemService(CameraManager::class.java) ?: return
            val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
                ?: cm.cameraIdList.firstOrNull() ?: return
            val map = cm.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return
            previewSize = map.getOutputSizes(SurfaceTexture::class.java)
                .filter { it.width <= 1920 }
                .minByOrNull { abs(it.width * it.height - 1280 * 720) + if (abs(it.width * 9 - it.height * 16) < it.width / 10) 0 else 400_000 } ?: previewSize
            val yuv = map.getOutputSizes(ImageFormat.YUV_420_888)
                .filter { it.width in 640..1600 }
                .minByOrNull { abs(it.width * it.height - 1280 * 720) } ?: Size(640, 480)
            val t = HandlerThread("uni-qr").also { it.start() }
            thread = t
            val h = Handler(t.looper)
            handler = h
            val r = ImageReader.newInstance(yuv.width, yuv.height, ImageFormat.YUV_420_888, 2)
            r.setOnImageAvailableListener({ rd ->
                val img = try { rd.acquireLatestImage() } catch (_: Throwable) { null } ?: return@setOnImageAvailableListener
                try { decode(img) } finally { img.close() }
            }, h)
            reader = r
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    if (!wanted) { d.close(); return }
                    device = d
                    Ui.post { transform() }
                    startSession(d, r, h)
                }
                override fun onDisconnected(d: CameraDevice) { d.close(); device = null }
                override fun onError(d: CameraDevice, error: Int) { d.close(); device = null; Diag.log("qr", "camera error $error") }
            }, h)
        } catch (t: Throwable) { Diag.err("qr", "open camera", t) }
    }

    @Suppress("DEPRECATION")
    private fun startSession(d: CameraDevice, r: ImageReader, h: Handler) {
        try {
            val st = tv.surfaceTexture ?: return
            st.setDefaultBufferSize(previewSize.width, previewSize.height)
            val surface = Surface(st)
            d.createCaptureSession(listOf(surface, r.surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (device == null) return
                    session = s
                    try {
                        val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                        req.addTarget(surface); req.addTarget(r.surface)
                        req.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                        s.setRepeatingRequest(req.build(), null, h)
                    } catch (t: Throwable) { Diag.err("qr", "preview", t) }
                }
                override fun onConfigureFailed(s: CameraCaptureSession) { Diag.log("qr", "session failed") }
            }, h)
        } catch (t: Throwable) { Diag.err("qr", "session", t) }
    }

    private fun decode(img: android.media.Image) {
        if (done) return
        val now = System.currentTimeMillis()
        if (now - lastDecode < 110) return
        lastDecode = now
        val plane = img.planes[0]
        val buf = plane.buffer
        val stride = plane.rowStride
        val w = img.width; val h = img.height
        val need = stride * h
        if (rowBuf.size < need) rowBuf = ByteArray(need)
        buf.rewind()
        buf.get(rowBuf, 0, minOf(buf.remaining(), need))
        try {
            val src = PlanarYUVLuminanceSource(rowBuf, stride, h, 0, 0, w, h, false)
            val res = zx.decodeWithState(BinaryBitmap(HybridBinarizer(src)))
            val text = res.text ?: return
            done = true
            Ui.post { onCode(text) }
        } catch (_: Throwable) {
        } finally { zx.reset() }
    }

    /** Centre-crops the preview into this view, in any screen rotation. */
    private fun transform() {
        val vw = tv.width.toFloat(); val vh = tv.height.toFloat()
        if (vw <= 0 || vh <= 0) return
        @Suppress("DEPRECATION")
        val rot = (context.getSystemService(WindowManager::class.java)?.defaultDisplay?.rotation) ?: Surface.ROTATION_0
        val m = Matrix()
        val pw = previewSize.width.toFloat(); val ph = previewSize.height.toFloat()
        if (rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270) {
            val view = RectF(0f, 0f, vw, vh)
            val bufR = RectF(0f, 0f, ph, pw)
            bufR.offset(view.centerX() - bufR.centerX(), view.centerY() - bufR.centerY())
            m.setRectToRect(view, bufR, Matrix.ScaleToFit.FILL)
            val s = max(vh / ph, vw / pw)
            m.postScale(s, s, view.centerX(), view.centerY())
            m.postRotate(90f * (rot - 2), view.centerX(), view.centerY())
        } else {
            // Portrait: the camera image is ph x pw (rotated); crop it to fill the view.
            val a = ph / pw
            if (vw / vh > a) m.setScale(1f, (vw / a) / vh, vw / 2, vh / 2)
            else m.setScale((vh * a) / vw, 1f, vw / 2, vh / 2)
            if (rot == Surface.ROTATION_180) m.postRotate(180f, vw / 2, vh / 2)
        }
        tv.setTransform(m)
    }
}
