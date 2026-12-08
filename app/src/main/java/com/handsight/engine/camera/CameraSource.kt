package com.handsight.engine.camera

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.util.Log
import android.util.Range
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.handsight.engine.core.CameraFacing
import com.handsight.engine.core.HandSightConfig
import com.handsight.engine.core.Pt
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * CameraX source: upright RGBA frames (CameraX does the rotation), front camera first with back fallback,
 * highest AE frame-rate range up to the requested fps, no video stabilization (it adds latency and crops).
 */
class CameraSource(
    private val context: Context,
    private val cfg: HandSightConfig,
    private val analyzerExecutor: Executor,
    private val onFrame: (ImageProxy) -> Unit,
    private val onInfo: (Info) -> Unit
) {
    class Info(val front: Boolean, val fellBack: Boolean, val fpsRange: Range<Int>?, val label: String)

    var camera: Camera? = null; private set
    var analysis: ImageAnalysis? = null; private set
    var isFront = true; private set
    var sensorRotation = 0; private set
    private var provider: ProcessCameraProvider? = null
    private var owner: LifecycleOwner? = null
    val exposure = HardwareExposure()

    fun start(owner: LifecycleOwner, displayRotation: Int) {
        this.owner = owner
        val f = ProcessCameraProvider.getInstance(context)
        f.addListener({
            try { provider = f.get(); bind(displayRotation) }
            catch (e: Exception) { Log.e(TAG, "camera provider", e) }
        }, ContextCompat.getMainExecutor(context))
    }

    fun restart(displayRotation: Int) { if (provider != null) bind(displayRotation) }

    fun stop() {
        try { provider?.unbindAll() } catch (e: Exception) { Log.w(TAG, "unbind", e) }
        camera = null; analysis = null
    }

    @SuppressLint("RestrictedApi")
    @OptIn(markerClass = [ExperimentalCamera2Interop::class])
    private fun bind(displayRotation: Int) {
        val p = provider ?: return
        val lo = owner ?: return
        p.unbindAll()
        val wantFront = cfg.facing == CameraFacing.FRONT
        val hasFront = runCatching { p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) }.getOrDefault(false)
        val hasBack = runCatching { p.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) }.getOrDefault(false)
        val useFront = if (wantFront) hasFront || !hasBack else !hasBack && hasFront
        val selector = if (useFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        val fellBack = wantFront != useFront
        val info = p.availableCameraInfos.firstOrNull { selector.filter(listOf(it)).isNotEmpty() }
        // frame-rate: the highest AE range whose upper bound <= requested; prefer a high lower bound (less motion blur)
        var range: Range<Int>? = null
        if (info != null) {
            val ranges = runCatching { Camera2CameraInfo.from(info).getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) }.getOrNull()
            if (ranges != null && ranges.isNotEmpty()) {
                val want = cfg.targetFps
                val maxUpper = ranges.filter { it.upper <= want }.maxOfOrNull { it.upper } ?: ranges.minOf { it.upper }
                range = ranges.filter { it.upper == maxUpper }.minByOrNull { abs(it.lower - maxUpper / 2) }
            }
            sensorRotation = runCatching { info.getSensorRotationDegrees(displayRotation) }.getOrDefault(0)
        }
        val long = cfg.resolution.coerceIn(480, 1920)
        val target = Size(long, long * 9 / 16)
        val builder = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(ResolutionStrategy(target, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                    .build()
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setOutputImageRotationEnabled(true)
            .setTargetRotation(displayRotation)
        val ext = Camera2Interop.Extender(builder)
        if (range != null) ext.setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, range)
        ext.setCaptureRequestOption(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        val a = builder.build()
        a.setAnalyzer(analyzerExecutor) { onFrame(it) }
        try {
            camera = p.bindToLifecycle(lo, selector, a)
            analysis = a; isFront = useFront
            exposure.attach(camera!!, a, sensorRotation, useFront)
            onInfo(Info(useFront, fellBack, range, if (useFront) "Front" else "Back"))
        } catch (e: Exception) {
            Log.e(TAG, "bind failed", e)
            camera = null; analysis = null
        }
    }

    companion object { private const val TAG = "HandSight.Camera" }
}

/**
 * Drives the camera's own auto-exposure from the hand: exposure compensation toward the hand's needed EV,
 * and an AE metering point on the palm. Rate-limited so it never fights the software exposure.
 */
class HardwareExposure {
    private var camera: Camera? = null
    private var analysis: ImageAnalysis? = null
    private var rotation = 0
    private var mirror = true
    @Volatile var compSupported = false; private set
    @Volatile var meteringSupported = true; private set
    private var stepEv = 1f / 3f
    private var minIdx = 0
    private var maxIdx = 0
    @Volatile var index = 0; private set
    @Volatile private var busy = false
    private var last = 0.0
    private var lastPoi = 0.0
    private var poi: Pt? = null

    val compEv get() = index * stepEv

    fun attach(cam: Camera, a: ImageAnalysis, sensorRotation: Int, front: Boolean) {
        camera = cam; analysis = a; rotation = sensorRotation; mirror = front
        val st = cam.cameraInfo.exposureState
        compSupported = st.isExposureCompensationSupported
        if (compSupported) {
            stepEv = st.exposureCompensationStep.toFloat().takeIf { it > 0f } ?: (1f / 3f)
            minIdx = st.exposureCompensationRange.lower; maxIdx = st.exposureCompensationRange.upper
        }
        index = 0; busy = false; poi = null; last = 0.0; lastPoi = 0.0; meteringSupported = true
        if (compSupported) runCatching { cam.cameraControl.setExposureCompensationIndex(0) }
    }

    fun describe(): String {
        if (camera == null) return "No camera yet"
        val f = ArrayList<String>()
        if (compSupported) f.add("EV comp %.1f…%.1f".format(minIdx * stepEv, maxIdx * stepEv))
        if (meteringSupported) f.add("hand metering point")
        return if (f.isEmpty()) "Not supported; software exposure only" else f.joinToString(" · ")
    }

    fun reset() {
        val cam = camera ?: return
        if (compSupported) { index = 0; runCatching { cam.cameraControl.setExposureCompensationIndex(0) } }
        runCatching { cam.cameraControl.cancelFocusAndMetering() }
        poi = null
    }

    /** @param err EV the scene needs (+ = brighter), @param handPt palm in display space or null */
    fun update(t: Double, err: Float, handPt: Pt?, enabled: Boolean) {
        val cam = camera ?: return
        if (!enabled || busy || t - last < 0.45) return
        var did = false
        if (compSupported && abs(err) > 0.3f) {
            val wantEv = index * stepEv + (err * 0.45f).coerceIn(-0.67f, 0.67f)
            val ni = (wantEv / stepEv).roundToInt().coerceIn(minIdx, maxIdx)
            if (ni != index) {
                index = ni; busy = true; did = true
                val f = cam.cameraControl.setExposureCompensationIndex(ni)
                f.addListener({ busy = false }, Runnable::run)
            }
        }
        if (!did && meteringSupported) {
            if (handPt != null) {
                if (poi == null || hypot(handPt.x - poi!!.x, handPt.y - poi!!.y) > 0.07f || t - lastPoi > 2.5) { meter(cam, handPt); poi = handPt.copy(); lastPoi = t; did = true }
            } else if (poi != null && t - lastPoi > 2.5) { runCatching { cam.cameraControl.cancelFocusAndMetering() }; poi = null; lastPoi = t; did = true }
        }
        if (did) last = t
    }

    private fun meter(cam: Camera, p: Pt) {
        val a = analysis ?: return
        // display space (upright, mirrored for front) -> sensor-oriented surface coordinates
        val ux = if (mirror) 1f - p.x else p.x; val uy = p.y
        val (sx, sy) = when (((rotation % 360) + 360) % 360) {
            90 -> uy to 1f - ux
            180 -> 1f - ux to 1f - uy
            270 -> 1f - uy to ux
            else -> ux to uy
        }
        val point = SurfaceOrientedMeteringPointFactory(1f, 1f, a).createPoint(sx.coerceIn(0.02f, 0.98f), sy.coerceIn(0.02f, 0.98f), 0.12f)
        val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AE).setAutoCancelDuration(3, TimeUnit.SECONDS).build()
        if (!cam.cameraInfo.isFocusMeteringSupported(action)) { meteringSupported = false; return }
        busy = true
        val f = cam.cameraControl.startFocusAndMetering(action)
        f.addListener({ busy = false }, Runnable::run)
    }
}
