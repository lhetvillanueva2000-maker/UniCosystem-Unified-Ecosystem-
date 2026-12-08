package com.unicosystem.app.feature.gestures

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.media.AudioManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.telecom.TelecomManager
import android.view.KeyEvent
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.shizuku.Priv
import com.unicosystem.app.feature.clipboard.ClipboardSync
import com.unicosystem.app.feature.island.IslandController
import com.unicosystem.app.service.UniAccessibilityService

class GestureEvent(val id: String, val title: String, val hint: String, val defaultAction: String)
class GestureAction(val id: String, val title: String)

/** Gesture event names (from the gesture engine) and the system actions they can trigger. */
object GestureActions {
    /** Every hand shape and movement the HandSight engine recognises, with a sensible default. */
    val events = listOf(
        GestureEvent("OPEN_PALM", "Open palm", "Show your whole hand. Also arms the other gestures.", "PLAY"),
        GestureEvent("FIST", "Closed fist", "Make a fist", "PAUSE"),
        GestureEvent("SWIPE_LEFT", "Swipe left", "Move your hand to the left", "NEXT"),
        GestureEvent("SWIPE_RIGHT", "Swipe right", "Move your hand to the right", "PREV"),
        GestureEvent("SWIPE_UP", "Swipe up", "Move your hand up", "SCROLL_UP"),
        GestureEvent("SWIPE_DOWN", "Swipe down", "Move your hand down", "SCROLL_DOWN"),
        GestureEvent("WAVE", "Wave", "Wave your open hand side to side", "HOME"),
        GestureEvent("PINCH_TAP", "Pinch tap", "Touch thumb and index finger once", "NONE"),
        GestureEvent("DOUBLE_PINCH", "Double pinch", "Pinch twice quickly", "PLAY_PAUSE"),
        GestureEvent("ZOOM_IN", "Two hands apart", "Move both hands away from each other", "VOL_UP"),
        GestureEvent("ZOOM_OUT", "Two hands together", "Move both hands toward each other", "VOL_DOWN"),
        GestureEvent("THUMBS_UP", "Thumbs up", "Hold a thumbs up", "VOL_UP"),
        GestureEvent("THUMBS_DOWN", "Thumbs down", "Hold a thumbs down", "VOL_DOWN"),
        GestureEvent("PEACE", "Peace sign", "Index and middle finger up", "NONE"),
        GestureEvent("POINT", "Point", "Only the index finger up", "NONE"),
        GestureEvent("THREE", "Three fingers", "Three fingers up", "NONE"),
        GestureEvent("OK", "OK sign", "Thumb and index make a circle", "NONE"),
        GestureEvent("ROCK", "Rock on", "Index and pinky up", "NONE"),
        GestureEvent("ILY", "I love you", "Thumb, index and pinky up", "NONE"),
        GestureEvent("SHAKA", "Shaka", "Thumb and pinky out", "NONE"),
        GestureEvent("L_SHAPE", "L shape", "Thumb and index make an L", "NONE"),
        GestureEvent("GRAB", "Grab", "Open hand, then close it quickly", "GRAB_SHARE")
    )

    /** Shapes (held still) that are worth an action. The rest only show up in the lab. */
    private val poseEvents = mapOf(
        com.handsight.engine.core.HandPose.OPEN to "OPEN_PALM",
        com.handsight.engine.core.HandPose.FIST to "FIST",
        com.handsight.engine.core.HandPose.THUMBS_UP to "THUMBS_UP",
        com.handsight.engine.core.HandPose.THUMBS_DOWN to "THUMBS_DOWN",
        com.handsight.engine.core.HandPose.PEACE to "PEACE",
        com.handsight.engine.core.HandPose.POINT to "POINT",
        com.handsight.engine.core.HandPose.THREE to "THREE",
        com.handsight.engine.core.HandPose.OK to "OK",
        com.handsight.engine.core.HandPose.ROCK to "ROCK",
        com.handsight.engine.core.HandPose.ILY to "ILY",
        com.handsight.engine.core.HandPose.SHAKA to "SHAKA",
        com.handsight.engine.core.HandPose.L_SHAPE to "L_SHAPE"
    )

    fun eventForPose(p: com.handsight.engine.core.HandPose): String? = poseEvents[p]

    fun eventForMotion(g: com.handsight.engine.core.MotionGesture): String? = when (g) {
        com.handsight.engine.core.MotionGesture.SWIPE_LEFT -> "SWIPE_LEFT"
        com.handsight.engine.core.MotionGesture.SWIPE_RIGHT -> "SWIPE_RIGHT"
        com.handsight.engine.core.MotionGesture.SWIPE_UP -> "SWIPE_UP"
        com.handsight.engine.core.MotionGesture.SWIPE_DOWN -> "SWIPE_DOWN"
        com.handsight.engine.core.MotionGesture.WAVE -> "WAVE"
        com.handsight.engine.core.MotionGesture.PINCH_TAP -> "PINCH_TAP"
        com.handsight.engine.core.MotionGesture.DOUBLE_PINCH -> "DOUBLE_PINCH"
        com.handsight.engine.core.MotionGesture.ZOOM_IN -> "ZOOM_IN"
        com.handsight.engine.core.MotionGesture.ZOOM_OUT -> "ZOOM_OUT"
        com.handsight.engine.core.MotionGesture.GRAB -> "GRAB"
        // release only ends a grab in the share screens
        else -> null
    }

    private val legacy = mapOf(
        "TWO_SWIPE_NEXT" to "SWIPE_LEFT", "TWO_SWIPE_PREV" to "SWIPE_RIGHT",
        "TWO_SCROLL_UP" to "SWIPE_UP", "TWO_SCROLL_DOWN" to "SWIPE_DOWN",
        "THREE_FLICK_NEXT" to "WAVE", "INDEX_FLICK_NEXT" to "THUMBS_UP",
        "INDEX_FLICK_PREV" to "THUMBS_DOWN", "PINCH_CLICK" to "PINCH_TAP"
    )

    /** Version 2.2 and older used different names for the same movements; keep what people chose. */
    fun migrate() {
        if (Prefs.bool("air_map_v3", false)) return
        for ((o, n) in legacy) {
            val v = Prefs.str("air_map_$o", "")
            if (v.isNotEmpty()) { Prefs.set("air_map_$n", v); Prefs.remove("air_map_$o") }
        }
        Prefs.set("air_map_v3", true)
    }

    val actions = listOf(
        GestureAction("NONE", "Do nothing"),
        GestureAction("PLAY_PAUSE", "Play / pause"),
        GestureAction("PLAY", "Play"),
        GestureAction("PAUSE", "Pause"),
        GestureAction("NEXT", "Next track"),
        GestureAction("PREV", "Previous track"),
        GestureAction("VOL_UP", "Volume up"),
        GestureAction("VOL_DOWN", "Volume down"),
        GestureAction("BACK", "Back"),
        GestureAction("HOME", "Home"),
        GestureAction("RECENTS", "Recent apps"),
        GestureAction("NOTIFICATIONS", "Notification shade"),
        GestureAction("QUICK_SETTINGS", "Quick settings"),
        GestureAction("SCREENSHOT", "Screenshot"),
        GestureAction("LOCK", "Lock screen"),
        GestureAction("SCROLL_UP", "Scroll up"),
        GestureAction("SCROLL_DOWN", "Scroll down"),
        GestureAction("PAGE_NEXT", "Swipe left (next page)"),
        GestureAction("PAGE_PREV", "Swipe right (previous page)"),
        GestureAction("ANSWER", "Answer call"),
        GestureAction("END_CALL", "End call"),
        GestureAction("SEND_CLIPBOARD", "Send clipboard to my devices"),
        GestureAction("GRAB_SHARE", "Grab and send what's playing (or a screenshot)"),
        GestureAction("ISLAND_TEST", "Flash the island"),
        GestureAction("REMOTE", "Do it on my other device"),
        GestureAction("VOICE", "Listen for a voice gesture")
    )

    fun actionFor(eventId: String): String {
        val id = legacy[eventId] ?: eventId   // a device still on 2.2 sends the old names
        val def = events.firstOrNull { it.id == id }?.defaultAction ?: "NONE"
        return Prefs.str("air_map_$id", def)
    }

    fun setAction(eventId: String, actionId: String) = Prefs.set("air_map_$eventId", actionId)

    fun actionTitle(id: String) = actions.firstOrNull { it.id == id }?.title ?: id

    // ---- offscreen arming -------------------------------------------------------------------

    private var armedUntil = 0L

    /** Entry point for gestures seen by the always-running (offscreen) engine. */
    fun handleOffscreen(ctx: Context, eventId: String) {
        val needArm = Prefs.bool("air_arm", true)
        val now = System.currentTimeMillis()
        if (needArm) {
            if (eventId == "OPEN_PALM") {
                armedUntil = now + 6000
                buzz(ctx, 25)
                IslandController.eco("Gestures ready", "Perform a gesture within 6 seconds")
                return
            }
            if (now > armedUntil) return
            armedUntil = now + 4000
        }
        performFor(ctx, eventId)
    }

    // ---- actions ----------------------------------------------------------------------------

    private fun buzz(ctx: Context, ms: Long) {
        try {
            val v = ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Throwable) {}
    }

    private fun media(ctx: Context, key: Int) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
    }

    private fun global(code: Int, fallbackKey: Int = -1) {
        if (UniAccessibilityService.global(code)) return
        if (fallbackKey > 0 && Priv.isReady) Priv.key(fallbackKey)
    }

    /** Like [perform], but "REMOTE" forwards the gesture to the chosen other device. */
    fun performFor(ctx: Context, eventId: String) {
        val act = actionFor(eventId)
        if (act != "REMOTE") { perform(ctx, act); return }
        val peers = com.unicosystem.app.core.net.Hub.peers()
        val target = peers.firstOrNull { it.peerId == Prefs.str("air_remote_target", "") } ?: peers.firstOrNull()
        if (target == null) { IslandController.eco("No device linked", "Air gesture not sent"); return }
        com.unicosystem.app.feature.remote.Remote.request(target, "air_remote", "gesture", org.json.JSONObject().put("event", eventId)) { r ->
            IslandController.eco(target.peerName, if (r.ok) r.message else r.message)
        }
    }

    fun perform(ctx: Context, id: String) {
        Diag.log("air", "action $id")
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        when (id) {
            "PLAY_PAUSE" -> media(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            "PLAY" -> media(ctx, KeyEvent.KEYCODE_MEDIA_PLAY)
            "PAUSE" -> media(ctx, KeyEvent.KEYCODE_MEDIA_PAUSE)
            "NEXT" -> media(ctx, KeyEvent.KEYCODE_MEDIA_NEXT)
            "PREV" -> media(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "VOL_UP" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            "VOL_DOWN" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            "BACK" -> global(AccessibilityService.GLOBAL_ACTION_BACK, KeyEvent.KEYCODE_BACK)
            "HOME" -> global(AccessibilityService.GLOBAL_ACTION_HOME, KeyEvent.KEYCODE_HOME)
            "RECENTS" -> global(AccessibilityService.GLOBAL_ACTION_RECENTS, KeyEvent.KEYCODE_APP_SWITCH)
            "NOTIFICATIONS" -> global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            "QUICK_SETTINGS" -> global(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
            "SCREENSHOT" -> global(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT, KeyEvent.KEYCODE_SYSRQ)
            "LOCK" -> global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN, KeyEvent.KEYCODE_SLEEP)
            "SCROLL_UP" -> UniAccessibilityService.instance?.scroll(true)
            "SCROLL_DOWN" -> UniAccessibilityService.instance?.scroll(false)
            "PAGE_NEXT" -> UniAccessibilityService.instance?.pageSwipe(true)
            "PAGE_PREV" -> UniAccessibilityService.instance?.pageSwipe(false)
            "ANSWER" -> try { if (Perms.answerCalls(ctx)) (ctx.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).acceptRingingCall() } catch (_: Throwable) {}
            "END_CALL" -> try { if (Perms.answerCalls(ctx)) (ctx.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).endCall() } catch (_: Throwable) {}
            "SEND_CLIPBOARD" -> ClipboardSync.sendCurrentNow()
            "GRAB_SHARE" -> GrabShare.grab(ctx)
            "ISLAND_TEST" -> IslandController.test("Gesture", "It works")
            "VOICE" -> com.unicosystem.app.feature.voice.VoiceGestures.listenOnce(ctx)
        }
    }
}
