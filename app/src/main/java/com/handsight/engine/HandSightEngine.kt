package com.handsight.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.opengl.EGL14
import android.opengl.EGLSurface
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.util.Log
import android.view.Surface
import androidx.camera.core.ImageProxy
import androidx.lifecycle.LifecycleOwner
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import com.handsight.engine.ai.HandDetector
import com.handsight.engine.camera.CameraSource
import com.handsight.engine.core.Crop
import com.handsight.engine.core.Detection
import com.handsight.engine.core.EngineStatus
import com.handsight.engine.core.ExposureBrain
import com.handsight.engine.core.GestureEvent
import com.handsight.engine.core.HandPose
import com.handsight.engine.core.HandSightConfig
import com.handsight.engine.core.HandSightListener
import com.handsight.engine.core.HandState
import com.handsight.engine.core.Handedness
import com.handsight.engine.core.Meter
import com.handsight.engine.core.MotionGesture
import com.handsight.engine.core.PROFILES
import com.handsight.engine.core.ParamBuilder
import com.handsight.engine.core.Pt
import com.handsight.engine.core.QualityMode
import com.handsight.engine.core.RateCounter
import com.handsight.engine.core.RescueSearch
import com.handsight.engine.core.ShaderParams
import com.handsight.engine.core.SmartZoom
import com.handsight.engine.core.Track
import com.handsight.engine.core.Tracker
import com.handsight.engine.gl.EglCore
import com.handsight.engine.gl.EnhanceRenderer
import com.handsight.engine.ui.HandSightView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * HandSight hand-tracking engine.
 *
 * Threads (nothing heavy ever runs on the UI thread):
 *  - GL thread  : camera frames (CameraX analyzer runs here) → GPU upload → async exposure meter →
 *                 detector pass + read-back → enhanced view pass → eglSwapBuffers
 *  - AI thread  : MediaPipe HandLandmarker (GPU delegate, CPU fallback), pipelined
 *  - UI thread  : HandOverlayView draws the predicted skeleton at the display refresh rate (60/90/120 Hz)
 *
 * Usage:
 *   val engine = HandSightEngine(context)
 *   engine.listener = object : HandSightListener { override fun onGesture(e: GestureEvent) { ... } }
 *   engine.attachView(handSightView)      // optional: enhanced camera view + skeleton overlay
 *   engine.start(lifecycleOwner)          // needs CAMERA permission
 *   ... engine.release() when done
 */
class HandSightEngine(context: Context, val config: HandSightConfig = HandSightConfig()) {

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    @Volatile var listener: HandSightListener? = null

    private val glThread = HandlerThread("HandSight-GL", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val gl = Handler(glThread.looper)
    private val glExecutor = Executor { gl.post(it) }

    // ---- GL-thread state
    private var egl: EglCore? = null
    private var renderer: EnhanceRenderer? = null
    private var window: EGLSurface = EGL14.EGL_NO_SURFACE
    private var windowSurface: Surface? = null
    private var fallbackSurface: Surface? = null
    private var surfW = 0
    private var surfH = 0
    @Volatile var glOk = false; private set
    @Volatile private var released = false

    // ---- core
    private val pendingEvents = ArrayList<GestureEvent>()
    private val pendingPoses = ArrayList<Pair<HandState, HandPose>>()
    private val camRate = RateCounter()
    private val aiRate = RateCounter()
    private val screenRate = RateCounter()
    @Volatile var imgAge = 0.0; private set
    private val trackerEnv = object : Tracker.Env {
        override val config get() = this@HandSightEngine.config
        override val aiFps get() = aiRate.value
        override val imgAge get() = this@HandSightEngine.imgAge
        override fun now() = System.nanoTime() / 1e9
        override fun emit(g: MotionGesture, track: Track?) {   // called with the tracker lock held
            pendingEvents.add(GestureEvent(g, track?.id, track?.label ?: Handedness.UNKNOWN, System.nanoTime()))
        }
        override fun poseChanged(track: Track, previous: HandPose) { pendingPoses.add(track.toState(false) to previous) }
    }
    /** Lock this object when reading tracker state from another thread. */
    val tracker = Tracker(trackerEnv)
    private val brain = ExposureBrain(config)
    private val zoom = SmartZoom()
    private val search = RescueSearch()
    private val detector = HandDetector(app, DetectorCallback())
    private val camera = CameraSource(app, config, glExecutor, ::onFrame) { info ->
        main.post {
            if (info.fellBack) listener?.onMessage("No front camera found, so it switched to the back camera.", false)
            view?.onCameraInfo(info.front)
        }
    }

    // ---- per-frame scratch (GL thread)
    private val detParams = ShaderParams()
    private val viewParams = ShaderParams()
    private val meterParams = ShaderParams()
    private val handsBuf = FloatArray(8)
    private val viewHands = FloatArray(8)
    @Volatile var frameW = 0; private set
    @Volatile var frameH = 0; private set
    @Volatile var detW = 0; private set
    @Volatile var detH = 0; private set
    @Volatile private var gen = 0
    private var lastCamT = 0.0
    private var lastSendT = 0.0
    private var lastMeterT = 0.0
    @Volatile var lastCrop = Crop(); private set
    @Volatile var lastProfile = 0; private set
    private var glMs = 0f
    @Volatile private var message: String? = null

    // ---- quality (view surface size, detector size)
    private class Level(val name: String, val view: Int, val det: Int)
    private val levels = arrayOf(Level("Ultra", 1280, 640), Level("High", 1024, 640), Level("Balanced", 854, 512), Level("Speed", 640, 448))
    @Volatile private var level = startLevel()
    @Volatile private var sizeDirty = true
    private var qGood = 0
    private var qLastEval = 0.0
    private var maxScreenFps = 0f

    private var view: HandSightView? = null
    private var owner: LifecycleOwner? = null
    private var displayRotation = Surface.ROTATION_0

    init { gl.post { initGl() } }

    private fun startLevel() = when (config.quality) { QualityMode.QUALITY -> 0; QualityMode.SPEED -> 3; else -> 1 }

    private fun initGl() {
        try {
            val e = EglCore(); val r = EnhanceRenderer(); r.init()
            egl = e; renderer = r; glOk = true
        } catch (t: Throwable) {
            Log.w(TAG, "OpenGL ES 3 unavailable, using the plain (non-enhanced) path", t)
            glOk = false
        }
    }

    // ======================================================================= public API

    /** Connect the camera view + overlay (optional — the engine also runs headless for gesture input). */
    fun attachView(v: HandSightView) { view = v; v.bind(this) }

    fun detachView() { view?.unbind(); view = null }

    /** Start camera + AI. Requires the CAMERA permission to be granted already. */
    fun start(owner: LifecycleOwner) {
        this.owner = owner
        displayRotation = view?.display?.rotation ?: Surface.ROTATION_0
        detector.configure(tracker.tune.options(config))
        camera.start(owner, displayRotation)
    }

    fun stop() { camera.stop() }

    /** Free everything (camera, GL, AI thread). The engine can't be restarted afterwards. */
    fun release() {
        released = true
        camera.stop()
        detector.release()
        gl.post {
            runCatching { renderer?.release() }
            val e = egl
            if (e != null) { if (window != EGL14.EGL_NO_SURFACE) runCatching { e.releaseSurface(window) }; runCatching { e.release() } }
            egl = null; renderer = null; window = EGL14.EGL_NO_SURFACE
            glThread.quitSafely()
        }
    }

    fun switchCamera() {
        config.facing = if (camera.isFront) com.handsight.engine.core.CameraFacing.BACK else com.handsight.engine.core.CameraFacing.FRONT
        restartCamera()
    }

    /** Call after changing [config]. Restarts the camera / AI only if their settings changed. */
    fun applyConfig(cameraChanged: Boolean = false) {
        if (cameraChanged) restartCamera()
        level = startLevel(); sizeDirty = true
        tracker.tune.reset()
        detector.configure(tracker.tune.options(config))
        if (!config.hardwareExposure || !config.enhance) camera.exposure.reset()
        main.post { view?.requestLayout() }
    }

    private fun restartCamera() {
        displayRotation = view?.display?.rotation ?: displayRotation
        detector.flush()
        camera.restart(displayRotation)
    }

    /** Hands at the last AI result. */
    fun currentHands(): List<HandState> = synchronized(tracker) { tracker.tracks.map { it.toState(false) } }

    /** Hands predicted for [timeNanos] (System.nanoTime / Choreographer frame time): use for drawing at 120 Hz. */
    fun predictedHands(timeNanos: Long): List<HandState> {
        val now = timeNanos / 1e9
        return synchronized(tracker) { tracker.tracks.map { it.predictAt(now - imgAge, now); it.toState(true) } }
    }

    fun setDebugBitmapEnabled(on: Boolean) { detector.wantDebugBitmap = on }
    /** Latest detector input ("what the AI sees"), refreshed ~6×/s while enabled. */
    fun debugBitmap(): Bitmap? = detector.debugBitmap

    fun resetStats() { tracker.stats.reset() }

    val isFrontCamera get() = camera.isFront

    fun status(): EngineStatus {
        val st = brain.stats
        val o = detector.options
        val crop = lastCrop
        return EngineStatus(
            cameraFps = camRate.value, aiFps = aiRate.value, screenFps = screenRate.value,
            inferenceMs = detector.inferMs, latencyMs = detector.latencyMs, delegate = detector.delegate.ifEmpty { "…" },
            trackLock = tracker.stats.lock(), drops = tracker.stats.drops, rescued = tracker.stats.rescued, ghosts = tracker.stats.ghosts,
            longestLockSec = tracker.stats.longest.toFloat(), scene = brain.scene, softwareEv = brain.ev, neededEv = brain.evNeedS,
            handLuma = brain.handY, sceneMean = st?.mean ?: 0f, clipped = st?.clip ?: 0f,
            hardwareComp = if (camera.exposure.compSupported) camera.exposure.compEv else null, hardwareDesc = camera.exposure.describe(),
            frameWidth = frameW, frameHeight = frameH, detectorWidth = detW, detectorHeight = detH,
            cropZoom = 1f / max(crop.s, 0.01f), profile = PROFILES[lastProfile].name, searching = search.active,
            thresholds = if (o != null) "%.2f / %.2f / %.2f".format(o.minDetection, o.minPresence, o.minTracking) else "—",
            qualityLevel = levels[level].name + if (config.quality == QualityMode.AUTO) " (auto)" else "",
            renderer = if (glOk) "OpenGL ES 3" else "Canvas fallback", facingFront = camera.isFront, message = message
        )
    }

    // ======================================================================= view plumbing

    /** From HandSightView (main thread). Blocks briefly on destroy so EGL lets go of the surface first. */
    fun setDisplaySurface(surface: Surface?, w: Int, h: Int) {
        val latch = CountDownLatch(1)
        gl.post {
            try {
                val e = egl
                if (e != null && window != EGL14.EGL_NO_SURFACE && (surface == null || surface !== windowSurface)) {
                    e.releaseSurface(window); window = EGL14.EGL_NO_SURFACE; windowSurface = null
                }
                if (e != null && glOk && surface != null && surface.isValid && window == EGL14.EGL_NO_SURFACE) {
                    window = e.createWindowSurface(surface); windowSurface = surface; e.makeCurrent(window)
                }
                fallbackSurface = if (glOk) null else surface
                surfW = w; surfH = h
            } catch (t: Throwable) { Log.w(TAG, "surface", t) } finally { latch.countDown() }
        }
        if (surface == null) latch.await(700, TimeUnit.MILLISECONDS)
    }

    /** Called by the overlay on every vsync: counts screen fps and runs the auto-quality controller. */
    fun onScreenFrame(timeNanos: Long) {
        val now = timeNanos / 1e9
        screenRate.tick(now)
        val s = screenRate.value
        if (s > maxScreenFps) maxScreenFps = minOf(144f, s)
        if (config.quality != QualityMode.AUTO || now - qLastEval < 2.5 || s == 0f) return
        qLastEval = now
        val target = max(55f, maxScreenFps * 0.92f)
        val camBudget = 1000f / max(camRate.value, 15f)
        if ((s < target * 0.8f || glMs > camBudget * 0.85f) && level < 3) { level++; qGood = 0; sizeDirty = true }
        else if (s > target * 0.97f && glMs < camBudget * 0.5f) { if (++qGood >= 4 && level > 1) { level--; qGood = 0; sizeDirty = true } }
        else qGood = 0
    }

    /** Snapshot for drawing at render time (overlay). */
    class DrawHand {
        @JvmField var id = 0
        @JvmField var label = Handedness.UNKNOWN
        @JvmField var pose = HandPose.NONE
        @JvmField var conf = 0f
        @JvmField var coast = false
        @JvmField var pinch = 0f
        @JvmField var pinchOn = false
        @JvmField var size = 0.1f
        @JvmField val ext = FloatArray(5)
        @JvmField val pts = FloatArray(42)
    }
    class DrawFrame {
        val hands = ArrayList<DrawHand>()
        private val pool = ArrayList<DrawHand>()
        @JvmField val crop = Crop()
        @JvmField val ellipses = FloatArray(8)
        @JvmField var ellipseCount = 0
        @JvmField var searching = false
        @JvmField var profile = ""
        internal fun obtain(i: Int): DrawHand { while (pool.size <= i) pool.add(DrawHand()); return pool[i] }
    }

    fun fillDrawFrame(timeNanos: Long, out: DrawFrame) {
        val now = timeNanos / 1e9; val tr = now - imgAge
        out.hands.clear()
        synchronized(tracker) {
            for ((i, k) in tracker.tracks.withIndex()) {
                k.predictAt(tr, now)
                val d = out.obtain(i)
                d.id = k.id; d.label = k.label; d.pose = k.cur; d.conf = k.conf; d.coast = k.state == Track.State.COAST
                d.pinch = k.feat.pinch; d.pinchOn = k.pinchOn; d.size = k.size
                k.feat.ext.copyInto(d.ext)
                for (j in 0 until 21) { d.pts[j * 2] = k.draw[j].x; d.pts[j * 2 + 1] = k.draw[j].y }
                out.hands.add(d)
            }
            if (config.debugOverlay) out.ellipseCount = tracker.maskEllipses(tr, out.ellipses)
        }
        out.crop.set(lastCrop); out.searching = search.active; out.profile = PROFILES[lastProfile].name
    }

    val twoHandZoom: Float? get() = if (tracker.twoHandActive) tracker.twoHandRatio else null

    // ======================================================================= frame pipeline (GL thread)

    private fun onFrame(proxy: ImageProxy) {
        var closed = false
        try {
            if (released) return
            val t0 = System.nanoTime()
            val tf = t0 / 1e9
            camRate.tick(tf)
            val w = proxy.width; val h = proxy.height
            ensureSizes(w, h)
            lastCamT = tf
            val mirror = camera.isFront
            val r = renderer
            if (glOk && r != null) {
                val plane = proxy.planes[0]
                r.upload(plane.buffer, plane.rowStride, w, h)
                proxy.close(); closed = true
                r.meterPoll()?.let { consumeMeter(it, r.meterW, r.meterH, tf) }
                if (!r.meterPending) r.meterKick(ParamBuilder.meter(meterParams, mirror))
                if (detector.canAccept(System.nanoTime(), 1000f / max(camRate.value, 10f))) prepareDetector(r, tf, mirror)
                drawView(r, tf, mirror)
            } else {
                val bmp = proxy.toBitmap()
                proxy.close(); closed = true
                fallbackFrame(bmp, tf, mirror)
            }
            val doneNs = System.nanoTime()
            glMs = glMs * 0.9f + (doneNs - t0) / 1e6f * 0.1f
            imgAge += ((doneNs / 1e9 - tf).coerceIn(0.0, 0.25) - imgAge) * 0.1
        } catch (t: Throwable) {
            Log.e(TAG, "frame", t)
        } finally {
            if (!closed) runCatching { proxy.close() }
        }
    }

    private fun ensureSizes(w: Int, h: Int) {
        if (w == frameW && h == frameH && !sizeDirty) return
        val newVideo = w != frameW || h != frameH
        sizeDirty = false
        val lv = levels[level]
        val longSide = max(w, h).toFloat()
        val ds = minOf(1f, lv.det / longSide)
        detW = (w * ds).roundToInt() and 1.inv(); detH = (h * ds).roundToInt() and 1.inv()
        val vs = minOf(1f, lv.view / longSide)
        val vw = (w * vs).roundToInt(); val vh = (h * vs).roundToInt()
        renderer?.ensureFrame(w, h)
        if (newVideo) {
            frameW = w; frameH = h
            synchronized(tracker) { tracker.aspect = h.toFloat() / w; tracker.reset(); zoom.force(Crop.FULL) }
            gen++
            detector.flush()
        }
        main.post { view?.setFrameSize(w, h, vw, vh) }
    }

    private fun consumeMeter(px: ByteBuffer, mw: Int, mh: Int, tf: Double) {
        val pts = synchronized(tracker) { tracker.meterPoints(tf) }
        val st = Meter.analyze(px, mw, mh, pts)
        val dt = (tf - lastMeterT).coerceIn(0.005, 0.25); lastMeterT = tf
        brain.update(st, dt, tf)
        val lead = synchronized(tracker) { tracker.firstLive()?.palm?.copy() }
        camera.exposure.update(tf, brain.evNeedS, lead, config.hardwareExposure && config.enhance)
    }

    private fun planDetector(tf: Double): Triple<RescueSearch.Plan, Crop, Pair<Int, Float>> {
        val dt = (tf - lastSendT).coerceIn(0.001, 0.25); lastSendT = tf
        synchronized(tracker) {
            val plan = search.plan(tf, tracker, config, brain.scene)
            val crop = (plan.crop?.let { zoom.force(it) } ?: zoom.update(dt, tf, tracker, config)).copy()
            val n = tracker.maskEllipses(tf, handsBuf)
            val lod = ParamBuilder.trackLod(tracker, crop, detW, detH)
            return Triple(plan, crop, n to lod)
        }
    }

    private fun prepareDetector(r: EnhanceRenderer, tf: Double, mirror: Boolean) {
        val slot = detector.obtainSlot(detW, detH) ?: return
        val (plan, crop, nl) = planDetector(tf)
        ParamBuilder.detector(detParams, brain, config, PROFILES[plan.profile], crop, mirror, search.active, handsBuf, nl.first, nl.second)
        r.renderDetector(detParams, detW, detH, slot.buf)
        slot.meta = HandDetector.FrameMeta(tf, crop, plan.profile, search.active, gen, mirror)
        lastCrop = crop; lastProfile = plan.profile
        detector.submit(slot)
    }

    private fun drawView(r: EnhanceRenderer, tf: Double, mirror: Boolean) {
        val e = egl ?: return
        if (window == EGL14.EGL_NO_SURFACE) return
        if (!e.makeCurrent(window)) return
        val n = synchronized(tracker) { tracker.maskEllipses(tf, viewHands) }
        ParamBuilder.view(viewParams, brain, config, mirror, viewHands, n)
        val sz = e.querySize(window)
        r.renderView(viewParams, if (sz[0] > 0) sz[0] else surfW, if (sz[1] > 0) sz[1] else surfH)
        e.swap(window)
    }

    // ---- fallback without OpenGL ES 3: plain frames, no enhancement
    private var fbMeter: Bitmap? = null
    private var fbMeterBuf: ByteBuffer? = null
    private var fbDet: Bitmap? = null
    private val fbPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private fun fallbackFrame(bmp: Bitmap, tf: Double, mirror: Boolean) {
        val w = bmp.width; val h = bmp.height
        val mw = max(8, (w * 64f / max(w, h)).roundToInt()); val mh = max(8, (h * 64f / max(w, h)).roundToInt())
        if (fbMeter?.width != mw || fbMeter?.height != mh) { fbMeter = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888); fbMeterBuf = ByteBuffer.allocateDirect(mw * mh * 4).order(ByteOrder.nativeOrder()) }
        drawMirrored(bmp, fbMeter!!, Crop.FULL, mirror)
        fbMeterBuf!!.clear(); fbMeter!!.copyPixelsToBuffer(fbMeterBuf!!); fbMeterBuf!!.rewind()
        consumeMeter(fbMeterBuf!!, mw, mh, tf)
        if (detector.canAccept(System.nanoTime(), 1000f / max(camRate.value, 10f))) {
            val slot = detector.obtainSlot(detW, detH)
            if (slot != null) {
                val (plan, crop, _) = planDetector(tf)
                if (fbDet?.width != detW || fbDet?.height != detH) fbDet = Bitmap.createBitmap(detW, detH, Bitmap.Config.ARGB_8888)
                drawMirrored(bmp, fbDet!!, crop, mirror)
                slot.buf.clear(); fbDet!!.copyPixelsToBuffer(slot.buf); slot.buf.rewind()
                slot.meta = HandDetector.FrameMeta(tf, crop, plan.profile, search.active, gen, mirror)
                lastCrop = crop; lastProfile = plan.profile
                detector.submit(slot)
            }
        }
        val s = fallbackSurface
        if (s != null && s.isValid) {
            val c = runCatching { s.lockHardwareCanvas() }.getOrNull() ?: return
            try { drawMirrored(bmp, null, Crop.FULL, mirror, c, c.width, c.height) } finally { s.unlockCanvasAndPost(c) }
        }
    }

    private fun drawMirrored(src: Bitmap, dst: Bitmap?, crop: Crop, mirror: Boolean, canvas: Canvas? = null, cw: Int = 0, ch: Int = 0) {
        val c = canvas ?: Canvas(dst!!)
        val tw = (dst?.width ?: cw).toFloat(); val th = (dst?.height ?: ch).toFloat()
        val m = Matrix()
        // display-space crop -> source pixels (mirrored for the front camera)
        val sx = tw / (crop.s * src.width); val sy = th / (crop.s * src.height)
        if (mirror) { m.setScale(-sx, sy); m.postTranslate((1f - crop.x) * src.width * sx, -crop.y * src.height * sy) }
        else { m.setScale(sx, sy); m.postTranslate(-crop.x * src.width * sx, -crop.y * src.height * sy) }
        c.drawBitmap(src, m, fbPaint)
    }

    // ======================================================================= AI results (AI thread)

    private inner class DetectorCallback : HandDetector.Callback {
        override fun onReady(delegate: String) { message = null; main.post { listener?.onMessage("Hand AI ready ($delegate)", false) } }

        override fun onError(message: String) { this@HandSightEngine.message = message; main.post { listener?.onMessage(message, true) } }

        override fun onResult(result: HandLandmarkerResult, meta: HandDetector.FrameMeta) {
            if (meta.gen != gen) return
            val aspect = tracker.aspect
            val c = meta.crop
            val lms = result.landmarks(); val wls = result.worldLandmarks(); val hs = result.handedness()
            val dets = ArrayList<Detection>(lms.size)
            for (i in lms.indices) {
                val l = lms[i]
                if (l.size < 21) continue
                val lm = Array(21) { j -> val p = l[j]; Pt(c.x + p.x() * c.s, c.y + p.y() * c.s, p.z() * c.s) }
                val wl = wls.getOrNull(i)?.takeIf { it.size >= 21 }?.let { w -> Array(21) { j -> Pt(w[j].x(), w[j].y(), w[j].z()) } } ?: lm
                val cat = hs.getOrNull(i)?.firstOrNull()
                var label = if (cat?.categoryName() == "Left") Handedness.LEFT else Handedness.RIGHT
                // MediaPipe labels assume a mirrored (selfie) image; un-mirrored back-camera frames are swapped
                if (!meta.mirror) label = if (label == Handedness.LEFT) Handedness.RIGHT else Handedness.LEFT
                if (config.swapHandedness) label = if (label == Handedness.LEFT) Handedness.RIGHT else Handedness.LEFT
                dets.add(Detection(lm, wl, label, cat?.score() ?: 0.5f).computeGeometry(aspect))
            }
            val hands: List<HandState>
            val events: List<GestureEvent>
            val poses: List<Pair<HandState, HandPose>>
            val live: Boolean
            val tuneChanged: Boolean
            synchronized(tracker) {
                val dt = (meta.t - (if (tracker.lastT > 0) tracker.lastT else meta.t - 1 / 30.0)).coerceIn(1 / 240.0, 0.25)
                tracker.lastT = meta.t
                val hadLive = tracker.liveCount() > 0
                tracker.update(dets, meta.t, dt)
                live = tracker.liveCount() > 0
                if (!hadLive && meta.searching && live) search.found(meta.profile, brain.scene)
                val coastNonEdge = tracker.tracks.any { it.state == Track.State.COAST && !it.leaving }
                tracker.stats.aiFrame(meta.t, live, !live && coastNonEdge)
                tuneChanged = tracker.tune.onAiFrame(meta.t, dt, live, config.autoTune)
                hands = tracker.tracks.map { it.toState(false) }
                events = ArrayList(pendingEvents); pendingEvents.clear()
                poses = ArrayList(pendingPoses); pendingPoses.clear()
            }
            aiRate.tick(System.nanoTime() / 1e9)
            // apply new thresholds only while no hand is tracked (re-creating the model resets its tracking)
            if (!live && (tuneChanged || detector.options != tracker.tune.options(config))) {
                val want = tracker.tune.options(config)
                if (want != detector.options) detector.configure(want)
            }
            val l = listener ?: return
            main.post {
                l.onHands(hands)
                for ((h, prev) in poses) l.onPoseChanged(h, prev)
                for (e in events) l.onGesture(e)
            }
        }
    }

    companion object { private const val TAG = "HandSight" }
}
