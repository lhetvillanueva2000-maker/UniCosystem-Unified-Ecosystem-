package com.handsight.engine

import com.handsight.engine.core.GestureEvent
import com.handsight.engine.core.HandPose
import com.handsight.engine.core.HandState
import com.handsight.engine.core.Handedness
import com.handsight.engine.core.MotionGesture
import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON form of engine output, for apps whose UI is a WebView / Capacitor web app.
 * Gesture keys match the HandSight HTML lab ("thumbs_up", "swipe_left", "dtap", ...).
 * Example (WebView): webView.evaluateJavascript("window.onHandSight && onHandSight(${HandSightJson.gesture(e)})", null)
 */
object HandSightJson {

    val HandPose.webKey: String
        get() = when (this) {
            HandPose.NONE -> "none"; HandPose.OPEN -> "open"; HandPose.FOUR -> "four"; HandPose.FIST -> "fist"
            HandPose.THUMBS_UP -> "thumbs_up"; HandPose.THUMBS_DOWN -> "thumbs_down"; HandPose.POINT -> "point"
            HandPose.L_SHAPE -> "lshape"; HandPose.PEACE -> "peace"; HandPose.THREE -> "three"; HandPose.ROCK -> "rock"
            HandPose.ILY -> "ily"; HandPose.SHAKA -> "shaka"; HandPose.OK -> "ok"; HandPose.PINCH -> "pinch"
        }

    val MotionGesture.webKey: String
        get() = when (this) {
            MotionGesture.SWIPE_LEFT -> "swipe_left"; MotionGesture.SWIPE_RIGHT -> "swipe_right"
            MotionGesture.SWIPE_UP -> "swipe_up"; MotionGesture.SWIPE_DOWN -> "swipe_down"
            MotionGesture.WAVE -> "wave"; MotionGesture.GRAB -> "grab"; MotionGesture.RELEASE -> "release"
            MotionGesture.PINCH_TAP -> "tap"; MotionGesture.DOUBLE_PINCH -> "dtap"
            MotionGesture.ZOOM_IN -> "zoom_in"; MotionGesture.ZOOM_OUT -> "zoom_out"
        }

    private fun side(h: Handedness) = when (h) { Handedness.RIGHT -> "Right"; Handedness.LEFT -> "Left"; else -> "?" }

    fun hand(h: HandState, withLandmarks: Boolean = true): JSONObject = JSONObject().apply {
        put("id", h.id); put("hand", side(h.handedness)); put("pose", h.pose.webKey); put("poseLabel", h.pose.label)
        put("confidence", h.poseConfidence.toDouble()); put("pinch", h.pinch.toDouble()); put("pinching", h.pinching)
        put("predicted", h.predicted); put("x", h.palmX.toDouble()); put("y", h.palmY.toDouble())
        put("fingers", JSONArray().apply { h.fingerExtension.forEach { put(it.toDouble()) } })
        if (withLandmarks) put("landmarks", JSONArray().apply { h.landmarks.forEach { put(JSONArray().put(it.x.toDouble()).put(it.y.toDouble()).put(it.z.toDouble())) } })
    }

    fun hands(list: List<HandState>, withLandmarks: Boolean = true): String =
        JSONObject().put("type", "hands").put("hands", JSONArray().apply { list.forEach { put(hand(it, withLandmarks)) } }).toString()

    fun gesture(e: GestureEvent): String = JSONObject().apply {
        put("type", "gesture"); put("gesture", e.gesture.webKey); put("label", e.gesture.label)
        put("handId", e.handId ?: -1); put("hand", side(e.handedness)); put("t", e.timeNanos / 1_000_000)
    }.toString()

    fun pose(h: HandState, previous: HandPose): String =
        JSONObject().put("type", "pose").put("pose", h.pose.webKey).put("previous", previous.webKey).put("hand", hand(h, false)).toString()
}
