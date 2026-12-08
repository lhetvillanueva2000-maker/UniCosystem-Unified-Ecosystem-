package com.handsight.engine.core

/** Immutable snapshot of one tracked hand, safe to keep and pass around. */
class HandState(
    val id: Int,
    val handedness: Handedness,
    val pose: HandPose,
    /** 0..1 confidence of [pose] (temporally smoothed). */
    val poseConfidence: Float,
    /** 21 landmarks in normalized display space (0..1), mirrored for the front camera. */
    val landmarks: List<Pt>,
    /** 21 metric world landmarks (hand-centered, meters). */
    val worldLandmarks: List<Pt>,
    /** Finger extension 0..1: thumb, index, middle, ring, pinky. */
    val fingerExtension: FloatArray,
    /** 0..1 thumb–index pinch strength. */
    val pinch: Float,
    val pinching: Boolean,
    /** true while the hand is briefly lost and its position is predicted. */
    val predicted: Boolean,
    /** palm center in display space */
    val palmX: Float,
    val palmY: Float
)

class GestureEvent(
    val gesture: MotionGesture,
    /** null for two-hand gestures */
    val handId: Int?,
    val handedness: Handedness,
    val timeNanos: Long
)

/** Lighting class detected by the exposure brain. */
enum class Scene(val label: String, val emoji: String, val tip: String) {
    BALANCED("Balanced", "🌤", "Lighting is good"),
    LOW_LIGHT("Low light", "🌙", "Brightening and denoising"),
    BACKLIT("Backlit", "🌗", "Brightening your hand, darkening the background"),
    TOO_BRIGHT("Too bright", "☀️", "Pulling back highlights"),
    HIGH_CONTRAST("High contrast", "◑", "Local tone mapping engaged")
}

/** Live performance + quality numbers (read from any thread). */
class EngineStatus(
    val cameraFps: Float,
    val aiFps: Float,
    val screenFps: Float,
    val inferenceMs: Float,
    val latencyMs: Float,
    val delegate: String,
    val trackLock: Float?,       // 0..1 or null if not enough data
    val drops: Int,
    val rescued: Int,
    val ghosts: Int,
    val longestLockSec: Float,
    val scene: Scene,
    val softwareEv: Float,
    val neededEv: Float,
    val handLuma: Float?,
    val sceneMean: Float,
    val clipped: Float,
    val hardwareComp: Float?,
    val hardwareDesc: String,
    val frameWidth: Int,
    val frameHeight: Int,
    val detectorWidth: Int,
    val detectorHeight: Int,
    val cropZoom: Float,
    val profile: String,
    val searching: Boolean,
    val thresholds: String,
    val qualityLevel: String,
    val renderer: String,
    val facingFront: Boolean,
    val message: String?
)

interface HandSightListener {
    /** Every AI result (main thread). */
    fun onHands(hands: List<HandState>) {}
    /** Motion gesture events (main thread). */
    fun onGesture(event: GestureEvent) {}
    /** A hand's pose changed (main thread). */
    fun onPoseChanged(hand: HandState, previous: HandPose) {}
    /** Errors / notices (main thread). */
    fun onMessage(message: String, isError: Boolean) {}
}
