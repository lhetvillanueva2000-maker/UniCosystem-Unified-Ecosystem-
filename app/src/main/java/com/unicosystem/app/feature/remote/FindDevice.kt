package com.unicosystem.app.feature.remote

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.location.Location
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Notif
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.dp
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.label

/**
 * Find my device: rings at alarm volume (works on silent / vibrate because it uses the alarm
 * stream; Do Not Disturb "alarms" rules still apply on some phones), vibrates, blinks the
 * flashlight and shows a full-screen "Found it" window. Stops by itself after 90 seconds.
 */
object FindDevice {
    private const val NOTIF_ID = 3200
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var savedVolume = -1
    @Volatile var ringing = false
        private set
    @Volatile var from = ""
        private set
    private var flashOn = false
    var onStopped: (() -> Unit)? = null

    fun ring(ctx: Context, fromName: String, flash: Boolean) {
        stop(ctx)
        ringing = true
        from = fromName
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        try {
            savedVolume = am.getStreamVolume(AudioManager.STREAM_ALARM)
            am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        } catch (_: Throwable) { savedVolume = -1 }
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            player = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                setDataSource(ctx, uri)
                isLooping = true
                prepare()
                start()
            }
        } catch (t: Throwable) { Diag.err("find", "sound", t) }
        try {
            val v = ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 600, 300, 600, 900), 0))
        } catch (_: Throwable) {}
        if (flash) blink(ctx)

        val i = Intent(ctx, FindActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi = PendingIntent.getActivity(ctx, NOTIF_ID, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stopPi = PendingIntent.getActivity(ctx, NOTIF_ID + 1, Intent(i).putExtra("stop", true), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notif.builder(ctx, Notif.CH_FIND)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("$fromName is looking for this device")
            .setContentText("Tap Found it to stop the sound")
            .setCategory(android.app.Notification.CATEGORY_ALARM)
            .setFullScreenIntent(pi, true)
            .setContentIntent(pi)
            .setOngoing(true)
            .addAction(android.app.Notification.Action.Builder(null, "Found it", stopPi).build())
            .build()
        Notif.notify(ctx, NOTIF_ID, n)
        if (Perms.canOverlay(ctx)) try { ctx.startActivity(i) } catch (_: Throwable) {}
        main.postDelayed({ if (ringing) stop(ctx) }, 90_000)
    }

    private fun blink(ctx: Context) {
        main.post(object : Runnable {
            override fun run() {
                if (!ringing) { Handlers.setTorch(ctx, false); return }
                flashOn = !flashOn
                Handlers.setTorch(ctx, flashOn)
                main.postDelayed(this, if (flashOn) 180 else 520)
            }
        })
    }

    fun stop(ctx: Context) {
        val was = ringing
        ringing = false
        main.removeCallbacksAndMessages(null)
        try { player?.stop() } catch (_: Throwable) {}
        try { player?.release() } catch (_: Throwable) {}
        player = null
        try { (ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator).cancel() } catch (_: Throwable) {}
        if (savedVolume >= 0) try { (ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager).setStreamVolume(AudioManager.STREAM_ALARM, savedVolume, 0) } catch (_: Throwable) {}
        savedVolume = -1
        if (flashOn) { Handlers.setTorch(ctx, false); flashOn = false }
        Notif.cancel(ctx, NOTIF_ID)
        if (was) onStopped?.invoke()
    }

    /** Best-effort location: a fresh fix if possible (15 s), otherwise the last known one. */
    fun locate(ctx: Context, done: (Location?) -> Unit) {
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) { done(null); return }
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        var answered = false
        val finish: (Location?) -> Unit = { l -> if (!answered) { answered = true; done(l) } }
        val last = try {
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
                .mapNotNull { p -> try { lm.getLastKnownLocation(p) } catch (_: SecurityException) { null } }
                .maxByOrNull { it.time }
        } catch (_: Throwable) { null }
        val providers = listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { try { lm.isProviderEnabled(it) } catch (_: Throwable) { false } }
        if (providers.isEmpty()) { finish(last); return }
        val cancel = CancellationSignal()
        for (p in providers) try {
            lm.getCurrentLocation(p, cancel, ctx.mainExecutor) { l -> if (l != null) { cancel.cancel(); finish(l) } }
        } catch (_: Throwable) {}
        main.postDelayed({ cancel.cancel(); finish(last) }, 15_000)
    }
}

/** Full-screen "someone is looking for this device" window with a pulsing ring and "Found it". */
class FindActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        if (intent.getBooleanExtra("stop", false) || !FindDevice.ringing) { found(); return }
        val root = FrameLayout(this)
        root.setBackgroundColor(0xFF02040C.toInt())
        root.addView(Pulse(this), FrameLayout.LayoutParams(-1, -1))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        col.add(label(Prefs.deviceName, 30f, Theme.TEXT, Theme.light, Gravity.CENTER))
        col.add(label("${FindDevice.from} is looking for this device", 15f, Theme.TEXT2, gravity = Gravity.CENTER), top = 8, bottom = 30)
        col.add(GlassButton(this, "Found it", primary = true) { found() }, w = (220f.dp).toInt())
        root.addView(col, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).also { it.bottomMargin = (90f.dp).toInt() })
        setContentView(root)
        FindDevice.onStopped = { if (!isFinishing) finish() }
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        if (i.getBooleanExtra("stop", false)) found()
    }

    private fun found() {
        if (FindDevice.ringing) {
            FindDevice.stop(this)
            Remote.broadcastEvent("find_found")
        }
        finish()
    }

    override fun onDestroy() {
        FindDevice.onStopped = null
        super.onDestroy()
    }

    private class Pulse(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val t0 = System.nanoTime()
        override fun onDraw(cv: Canvas) {
            val t = (System.nanoTime() - t0) / 1e9f
            val cx = width / 2f
            val cy = height * 0.40f
            for (k in 0 until 3) {
                val ph = ((t * 0.6f + k / 3f) % 1f)
                p.strokeWidth = (10f * (1f - ph) + 1f).dp
                p.color = Theme.withAlpha(Theme.accent, (1f - ph) * 0.9f)
                cv.drawCircle(cx, cy, (40f + ph * 160f).dp, p)
            }
            p.style = Paint.Style.FILL; p.color = Theme.accent
            cv.drawCircle(cx, cy, 30f.dp, p); p.style = Paint.Style.STROKE
            postInvalidateOnAnimation()
        }
    }
}
