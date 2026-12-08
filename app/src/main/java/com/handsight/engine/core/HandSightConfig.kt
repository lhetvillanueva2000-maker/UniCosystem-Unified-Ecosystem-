package com.handsight.engine.core

/**
 * All engine settings. Safe to change from the UI thread at any time; call
 * HandSightEngine.applyConfig() afterwards for camera / AI settings (marked ⟳).
 */
class HandSightConfig {
    // ---- AI exposure & look ----
    /** GPU enhancement pipeline that feeds the tracker (and the enhanced view). */
    @Volatile var enhance = true
    /** Meter exposure on the hand's skin instead of the whole scene. */
    @Volatile var handPriority = true
    /** 0..1 strength of exposure correction. */
    @Volatile var exposureStrength = 0.85f
    /** 0..1 darkens / calms the background around tracked hands (view). */
    @Volatile var backgroundTame = 0.6f
    /** 0..0.85 local tone mapping strength (view). The detector uses its own tuned profile. */
    @Volatile var localToneMapping = 0.5f
    /** Edge-aware denoise in the view (the detector input is always denoised when needed). */
    @Volatile var denoiseView = true
    /** Drive the camera's own exposure compensation + metering point from the hand. */
    @Volatile var hardwareExposure = true

    // ---- tracking ----
    /** ⟳ 1 or 2. One hand is faster: the model skips searching for a second hand. */
    @Volatile var numHands = 2
    /** ⟳ AI processor. */
    @Volatile var aiDelegate = AiDelegate.GPU
    /** ⟳ 0..1, higher = grabs hands sooner and holds on longer. */
    @Volatile var sensitivity = 0.6f
    /** Auto-adjust thresholds from dropouts / ghost detections. */
    @Volatile var autoTune = true
    /** Keep a lost hand alive (predicted) for this long, ms. */
    @Volatile var holdMs = 340
    /** 0..1 One Euro smoothing. */
    @Volatile var smoothing = 0.55f
    /** Digital zoom for far-away hands + zoomed search tiles. */
    @Volatile var smartZoom = true
    /** When nothing is found, cycle exposure profiles and crops. */
    @Volatile var rescueSearch = true
    /** Swap Left/Right labels if a device reports them reversed. */
    @Volatile var swapHandedness = false

    // ---- camera ----
    /** ⟳ */
    @Volatile var facing = CameraFacing.FRONT
    /** ⟳ analysis stream size (long side): 640, 1280, 1920 */
    @Volatile var resolution = 1280
    /** ⟳ requested camera fps (30, 60, 120 = max the camera offers). */
    @Volatile var targetFps = 60
    @Volatile var fit = FitMode.CONTAIN
    @Volatile var quality = QualityMode.AUTO

    // ---- view / overlay ----
    @Volatile var viewMode = ViewMode.ENHANCED
    @Volatile var showSkeleton = true
    @Volatile var showLabels = true
    @Volatile var debugOverlay = false
    /** Model file inside app assets. */
    @Volatile var modelAssetPath = "hand_landmarker.task"

    fun copyFrom(o: HandSightConfig) {
        enhance = o.enhance; handPriority = o.handPriority; exposureStrength = o.exposureStrength; backgroundTame = o.backgroundTame
        localToneMapping = o.localToneMapping; denoiseView = o.denoiseView; hardwareExposure = o.hardwareExposure
        numHands = o.numHands; aiDelegate = o.aiDelegate; sensitivity = o.sensitivity; autoTune = o.autoTune; holdMs = o.holdMs
        smoothing = o.smoothing; smartZoom = o.smartZoom; rescueSearch = o.rescueSearch; swapHandedness = o.swapHandedness
        facing = o.facing; resolution = o.resolution; targetFps = o.targetFps; fit = o.fit; quality = o.quality
        viewMode = o.viewMode; showSkeleton = o.showSkeleton; showLabels = o.showLabels; debugOverlay = o.debugOverlay
        modelAssetPath = o.modelAssetPath
    }
}

enum class AiDelegate { GPU, CPU }
enum class CameraFacing { FRONT, BACK }
enum class FitMode { CONTAIN, COVER }
enum class QualityMode { AUTO, QUALITY, SPEED }
enum class ViewMode { ENHANCED, SPLIT, RAW }

/** Detector thresholds derived from sensitivity + auto-tune offsets. */
data class DetectorOptions(
    val numHands: Int,
    val minDetection: Float,
    val minPresence: Float,
    val minTracking: Float,
    val delegate: AiDelegate,
    val modelAssetPath: String
)
