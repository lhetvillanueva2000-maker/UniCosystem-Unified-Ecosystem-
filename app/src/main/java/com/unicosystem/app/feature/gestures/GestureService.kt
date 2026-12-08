package com.unicosystem.app.feature.gestures

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Notif
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs

/**
 * Offscreen air gestures: the HandSight engine runs headless (no window, no preview) while you use
 * other apps. It watches with one hand, a small frame and a low frame rate, and turns the camera off
 * while the screen is off or the phone is in battery saver, unless you ask it not to.
 * Android shows its green camera dot whenever the camera is actually on.
 */
class GestureService : Service() {
    private var tracker: HandTracker? = null
    private var screenReceiver: BroadcastReceiver? = null
    private val lastFired = HashMap<String, Long>()

    companion object {
        const val ACTION_STOP = "uni.gesture.stop"
        /** Same gesture again within this time is ignored (a held pose, a long swipe). */
        private const val COOLDOWN_MS = 900L

        @Volatile var running = false
            private set
        /** True while the camera is actually on (false while paused for the screen or battery). */
        @Volatile var watching = false
            private set

        fun start(ctx: Context) {
            if (!Perms.camera(ctx)) return
            ctx.startForegroundService(Intent(ctx, GestureService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, GestureService::class.java))
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { Prefs.setModule(Prefs.Module.OFFSCREEN, false); stopSelf(); return START_NOT_STICKY }
        val stop = PendingIntent.getService(
            this, 3, Intent(this, GestureService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notif.builder(this, Notif.CH_SERVICE)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Air gestures are on")
            .setContentText("The camera watches for your hand while the screen is on. Tap Stop to turn off.")
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
        try {
            startForeground(Notif.ID_GESTURE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } catch (t: Throwable) {
            Diag.err("air", "cannot start camera service", t)
            stopSelf(); return START_NOT_STICKY
        }
        if (tracker == null) attach()
        running = true
        return START_STICKY
    }

    private fun attach() {
        GestureActions.migrate()
        val t = HandTracker(this, HandTracker.Use.OFFSCREEN, withView = false)
        t.onPose = { hand, _ -> if (!hand.predicted) GestureActions.eventForPose(hand.pose)?.let { onPoseEvent(it) } }
        t.onMotion = { g, _ ->
            GestureActions.eventForMotion(g)?.let { ev ->
                if (ev == "GRAB") { lastGrab = SystemClock.uptimeMillis(); pendingFist?.let { fistHandler.removeCallbacks(it) }; pendingFist = null }
                fire(ev)
            }
        }
        tracker = t
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { updateWatching() }
        }
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        registerReceiver(r, f)
        screenReceiver = r
        updateWatching()
        Diag.log("air", "offscreen engine started")
    }

    /** Camera on only when it can be useful: screen on, and not in battery saver unless allowed. */
    private fun updateWatching() {
        val t = tracker ?: return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val screenOk = pm.isInteractive || Prefs.bool("air_screen_off", false)
        val saverOk = !pm.isPowerSaveMode || Prefs.bool("air_in_saver", false)
        val want = screenOk && saverOk
        if (want == watching) return
        watching = want
        if (want) t.start() else t.stop()
        Diag.log("air", if (want) "camera on" else "camera paused (${if (!screenOk) "screen off" else "battery saver"})")
    }

    // A grab is an open hand closing into a fist, so the engine also reports "fist". When grab does
    // something, the fist waits a moment and is dropped if it was really a grab (no pause by accident).
    private val fistHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var pendingFist: Runnable? = null
    private var lastGrab = 0L

    private fun onPoseEvent(ev: String) {
        if (ev != "FIST" || GestureActions.actionFor("GRAB") == "NONE") { fire(ev); return }
        if (SystemClock.uptimeMillis() - lastGrab < 500) return
        pendingFist?.let { fistHandler.removeCallbacks(it) }
        val r = Runnable { pendingFist = null; if (SystemClock.uptimeMillis() - lastGrab > 500) fire("FIST") }
        pendingFist = r
        fistHandler.postDelayed(r, 350)
    }

    private fun fire(eventId: String) {
        val now = SystemClock.uptimeMillis()
        if (now - (lastFired[eventId] ?: 0L) < COOLDOWN_MS) return
        lastFired[eventId] = now
        GestureActions.handleOffscreen(applicationContext, eventId)
    }

    override fun onDestroy() {
        pendingFist?.let { fistHandler.removeCallbacks(it) }
        running = false
        watching = false
        screenReceiver?.let { runCatching { unregisterReceiver(it) } }
        screenReceiver = null
        tracker?.release()
        tracker = null
        super.onDestroy()
    }
}
