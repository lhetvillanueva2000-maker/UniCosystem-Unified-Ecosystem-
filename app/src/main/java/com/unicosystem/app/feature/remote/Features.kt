package com.unicosystem.app.feature.remote

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.speech.SpeechRecognizer
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.shizuku.Priv
import com.unicosystem.app.ui.kit.Icon

/** How well a feature works on THIS device right now. Shown as a label next to every feature. */
enum class Support(val label: String, val color: Int) {
    SUPPORTED("Supported", 0xFF4ADE9A.toInt()),
    LIMITED("Limited", 0xFFFFC857.toInt()),
    EXPERIMENTAL("Experimental", 0xFF9BB4FF.toInt()),
    UNAVAILABLE("Unavailable", 0xFFFF6B7A.toInt());

    companion object { fun of(i: Int) = values().getOrElse(i) { UNAVAILABLE } }
}

/** What happens when another (paired) device asks to use a feature on this one. */
enum class Policy(val label: String) { ALLOW("Allow"), ASK("Ask me"), NEVER("Never") }

class Status(val support: Support, val reason: String)

enum class Category(val title: String, val blurb: String) {
    CROSS("Cross-device system", "Your devices act like one"),
    INTERACT("Advanced interaction", "Reach into another device"),
    MANAGE("Smart device management", "Look after every device from any device"),
    SYSTEM("System experience", "Small things that make the system nicer"),
    EXTRA("More features", "Camera-, sound- and screen-based extras")
}

/**
 * One entry of the feature catalogue.
 * [remote]: another device can trigger it on this one (so it has an ALLOW / ASK / NEVER policy).
 */
class Feature(
    val id: String,
    val title: String,
    val desc: String,
    val category: Category,
    val icon: Icon,
    val remote: Boolean,
    val defaultPolicy: Policy = Policy.ALLOW,
    val check: (Context) -> Status
)

object Features {
    private fun ok(why: String = "Works on this device") = Status(Support.SUPPORTED, why)
    private fun lim(why: String) = Status(Support.LIMITED, why)
    private fun exp(why: String) = Status(Support.EXPERIMENTAL, why)
    private fun no(why: String) = Status(Support.UNAVAILABLE, why)

    private fun granted(c: Context, p: String) = c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun a11y(c: Context) = Perms.accessibilityOn(c)
    private fun hasCamera(c: Context) = c.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    private fun hasFlash(c: Context) = c.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)
    fun policyAccess(c: Context) = try { (c.getSystemService(NotificationManager::class.java)).isNotificationPolicyAccessGranted } catch (_: Throwable) { false }
    fun canWriteSettings(c: Context) = try { Settings.System.canWrite(c) } catch (_: Throwable) { false }

    val all: List<Feature> = listOf(
        // ---- cross-device system ---------------------------------------------------------
        Feature("clipboard", "Universal clipboard", "Copy on one device, paste on the others. Text up to 100 000 characters.", Category.CROSS, Icon.CLIPBOARD, false) { c ->
            if (Perms.canOverlay(c)) ok() else lim("Sends while UniCosystem is open. Allow 'Display over other apps' to also send in the background")
        },
        Feature("files", "Any-file drop", "Share any file from any app's Share menu. Tap Share, then close your hand to send.", Category.CROSS, Icon.FILES, false) { _ -> ok() },
        Feature("screen", "Screen mirroring & control", "View another screen in a floating window and touch it. Quality adapts to your Wi-Fi.", Category.CROSS, Icon.SCREEN, true, Policy.ASK) { c ->
            when {
                Priv.isReady -> ok("Viewing and fast touch control (Shizuku)")
                a11y(c) -> ok("Viewing and touch control (accessibility gestures)")
                else -> lim("Others can view this screen. Turn on the accessibility service (or Shizuku) for touch control")
            }
        },
        Feature("browse", "Remote file browser", "While you view another device's screen, browse its photos and downloads and pull files over.", Category.CROSS, Icon.FILES, true) { c ->
            if (Perms.mediaImages(c)) ok() else lim("Allow 'Photos and videos' so other devices can see pictures here")
        },
        Feature("notif_mirror", "Notification mirroring", "Notifications from this device also show up on your other devices.", Category.CROSS, Icon.BELL, false) { c ->
            if (Perms.notificationListenerOn(c)) ok() else lim("Needs Notification access to send notifications. Receiving always works")
        },
        Feature("notif_center", "Notification centre", "The Alerts tab: pick a device and see all its notifications. Reply, open, snooze or dismiss them from any of your devices.", Category.CROSS, Icon.BELL, true) { c ->
            if (Perms.notificationListenerOn(c)) ok() else lim("Turn on Notification access so your other devices can see this one's notifications")
        },
        Feature("shortcuts", "Shortcuts, widgets and tiles", "Make one-tap shortcuts with as many steps as you like (ring the tablet, wait, pause music everywhere…) and run them as often as you want. Put them on quick-panel tiles, in Device controls, on home-screen widgets or as home-screen icons. There is also a widget with your devices and their battery.", Category.SYSTEM, Icon.BOLT, false) { _ -> ok() },
        Feature("share_in", "Shared links and videos", "Share a link or video to another device and it gets an Open button there (or opens by itself), in the same app it came from, like YouTube. Text is copied. It can also play on the device that shared it while the other screen just shows it.", Category.CROSS, Icon.LINK, true) { _ -> ok() },
        Feature("handoff", "Handoff", "Start a web page, song, video or note on one device and continue it on another. When you pick up the other device, its island asks \"Continue on this device?\". Reads the browser's address bar and the note you're typing (never passwords) and sends them only to your linked devices.", Category.CROSS, Icon.SHARE, false) { c ->
            when {
                !Perms.accessibilityOn(c) && !Perms.notificationListenerOn(c) -> lim("Turn on the accessibility service (pages and notes) and Notification access (music and video)")
                !Perms.accessibilityOn(c) -> lim("Music and video work. Turn on the accessibility service for web pages and notes")
                !Perms.notificationListenerOn(c) -> lim("Pages and notes work. Turn on Notification access for music and video")
                else -> ok()
            }
        },
        Feature("call_relay", "Call alerts", "When this phone rings, your tablet shows who is calling and can answer or hang up.", Category.CROSS, Icon.PHONE, true) { c ->
            when {
                !c.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY) -> lim("This device has no phone calls; it can still show calls from your phone")
                Perms.phoneState(c) && Perms.answerCalls(c) -> ok()
                Perms.phoneState(c) -> lim("Allow 'Phone' fully to answer from another device")
                else -> lim("Allow 'Phone' so calls can be relayed")
            }
        },
        Feature("open_link", "Open on device", "Send a link or text to another device and open it there.", Category.CROSS, Icon.LINK, true, Policy.ASK) { c ->
            if (Perms.canOverlay(c)) ok() else lim("Opens through a notification you tap (allow 'Display over other apps' to open directly)")
        },

        // ---- advanced interaction --------------------------------------------------------
        Feature("remote_camera", "Remote camera", "See what another device's camera sees, live, and save a photo.", Category.INTERACT, Icon.CAMERA, true, Policy.ASK) { c ->
            when {
                !hasCamera(c) -> no("This device has no camera")
                !Perms.camera(c) -> lim("Allow the camera on this device first")
                !Perms.canOverlay(c) -> lim("Starts after you confirm on this device (allow 'Display over other apps' for hands-free)")
                else -> ok("Live preview, roughly 10-15 frames per second")
            }
        },
        Feature("media_remote", "Media remote", "Play, pause, skip and change volume on another device.", Category.INTERACT, Icon.MUSIC, true) { c ->
            if (Perms.notificationListenerOn(c)) ok("Controls plus the song title") else lim("Controls work. Notification access also shows the song title")
        },
        Feature("app_window", "App windows", "Open any app in a floating window, then drag it off the edge of the screen to send it to another device. That device has 15 seconds to open it; the app keeps running here and only its picture and your touches travel. You can also open another device's app here as a window.", Category.INTERACT, Icon.APPS, true) { c ->
            if (Priv.isReady) ok("Works. Apps open in windows with Shizuku") else lim("Windows sent from other devices open here. To open this device's apps in windows (and send them), start Shizuku")
        },
        Feature("remote_keyboard", "Remote keyboard", "Type on this device from another device's keyboard.", Category.INTERACT, Icon.KEYBOARD, true) { c ->
            when {
                Priv.isReady -> ok("Types into any app (Shizuku)")
                a11y(c) -> ok("Types into the focused text box (accessibility)")
                else -> lim("Puts the text on the clipboard. Turn on accessibility or Shizuku to type directly")
            }
        },
        Feature("touchpad", "Touchpad & cursor", "Use another device as a touchpad: a cursor appears here and taps where it points.", Category.INTERACT, Icon.CURSOR, true) { c ->
            when {
                !Perms.canOverlay(c) -> no("Needs 'Display over other apps' to show the cursor")
                Priv.isReady || a11y(c) -> ok()
                else -> lim("The cursor moves; turn on accessibility or Shizuku to tap")
            }
        },
        Feature("air_remote", "Cross-device air gestures", "A hand gesture seen by this device's camera runs an action on another device.", Category.INTERACT, Icon.HAND, true) { c ->
            if (!Perms.camera(c)) lim("Allow the camera to send gestures. Receiving gestures always works") else ok()
        },
        Feature("voice_gestures", "Voice-activated gestures", "Say a phrase you chose and a touch movement you drew plays on the screen.", Category.INTERACT, Icon.WAVE, false) { c ->
            val rec = try { SpeechRecognizer.isRecognitionAvailable(c) } catch (_: Throwable) { false }
            when {
                !granted(c, Manifest.permission.RECORD_AUDIO) -> lim("Allow the microphone first")
                !a11y(c) && !Priv.isReady -> lim("Turn on the accessibility service so the movement can be played")
                rec -> ok("Uses the phone's speech recognizer (offline when the phone supports it) plus your recorded samples")
                else -> exp("No speech recognizer on this device: uses only your recorded samples, so pick a short, clear phrase")
            }
        },
        Feature("remote_screenshot", "Remote screenshot", "Take a screenshot of another device and see it here.", Category.INTERACT, Icon.SCREENSHOT, true, Policy.ASK) { c ->
            if (a11y(c)) ok() else lim("Turn on the accessibility service on this device so others can take screenshots of it")
        },

        // ---- smart device management -----------------------------------------------------
        Feature("find", "Find my device", "Ring a device loudly (even on silent), flash its light and see where it is. Offline devices show where they were last seen and ring or go into lost mode as soon as they reconnect.", Category.MANAGE, Icon.LOCATION, true) { c ->
            if (granted(c, Manifest.permission.ACCESS_FINE_LOCATION)) ok() else lim("Rings and flashes. Allow location to also see where it is")
        },
        Feature("battery", "Battery dashboard", "Battery level and charging state of every device in one place.", Category.MANAGE, Icon.BATTERY, false) { _ -> ok() },
        Feature("lock", "Remote lock", "Lock another device's screen.", Category.MANAGE, Icon.LOCK, true) { c ->
            if (a11y(c) || Priv.isReady) ok() else lim("Turn on the accessibility service (or Shizuku) so this device can be locked remotely")
        },
        Feature("toggles", "Remote quick toggles", "Flashlight, volume, brightness, Do Not Disturb, Wi-Fi and Bluetooth of another device.", Category.MANAGE, Icon.SLIDERS, true) { c ->
            val missing = ArrayList<String>()
            if (!canWriteSettings(c) && !Priv.isReady) missing.add("brightness ('Modify system settings')")
            if (!policyAccess(c) && !Priv.isReady) missing.add("Do Not Disturb (DND access)")
            if (!Priv.isReady) missing.add("Wi-Fi / Bluetooth (needs Shizuku)")
            if (!hasFlash(c)) missing.add("flashlight (no flash)")
            if (missing.isEmpty()) ok() else lim("Not yet: " + missing.joinToString(", "))
        },
        Feature("apps", "Remote app launcher", "See the apps of another device and open one there.", Category.MANAGE, Icon.APPS, true, Policy.ASK) { c ->
            if (Priv.isReady || Perms.canOverlay(c)) ok() else lim("Opens through a notification you tap (allow 'Display over other apps' to open directly)")
        },
        Feature("info", "Device report", "Model, Android version, storage, memory, battery health, temperature and network.", Category.MANAGE, Icon.INFO, true) { _ -> ok() },
        Feature("wake", "Wake screen", "Turn another device's screen on.", Category.MANAGE, Icon.BRIGHTNESS, true) { c ->
            if (Priv.isReady || Perms.canOverlay(c)) ok() else lim("Allow 'Display over other apps' (or Shizuku) so the screen can be woken")
        },

        // ---- system experience -----------------------------------------------------------
        Feature("island", "Capsule island", "Live activities in a capsule around the camera: calls, music, timers, transfers, sliders.", Category.SYSTEM, Icon.ISLAND, false) { c ->
            when {
                !Perms.canOverlay(c) -> no("Needs 'Display over other apps'")
                a11y(c) -> ok("Drawn above the status bar (accessibility overlay)")
                else -> lim("Works. Turn on the accessibility service so it can sit above the status bar")
            }
        },
        Feature("clip_history", "Clipboard history", "Everything you copied on any of your devices, in one list. Tap to copy it here, or paste it on another device.", Category.SYSTEM, Icon.HISTORY, true) { _ -> ok() },
        Feature("timer", "Cross-device timer", "Start a timer on one device and it counts down on the island of every device.", Category.SYSTEM, Icon.TIMER, true) { _ -> ok() },
        Feature("sound_sync", "Sound mode sync", "Switch one device to vibrate or silent and the others follow.", Category.SYSTEM, Icon.VOLUME, true) { c ->
            if (policyAccess(c)) ok() else lim("Follows 'vibrate'. Allow Do Not Disturb access to also follow 'silent'")
        },
        Feature("dnd_sync", "Do Not Disturb sync", "Do Not Disturb turns on and off on all your devices together.", Category.SYSTEM, Icon.MOON, true) { c ->
            if (policyAccess(c) || Priv.isReady) ok() else lim("Allow Do Not Disturb access so this device can follow")
        },
        Feature("link_monitor", "Link monitor", "Latency, speed and traffic of every connection, live.", Category.SYSTEM, Icon.RADAR, false) { _ -> ok() },

        // ---- former experimental (now regular) -----------------------------------------
        Feature("intercom", "Intercom", "Hold to talk: your voice plays on the other device right away.", Category.EXTRA, Icon.MIC, true, Policy.ASK) { c ->
            if (granted(c, Manifest.permission.RECORD_AUDIO)) ok() else lim("Can listen. Allow the microphone to talk")
        },
        Feature("offscreen", "Offscreen air gestures", "Control this device with hand gestures without touching it.", Category.EXTRA, Icon.HAND, false) { c ->
            when {
                !Perms.camera(c) -> lim("Allow the camera first")
                !Perms.canOverlay(c) -> lim("Needs 'Display over other apps'")
                else -> ok("Uses the front camera continuously while on: costs battery")
            }
        },
        Feature("aod", "Always-on display", "Clock, GIF and notifications on a black screen when the phone is locked.", Category.EXTRA, Icon.MOON, false) { c ->
            if (Perms.canOverlay(c)) ok() else lim("Works best with 'Display over other apps'")
        },
        Feature("udf", "Fingerprint target", "An on-screen fingerprint target for face-unlock phones.", Category.EXTRA, Icon.FINGERPRINT, false) { _ ->
            exp("Depends on how your phone's lock screen behaves")
        },
        Feature("smart_alerts", "Smart alerts", "Low battery, fully charged and device left / joined, from any device.", Category.EXTRA, Icon.BELL, false) { _ -> ok() },
    )

    fun byId(id: String): Feature? = all.firstOrNull { it.id == id }

    fun policy(id: String): Policy {
        val f = byId(id) ?: return Policy.NEVER
        return try { Policy.valueOf(Prefs.str("pol_$id", f.defaultPolicy.name)) } catch (_: Throwable) { f.defaultPolicy }
    }

    fun setPolicy(id: String, p: Policy) = Prefs.set("pol_$id", p.name)

    /** On / off switch per feature (separate from the policy). */
    fun enabled(id: String): Boolean = Syncs.on(id)
    fun setEnabled(id: String, on: Boolean) = Prefs.set("feat_$id", on)

    fun status(c: Context, id: String): Status = try { byId(id)?.check?.invoke(c) ?: no("Unknown feature") } catch (_: Throwable) { no("Couldn't check") }
}
