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
    val events = listOf(
        GestureEvent("FIST", "Closed fist", "Make a fist", "PAUSE"),
        GestureEvent("OPEN_PALM", "Open palm", "Show your whole hand", "PLAY"),
        GestureEvent("TWO_SWIPE_NEXT", "Two fingers, swipe left", "Index + middle, move left", "NEXT"),
        GestureEvent("TWO_SWIPE_PREV", "Two fingers, swipe right", "Index + middle, move right", "PREV"),
        GestureEvent("TWO_SCROLL_UP", "Two fingers, move up", "Index + middle, move up", "SCROLL_UP"),
        GestureEvent("TWO_SCROLL_DOWN", "Two fingers, move down", "Index + middle, move down", "SCROLL_DOWN"),
        GestureEvent("THREE_FLICK_NEXT", "Three fingers, flick left", "Three fingers, fast flick left", "HOME"),
        GestureEvent("THREE_FLICK_PREV", "Three fingers, flick right", "Three fingers, fast flick right", "BACK"),
        GestureEvent("INDEX_FLICK_NEXT", "Index flick forward", "Point up, flick forward", "VOL_UP"),
        GestureEvent("INDEX_FLICK_PREV", "Index flick back", "Point up, flick back", "VOL_DOWN"),
        GestureEvent("PINCH_CLICK", "Pinch tap", "Quick pinch", "NONE")
    )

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
        GestureAction("ISLAND_TEST", "Flash the island"),
        GestureAction("REMOTE", "Do it on my other device"),
        GestureAction("VOICE", "Listen for a voice gesture")
    )

    fun actionFor(eventId: String): String {
        val def = events.firstOrNull { it.id == eventId }?.defaultAction ?: "NONE"
        return Prefs.str("air_map_$eventId", def)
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
            "ISLAND_TEST" -> IslandController.test("Gesture", "It works")
            "VOICE" -> com.unicosystem.app.feature.voice.VoiceGestures.listenOnce(ctx)
        }
    }
}
