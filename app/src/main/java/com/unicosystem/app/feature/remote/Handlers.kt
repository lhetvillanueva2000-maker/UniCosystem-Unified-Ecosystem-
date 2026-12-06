package com.unicosystem.app.feature.remote

import android.accessibilityservice.AccessibilityService
import android.app.ActivityManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Notif
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.formatBytes
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.core.shizuku.Priv
import com.unicosystem.app.feature.files.FileTransfer
import com.unicosystem.app.feature.gestures.GestureActions
import com.unicosystem.app.feature.island.UniNotificationListener
import com.unicosystem.app.service.UniAccessibilityService
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream

/** Host-side implementations of every remote feature, plus incoming EVENT handling. */
object Handlers {
    private fun ok(msg: String = "", data: JSONObject = JSONObject()) = Remote.Result(Remote.OK, msg, data)
    private fun fail(msg: String) = Remote.Result(Remote.ERROR, msg)
    private fun na(msg: String) = Remote.Result(Remote.UNAVAILABLE, msg)
    private val me: String get() = Prefs.deviceName

    @Volatile private var torchOn = false
    private var torchId: String? = null

    fun registerAll(ctx: Context) {
        watchTorch(ctx)
        Syncs.start(ctx)

        Remote.register("find") { c, link, action, args, reply ->
            when (action) {
                "ring" -> { FindDevice.ring(c, link.peerName, args.optBoolean("flash", true)); reply(ok("$me is ringing")) }
                "stop" -> { FindDevice.stop(c); reply(ok("Stopped")) }
                "locate" -> FindDevice.locate(c) { loc ->
                    if (loc == null) reply(fail("$me couldn't get its location (location off or not allowed)"))
                    else reply(ok("Location found", JSONObject().put("lat", loc.latitude).put("lon", loc.longitude).put("acc", loc.accuracy.toDouble()).put("age", (System.currentTimeMillis() - loc.time) / 1000)))
                }
                else -> reply(FindNet.handle(c, link, action, args) ?: na("Unknown action"))
            }
        }

        Remote.register("info") { c, _, _, _, reply -> reply(ok("", deviceReport(c))) }

        Remote.register("lock") { _, _, _, _, reply ->
            val done = UniAccessibilityService.global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) || (Priv.isReady && Priv.key(KeyEvent.KEYCODE_SLEEP))
            reply(if (done) ok("$me is locked") else na("Turn on UniCosystem's accessibility service (or Shizuku) on $me"))
        }

        Remote.register("wake") { c, _, _, _, reply ->
            var done = Priv.isReady && Priv.key(KeyEvent.KEYCODE_WAKEUP)
            if (!done) done = try {
                @Suppress("DEPRECATION")
                val wl = (c.getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "uni:wake")
                wl.acquire(4000); true
            } catch (_: Throwable) { false }
            reply(if (done) ok("$me's screen is on") else na("Couldn't wake $me"))
        }

        Remote.register("media_remote") { c, _, action, _, reply ->
            val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            fun key(k: Int) { am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, k)); am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, k)) }
            when (action) {
                "play_pause" -> key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                "next" -> key(KeyEvent.KEYCODE_MEDIA_NEXT)
                "prev" -> key(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                "vol_up" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
                "vol_down" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
            }
            // give the player a moment, then report what's playing
            com.unicosystem.app.core.Ui.postDelayed(if (action == "get") 0 else 350) { reply(ok("", nowPlaying(c))) }
        }

        Remote.register("toggles") { c, _, action, args, reply -> toggles(c, action, args, reply) }

        Remote.register("apps") { c, link, action, args, reply ->
            when (action) {
                "list" -> reply(ok("", JSONObject().put("apps", appList(c))))
                "launch" -> reply(launchApp(c, args.optString("pkg"), link.peerName))
                else -> reply(na("Unknown action"))
            }
        }

        Remote.register("open_link") { c, link, _, args, reply -> reply(openLink(c, args.optString("url"), args.optString("text"), link.peerName)) }

        Remote.register("remote_keyboard") { c, _, action, args, reply -> reply(keyboard(c, action, args)) }

        Remote.register("touchpad") { c, link, action, _, reply ->
            when (action) {
                "start" -> reply(Cursor.start(c, link))
                "stop", "end" -> { Cursor.stop(link.peerId); reply(ok("")) }
                else -> reply(na("Unknown action"))
            }
        }

        Remote.register("remote_screenshot") { c, link, _, _, reply ->
            val svc = UniAccessibilityService.instance ?: return@register reply(na("Turn on UniCosystem's accessibility service on $me"))
            svc.takeShot { bmp ->
                if (bmp == null) { reply(fail("$me couldn't take the screenshot (some apps block it)")); return@takeShot }
                Thread {
                    try {
                        val dir = File(c.cacheDir, "shots").also { it.mkdirs() }
                        dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 3_600_000 }?.forEach { it.delete() }
                        val f = File(dir, "Screenshot_${me.replace(Regex("[^A-Za-z0-9]"), "_")}_${System.currentTimeMillis() / 1000}.jpg")
                        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                        bmp.recycle()
                        reply(ok("Screenshot on its way"))
                        FileTransfer.sendStream(f.name, f.length(), "image/jpeg", link, FileTransfer.PURPOSE_VIEW) { FileInputStream(f) }
                    } catch (t: Throwable) { reply(fail("Couldn't save the screenshot")) }
                }.start()
            }
        }

        Remote.register("remote_camera") { c, link, action, args, reply ->
            when (action) {
                "start" -> reply(RemoteCamera.hostStart(c, link, args.optBoolean("front", false)))
                "switch" -> { RemoteCamera.hostSwitch(); reply(ok("")) }
                "stop" -> { RemoteCamera.hostStop(c); reply(ok("")) }
                else -> reply(na("Unknown action"))
            }
        }

        Remote.register("intercom") { _, link, action, _, reply ->
            when (action) {
                "open" -> { Intercom.allow(link); reply(ok("Talking to $me")) }
                "end", "stop" -> { Intercom.revoke(link.peerId); reply(ok("")) }
                else -> reply(na("Unknown action"))
            }
        }

        Remote.register("timer") { c, link, action, args, reply ->
            when (action) {
                "start" -> { Timers.start(c, args.optLong("seconds", 60), args.optString("label", "Timer"), link.peerName, broadcast = false); reply(ok("Timer running on $me")) }
                "stop", "end" -> { Timers.cancel(c, broadcast = false); reply(ok("")) }
                else -> reply(na("Unknown action"))
            }
        }

        Remote.register("call_relay") { c, _, action, _, reply ->
            when (action) {
                "answer" -> { GestureActions.perform(c, "ANSWER"); reply(if (Perms.answerCalls(c)) ok("Answered on $me") else na("Allow 'Phone' on $me to answer remotely")) }
                "end" -> { GestureActions.perform(c, "END_CALL"); reply(if (Perms.answerCalls(c)) ok("Hung up") else na("Allow 'Phone' on $me")) }
                else -> reply(na("Unknown action"))
            }
        }

        Remote.register("air_remote") { c, _, _, args, reply ->
            val ev = args.optString("event")
            val act = GestureActions.actionFor(ev)
            if (act == "REMOTE" || act == "NONE") reply(na("No action set for that gesture on $me"))
            else { GestureActions.perform(c, act); reply(ok(GestureActions.actionTitle(act))) }
        }

        // v2.2: this device's clipboard history, for the shared Clipboard page
        Remote.register("notif_center") { c, link, action, args, reply ->
            reply(com.unicosystem.app.feature.notifs.NotifCenter.handle(c, action, args, link.peerName))
        }
        // v2.2: links, videos and text shared from another device (Open button / auto-open)
        Remote.register("share_in") { c, link, _, args, reply -> reply(com.unicosystem.app.feature.files.Shared.receive(c, link, args)) }
        // v2.2: app windows (offer / accept / back / close / pull)
        Remote.register("app_window") { c, link, action, args, reply ->
            com.unicosystem.app.feature.windows.AppWindows.handle(c, link, action, args, reply)
        }
        Remote.register("clip_history") { _, link, action, args, reply ->
            when (action) {
                "list" -> reply(ok("", JSONObject().put("items", com.unicosystem.app.feature.clipboard.ClipHistory.toJson())))
                "put" -> {
                    val t = args.optString("text")
                    if (t.isEmpty()) reply(fail("Nothing to copy")) else {
                        com.unicosystem.app.feature.clipboard.ClipboardSync.setLocal(t, quiet = true)
                        com.unicosystem.app.feature.clipboard.ClipHistory.add(t, "From ${link.peerName}", link.peerName)
                        com.unicosystem.app.feature.island.IslandController.eco("Copied from ${link.peerName}", t.take(60))
                        reply(ok("Copied on $me"))
                    }
                }
                else -> reply(na("Unknown action"))
            }
        }

        // these two are policy gates for the v1 screen / file features (see ScreenHost / RemoteFiles)
        Remote.register("screen") { _, _, _, _, reply -> reply(ok()) }
        Remote.register("browse") { _, _, _, _, reply -> reply(ok()) }
        Remote.register("sound_sync") { _, _, _, _, reply -> reply(ok()) }
        Remote.register("dnd_sync") { _, _, _, _, reply -> reply(ok()) }
    }

    // ---- events ------------------------------------------------------------------------------

    fun onEvent(ctx: Context, link: PeerLink, kind: String, d: JSONObject) {
        when (kind) {
            "tp" -> Cursor.onEvent(ctx, link, d)
            "notif" -> Syncs.showMirrored(ctx, link, d)
            "notif_rm" -> Syncs.removeMirrored(ctx, link, d)
            "call" -> Syncs.onRemoteCall(ctx, link, d)
            "sound" -> Syncs.applySound(ctx, d)
            "dnd" -> Syncs.applyDnd(ctx, d)
            "timer" -> Timers.onEvent(ctx, link, d)
            "handoff" -> com.unicosystem.app.feature.handoff.Handoff.onEvent(ctx, link, d)
            "loc" -> FindNet.onLoc(link, d)
            "lost_state" -> FindNet.onLostState(link, d)
            "handoff_taken" -> com.unicosystem.app.feature.handoff.Handoff.onTaken(ctx, link, d)
            "win_cancel", "win_closed" -> com.unicosystem.app.feature.windows.WinViewer.onEvent(ctx, link, kind, d)
            "find_found" -> com.unicosystem.app.feature.island.IslandController.eco("Found", "${link.peerName} was found")
        }
    }

    // ---- info --------------------------------------------------------------------------------

    fun deviceReport(c: Context): JSONObject {
        val o = JSONObject()
        o.put("name", me)
        o.put("model", "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}")
        o.put("android", "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        o.put("patch", Build.VERSION.SECURITY_PATCH)
        try {
            val st = StatFs(Environment.getDataDirectory().path)
            o.put("storage", "${formatBytes(st.availableBytes)} free of ${formatBytes(st.totalBytes)}")
        } catch (_: Throwable) {}
        try {
            val mi = ActivityManager.MemoryInfo()
            (c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
            o.put("memory", "${formatBytes(mi.availMem)} free of ${formatBytes(mi.totalMem)}")
        } catch (_: Throwable) {}
        try {
            val i = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (i != null) {
                val l = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                val t = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
                val health = when (i.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
                    BatteryManager.BATTERY_HEALTH_GOOD -> "good"; BatteryManager.BATTERY_HEALTH_OVERHEAT -> "overheating"
                    BatteryManager.BATTERY_HEALTH_DEAD -> "worn out"; BatteryManager.BATTERY_HEALTH_COLD -> "cold"
                    else -> "unknown"
                }
                val plug = when (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)) {
                    BatteryManager.BATTERY_PLUGGED_AC -> ", charging (AC)"; BatteryManager.BATTERY_PLUGGED_USB -> ", charging (USB)"
                    BatteryManager.BATTERY_PLUGGED_WIRELESS -> ", charging (wireless)"; else -> ""
                }
                o.put("battery", "$l%$plug · health $health · ${"%.1f".format(t)} °C")
            }
        } catch (_: Throwable) {}
        val up = SystemClock.elapsedRealtime() / 1000
        o.put("uptime", "${up / 86400}d ${(up % 86400) / 3600}h ${(up % 3600) / 60}m")
        val dm = c.resources.displayMetrics
        val hz = try { (c.getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager).getDisplay(0).refreshRate } catch (_: Throwable) { 60f }
        o.put("screen", "${dm.widthPixels}×${dm.heightPixels} · ${dm.densityDpi} dpi · ${hz.toInt()} Hz")
        try {
            @Suppress("DEPRECATION")
            val rssi = (c.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).connectionInfo.rssi
            if (rssi > -127 && rssi < 0) o.put("wifi", "$rssi dBm (${if (rssi > -55) "excellent" else if (rssi > -67) "good" else if (rssi > -78) "fair" else "weak"})")
        } catch (_: Throwable) {}
        o.put("helpers", listOfNotNull(if (Priv.isReady) "Shizuku" else null, if (UniAccessibilityService.available) "Accessibility" else null,
            if (Perms.notificationListenerOn(c)) "Notification access" else null).joinToString(", ").ifEmpty { "none" })
        return o
    }

    // ---- media -------------------------------------------------------------------------------

    fun nowPlaying(c: Context): JSONObject {
        val o = JSONObject()
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        o.put("vol", am.getStreamVolume(AudioManager.STREAM_MUSIC)).put("volMax", am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
        o.put("active", am.isMusicActive)
        if (!Perms.notificationListenerOn(c)) return o
        try {
            val msm = c.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            val list = msm.getActiveSessions(ComponentName(c, UniNotificationListener::class.java))
            val mc = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull() ?: return o
            val md = mc.metadata
            o.put("title", md?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE) ?: "")
            o.put("artist", md?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST) ?: "")
            o.put("playing", mc.playbackState?.state == PlaybackState.STATE_PLAYING)
            o.put("app", try { c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(mc.packageName, 0)).toString() } catch (_: Throwable) { mc.packageName })
        } catch (_: Throwable) {}
        return o
    }

    // ---- toggles -----------------------------------------------------------------------------

    private fun watchTorch(c: Context) {
        try {
            val cm = c.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            torchId = cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            cm.registerTorchCallback(object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(id: String, enabled: Boolean) { if (id == torchId) torchOn = enabled }
            }, null)
        } catch (_: Throwable) {}
    }

    fun setTorch(c: Context, on: Boolean): Boolean = try {
        val id = torchId ?: throw IllegalStateException()
        (c.getSystemService(Context.CAMERA_SERVICE) as CameraManager).setTorchMode(id, on); true
    } catch (_: Throwable) { false }

    private fun toggleState(c: Context): JSONObject {
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val nm = c.getSystemService(NotificationManager::class.java)
        val o = JSONObject()
        o.put("torch", torchOn).put("hasTorch", torchId != null)
        o.put("music", am.getStreamVolume(AudioManager.STREAM_MUSIC)).put("musicMax", am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
        o.put("ring", am.getStreamVolume(AudioManager.STREAM_RING)).put("ringMax", am.getStreamMaxVolume(AudioManager.STREAM_RING))
        o.put("ringer", am.ringerMode)
        o.put("dnd", nm.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL)
        o.put("brightness", try { Settings.System.getInt(c.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f } catch (_: Throwable) { -1f })
        o.put("autoBrightness", try { Settings.System.getInt(c.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE) == 1 } catch (_: Throwable) { false })
        o.put("wifi", try { (c.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).isWifiEnabled } catch (_: Throwable) { false })
        o.put("bt", try { (c.getSystemService(BluetoothManager::class.java)).adapter?.isEnabled == true } catch (_: Throwable) { false })
        o.put("canBrightness", Features.canWriteSettings(c) || Priv.isReady)
        o.put("canDnd", Features.policyAccess(c) || Priv.isReady)
        o.put("canRadio", Priv.isReady)
        return o
    }

    private fun toggles(c: Context, action: String, a: JSONObject, reply: (Remote.Result) -> Unit) {
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val res: Remote.Result = when (action) {
            "state", "get" -> ok("", toggleState(c))
            "torch" -> if (setTorch(c, a.optBoolean("on"))) ok() else na("$me has no flashlight it can switch")
            "volume" -> {
                val stream = if (a.optString("stream") == "ring") AudioManager.STREAM_RING else AudioManager.STREAM_MUSIC
                try { am.setStreamVolume(stream, a.optInt("value").coerceIn(0, am.getStreamMaxVolume(stream)), 0); ok() }
                catch (_: SecurityException) { na("$me needs Do Not Disturb access to change that volume") }
            }
            "brightness" -> {
                val v = (a.optDouble("value", 0.5) * 255).toInt().coerceIn(1, 255)
                when {
                    Features.canWriteSettings(c) -> try {
                        Settings.System.putInt(c.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, 0)
                        Settings.System.putInt(c.contentResolver, Settings.System.SCREEN_BRIGHTNESS, v); ok()
                    } catch (_: Throwable) { fail("Couldn't change brightness") }
                    Priv.isReady -> { Priv.execAsync("settings put system screen_brightness_mode 0; settings put system screen_brightness $v"); ok() }
                    else -> na("On $me, allow UniCosystem to 'Modify system settings' (Tools → Remote quick toggles)")
                }
            }
            "autoBrightness" -> when {
                Features.canWriteSettings(c) -> { Settings.System.putInt(c.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, if (a.optBoolean("on")) 1 else 0); ok() }
                Priv.isReady -> { Priv.execAsync("settings put system screen_brightness_mode ${if (a.optBoolean("on")) 1 else 0}"); ok() }
                else -> na("On $me, allow 'Modify system settings'")
            }
            "dnd" -> setDnd(c, a.optBoolean("on"))
            "ringer" -> setRinger(c, a.optInt("mode", AudioManager.RINGER_MODE_NORMAL))
            "wifi" -> if (Priv.isReady) { Priv.execAsync("svc wifi ${if (a.optBoolean("on")) "enable" else "disable"}"); ok() }
                else na("Android lets only Shizuku (or you, by hand) switch Wi-Fi. Start Shizuku on $me")
            "bt" -> if (Priv.isReady) { val on = if (a.optBoolean("on")) "enable" else "disable"; Priv.execAsync("svc bluetooth $on || cmd bluetooth_manager $on"); ok() }
                else na("Android lets only Shizuku (or you, by hand) switch Bluetooth. Start Shizuku on $me")
            else -> na("Unknown toggle")
        }
        // report fresh state after the change settles
        if (res.ok && action != "state" && action != "get") com.unicosystem.app.core.Ui.postDelayed(500) { reply(ok(res.message, toggleState(c))) }
        else reply(res)
    }

    fun setDnd(c: Context, on: Boolean): Remote.Result {
        val nm = c.getSystemService(NotificationManager::class.java)
        return when {
            Features.policyAccess(c) -> { nm.setInterruptionFilter(if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL); ok() }
            Priv.isReady -> { Priv.execAsync("cmd notification set_dnd ${if (on) "priority" else "off"}"); ok() }
            else -> na("On $me, allow Do Not Disturb access for UniCosystem")
        }
    }

    fun setRinger(c: Context, mode: Int): Remote.Result {
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return try { am.ringerMode = mode; ok() } catch (_: SecurityException) {
            if (mode == AudioManager.RINGER_MODE_SILENT) { try { am.ringerMode = AudioManager.RINGER_MODE_VIBRATE } catch (_: Throwable) {}; na("$me switched to vibrate (silent needs Do Not Disturb access there)") }
            else na("$me needs Do Not Disturb access for that")
        }
    }

    // ---- apps / links ------------------------------------------------------------------------

    private fun appList(c: Context): JSONArray {
        val pm = c.packageManager
        val ri = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val seen = HashSet<String>()
        val items = ri.mapNotNull { r ->
            val pkg = r.activityInfo.packageName
            if (pkg == c.packageName || !seen.add(pkg)) null else (r.loadLabel(pm)?.toString() ?: pkg) to pkg
        }.sortedBy { it.first.lowercase() }
        val a = JSONArray()
        for ((label, pkg) in items) a.put(JSONObject().put("l", label).put("p", pkg))
        return a
    }

    /** Starts an activity from the background: directly when allowed, else via a tap-to-open notification. */
    fun startOrNotify(c: Context, i: Intent, title: String, from: String): Boolean {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Perms.canOverlay(c)) { try { c.startActivity(i); return true } catch (_: Throwable) {} }
        val id = Notif.ID_ALERT_BASE + 400 + (title.hashCode() and 0x3f)
        val pi = PendingIntent.getActivity(c, id, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        Notif.notify(c, id, Notif.builder(c, Notif.CH_ALERT).setSmallIcon(android.R.drawable.ic_menu_send)
            .setContentTitle(title).setContentText("From $from · tap to open").setContentIntent(pi).setAutoCancel(true).build())
        return false
    }

    private fun launchApp(c: Context, pkg: String, from: String): Remote.Result {
        if (pkg.isEmpty() || !pkg.matches(Regex("[A-Za-z0-9_.]+"))) return fail("Bad app id")
        if (Priv.isReady) { Priv.execAsync("monkey -p $pkg -c android.intent.category.LAUNCHER 1"); return ok("Opening on $me") }
        val i = c.packageManager.getLaunchIntentForPackage(pkg) ?: return na("That app isn't on $me")
        val label = try { c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg, 0)).toString() } catch (_: Throwable) { pkg }
        return if (startOrNotify(c, i, "Open $label", from)) ok("Opening on $me") else ok("Sent to $me as a notification (tap it there)")
    }

    private fun openLink(c: Context, url: String, text: String, from: String): Remote.Result {
        if (url.isNotEmpty()) {
            val u = Uri.parse(url)
            if (u.scheme !in setOf("http", "https", "geo", "tel", "mailto", "market")) return fail("Only web, map, phone and mail links can be opened")
            val i = Intent(Intent.ACTION_VIEW, u)
            return if (startOrNotify(c, i, "Link from $from", from)) ok("Opened on $me") else ok("Sent to $me as a notification")
        }
        if (text.isNotEmpty()) {
            try { (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("UniCosystem", text)) } catch (_: Throwable) {}
            val id = Notif.ID_ALERT_BASE + 450
            Notif.notify(c, id, Notif.builder(c, Notif.CH_ALERT).setSmallIcon(android.R.drawable.ic_menu_edit)
                .setContentTitle("Text from $from (copied)").setContentText(text.take(200))
                .setStyle(android.app.Notification.BigTextStyle().bigText(text.take(2000))).setAutoCancel(true).build())
            return ok("Text is on $me's clipboard")
        }
        return fail("Nothing to open")
    }

    // ---- keyboard ----------------------------------------------------------------------------

    private fun keyboard(c: Context, action: String, a: JSONObject): Remote.Result {
        val svc = UniAccessibilityService.instance
        when (action) {
            "type" -> {
                val t = a.optString("text")
                if (t.isEmpty()) return ok()
                val ascii = t.all { it.code in 32..126 }
                if (Priv.isReady && ascii) {
                    val esc = t.replace("'", "'\\''").replace(" ", "%s")
                    Priv.execAsync("input text '$esc'"); return ok()
                }
                if (svc != null && svc.typeText(t)) return ok()
                try { (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("UniCosystem", t)) } catch (_: Throwable) {}
                return na(if (svc == null) "Text copied to $me's clipboard (turn on accessibility there to type directly)" else "No text box is selected on $me. Text copied to its clipboard")
            }
            "key" -> {
                val k = a.optString("key")
                if (Priv.isReady) {
                    val code = when (k) { "enter" -> KeyEvent.KEYCODE_ENTER; "backspace" -> KeyEvent.KEYCODE_DEL; "tab" -> KeyEvent.KEYCODE_TAB; else -> -1 }
                    if (code > 0 && Priv.key(code)) return ok()
                }
                val done = when (k) { "enter" -> svc?.imeEnter() ?: false; "backspace" -> svc?.backspace() ?: false; else -> false }
                return if (done) ok() else na("Turn on accessibility (or Shizuku) on $me for special keys")
            }
        }
        return na("Unknown action")
    }

    fun log(msg: String) = Diag.log("remote", msg)
}
