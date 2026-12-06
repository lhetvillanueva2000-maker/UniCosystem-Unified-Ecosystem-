package com.unicosystem.app.feature.gestures

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.webkit.WebView
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Notif
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs

/**
 * Offscreen air gestures: the gesture engine runs in a 2x2 pixel WebView while you use other apps
 * (or the phone lies on a table). Needs the camera permission and the "display over other apps"
 * permission; Android shows its green camera indicator whenever this is running.
 */
class GestureService : Service() {
    private var web: WebView? = null
    private var wm: WindowManager? = null
    private val ui = Handler(Looper.getMainLooper())

    companion object {
        const val ACTION_STOP = "uni.gesture.stop"
        @Volatile var running = false
            private set

        fun start(ctx: Context) {
            if (!Perms.camera(ctx) || !Perms.canOverlay(ctx)) return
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
            .setContentText("The camera is watching for your hand. Tap Stop to turn off.")
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
        try {
            startForeground(Notif.ID_GESTURE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } catch (t: Throwable) {
            Diag.err("air", "cannot start camera service", t)
            stopSelf(); return START_NOT_STICKY
        }
        if (web == null) attach()
        running = true
        return START_STICKY
    }

    private fun attach() {
        ui.post {
            try {
                val w = WebView(applicationContext)
                AirWeb.setup(applicationContext, w, AirBridge(gestureCb = { type ->
                    ui.post { GestureActions.handleOffscreen(applicationContext, type) }
                }))
                val lp = WindowManager.LayoutParams(
                    2, 2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.TRANSLUCENT
                )
                lp.gravity = Gravity.TOP or Gravity.START
                wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
                wm!!.addView(w, lp)
                web = w
                val perf = when (Prefs.int("air_latency", 0)) { 1 -> "high"; 2 -> "low"; else -> "balanced" }
                w.loadUrl(AirWeb.url("lab.html", "headless=1&autostart=1&perf=$perf"))
                Diag.log("air", "offscreen engine started")
            } catch (t: Throwable) {
                Diag.err("air", "offscreen attach", t)
                stopSelf()
            }
        }
    }

    override fun onDestroy() {
        running = false
        val w = web
        web = null
        if (w != null) {
            try { w.evaluateJavascript("try{window.uniStopAllMedia&&window.uniStopAllMedia();window.uniStopCamera&&window.uniStopCamera();}catch(e){}", null) } catch (_: Throwable) {}
            try { wm?.removeView(w) } catch (_: Throwable) {}
            try { w.loadUrl("about:blank") } catch (_: Throwable) {}
            w.destroy()
        }
        super.onDestroy()
    }
}
