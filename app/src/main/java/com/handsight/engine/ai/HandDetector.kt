package com.handsight.engine.ai

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import com.handsight.engine.core.AiDelegate
import com.handsight.engine.core.Crop
import com.handsight.engine.core.DetectorOptions
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max

/**
 * MediaPipe HandLandmarker on its own high-priority thread (VIDEO mode, we control every frame).
 * Pipelining: one frame in flight + one queued just before the current inference should finish,
 * so the AI never idles waiting for the camera, and never works on stale frames.
 */
class HandDetector(private val context: Context, private val callback: Callback) {

    interface Callback {
        fun onResult(result: HandLandmarkerResult, meta: FrameMeta)
        fun onReady(delegate: String)
        fun onError(message: String)
    }

    /** Frame bookkeeping: capture time (s), crop used, rescue profile, camera generation. */
    class FrameMeta(val t: Double, val crop: Crop, val profile: Int, val searching: Boolean, val gen: Int, val mirror: Boolean) { var sentNs = 0L }

    inner class Slot internal constructor() {
        var buf: ByteBuffer = ByteBuffer.allocateDirect(4)
        var w = 0; var h = 0
        var meta: FrameMeta? = null
        internal var bitmap: Bitmap? = null
        fun ensure(w: Int, h: Int) {
            if (buf.capacity() < w * h * 4) buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            this.w = w; this.h = h
        }
    }

    private val thread = HandlerThread("HandSight-AI", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)
    private val lock = Any()
    private val free = ArrayDeque<Slot>().apply { repeat(3) { add(Slot()) } }
    private val queue = ArrayDeque<Slot>()
    @Volatile private var processingSinceNs = 0L
    private var landmarker: HandLandmarker? = null
    private var lastTs = 0L
    private var fails = 0
    @Volatile var ready = false; private set
    @Volatile var delegate = ""; private set
    @Volatile var options: DetectorOptions? = null; private set
    @Volatile var inferMs = 0f; private set
    @Volatile var latencyMs = 0f; private set
    @Volatile var wantDebugBitmap = false
    @Volatile var debugBitmap: Bitmap? = null; private set
    private var lastDebugNs = 0L

    /** (Re)create the landmarker. Runs on the AI thread; clears MediaPipe's internal tracking state. */
    fun configure(opts: DetectorOptions) {
        handler.post {
            if (opts == options && landmarker != null) return@post
            ready = false
            runCatching { landmarker?.close() }
            landmarker = null
            val first = if (opts.delegate == AiDelegate.GPU) Delegate.GPU else Delegate.CPU
            try {
                landmarker = create(opts, first); delegate = first.name
            } catch (e: Throwable) {
                if (first == Delegate.GPU) {
                    Log.w(TAG, "GPU delegate failed, falling back to CPU", e)
                    try { landmarker = create(opts, Delegate.CPU); delegate = "CPU" }
                    catch (e2: Throwable) { callback.onError(describe(e2, opts)); return@post }
                } else { callback.onError(describe(e, opts)); return@post }
            }
            options = opts; fails = 0; ready = true
            callback.onReady(delegate)
        }
    }

    private fun describe(e: Throwable, opts: DetectorOptions): String {
        val m = e.message ?: e.javaClass.simpleName
        return if (m.contains("asset", true) || m.contains("not found", true) || m.contains("open", true))
            "Hand model missing: put ${opts.modelAssetPath} in app/src/main/assets ($m)"
        else "Hand AI failed to start: $m"
    }

    private fun create(opts: DetectorOptions, d: Delegate): HandLandmarker {
        val base = BaseOptions.builder().setModelAssetPath(opts.modelAssetPath).setDelegate(d).build()
        val o = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(base)
            .setRunningMode(RunningMode.VIDEO)
            .setNumHands(opts.numHands)
            .setMinHandDetectionConfidence(opts.minDetection)
            .setMinHandPresenceConfidence(opts.minPresence)
            .setMinTrackingConfidence(opts.minTracking)
            .build()
        val lm = HandLandmarker.createFromOptions(context, o)
        // warm-up: catches GPU delegates that construct fine but fail on first run
        val warm = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF808080.toInt()) }
        lastTs += 1
        lm.detectForVideo(BitmapImageBuilder(warm).build(), lastTs)
        return lm
    }

    /** Should the render thread prepare a detector frame now? */
    fun canAccept(nowNs: Long, cameraIntervalMs: Float): Boolean {
        if (!ready) return false
        synchronized(lock) {
            if (queue.isNotEmpty() || free.isEmpty()) return false
            val since = processingSinceNs
            if (since == 0L) return true
            return (nowNs - since) / 1e6f >= max(0f, inferMs - cameraIntervalMs * 1.2f)
        }
    }

    fun obtainSlot(w: Int, h: Int): Slot? = synchronized(lock) { free.removeFirstOrNull() }?.also { it.ensure(w, h) }

    fun recycle(slot: Slot) = synchronized(lock) { free.addLast(slot) }

    fun submit(slot: Slot) {
        slot.meta?.sentNs = System.nanoTime()
        synchronized(lock) { queue.addLast(slot) }
        handler.post(::drain)
    }

    private fun drain() {
        while (true) {
            val slot = synchronized(lock) { queue.removeFirstOrNull() } ?: return
            process(slot)
        }
    }

    private fun process(slot: Slot) {
        val lm = landmarker
        val meta = slot.meta
        if (lm == null || meta == null || !ready) { recycle(slot); return }
        processingSinceNs = System.nanoTime()
        try {
            var bmp = slot.bitmap
            if (bmp == null || bmp.width != slot.w || bmp.height != slot.h) {
                bmp?.recycle()
                bmp = Bitmap.createBitmap(slot.w, slot.h, Bitmap.Config.ARGB_8888); slot.bitmap = bmp
            }
            slot.buf.rewind()
            bmp!!.copyPixelsFromBuffer(slot.buf)          // RGBA bytes == ARGB_8888 memory layout
            val ts = max(lastTs + 1, (meta.t * 1000).toLong()); lastTs = ts
            val t0 = System.nanoTime()
            val r = lm.detectForVideo(BitmapImageBuilder(bmp).build(), ts)
            val ms = (System.nanoTime() - t0) / 1e6f
            inferMs = if (inferMs == 0f) ms else inferMs * 0.85f + ms * 0.15f
            val lat = (System.nanoTime() - meta.sentNs) / 1e6f
            latencyMs = if (latencyMs == 0f) lat else latencyMs * 0.85f + lat * 0.15f
            fails = 0
            if (wantDebugBitmap && System.nanoTime() - lastDebugNs > 150_000_000L) { lastDebugNs = System.nanoTime(); debugBitmap = bmp.copy(Bitmap.Config.ARGB_8888, false) }
            callback.onResult(r, meta)
        } catch (e: Throwable) {
            Log.w(TAG, "detect failed", e)
            if (++fails > 3 && delegate == "GPU") {
                val o = options
                if (o != null) { options = null; configure(o.copy(delegate = AiDelegate.CPU)); callback.onError("GPU AI failed, switched to CPU") }
            }
        } finally {
            processingSinceNs = 0L
            recycle(slot)
        }
    }

    /** Drop queued frames (camera switch / resize). */
    fun flush() = synchronized(lock) { while (queue.isNotEmpty()) free.addLast(queue.removeFirst()) }

    fun release() {
        handler.post {
            ready = false
            runCatching { landmarker?.close() }
            landmarker = null
            thread.quitSafely()
        }
    }

    companion object { private const val TAG = "HandSight.AI" }
}
