package com.unicosystem.app.feature.remote

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.VibrationEffect
import android.os.Vibrator
import com.unicosystem.app.core.Notif
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.feature.island.IslandController
import org.json.JSONObject

/** Cross-device timer: counts down on the island and in a notification; rings when done. */
object Timers {
    private const val NOTIF_ID = 3250
    @Volatile var endAt = 0L
        private set
    @Volatile var label = ""
        private set
    val running: Boolean get() = endAt > System.currentTimeMillis()

    fun restore(ctx: Context) {
        val e = Prefs.str("timer_end", "0").toLongOrNull() ?: 0L
        if (e > System.currentTimeMillis()) { endAt = e; label = Prefs.str("timer_label", "Timer"); schedule(ctx); show(ctx, Prefs.str("timer_from", "")) }
    }

    fun start(ctx: Context, seconds: Long, lbl: String, from: String, broadcast: Boolean) {
        val s = seconds.coerceIn(5, 24 * 3600)
        endAt = System.currentTimeMillis() + s * 1000
        label = lbl.ifBlank { "Timer" }.take(40)
        Prefs.set("timer_end", endAt.toString()); Prefs.set("timer_label", label); Prefs.set("timer_from", from)
        schedule(ctx)
        show(ctx, from)
        if (broadcast) for (p in Hub.peers()) Remote.request(p, "timer", "start", JSONObject().put("seconds", s).put("label", label))
    }

    private fun show(ctx: Context, from: String) {
        IslandController.startTimer(label, endAt)
        val cancel = PendingIntent.getBroadcast(ctx, NOTIF_ID, Intent(ctx, TimerReceiver::class.java).setAction("cancel"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notif.builder(ctx, Notif.CH_TIMER)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(label)
            .setContentText(if (from.isNotEmpty() && from != Prefs.deviceName) "Started on $from" else "Counting down on all your devices")
            .setUsesChronometer(true).setChronometerCountDown(true).setWhen(endAt).setShowWhen(true)
            .setOngoing(true).setOnlyAlertOnce(true)
            .addAction(android.app.Notification.Action.Builder(null, "Cancel", cancel).build())
            .build()
        Notif.notify(ctx, NOTIF_ID, n)
    }

    private fun pi(ctx: Context) = PendingIntent.getBroadcast(ctx, NOTIF_ID + 1, Intent(ctx, TimerReceiver::class.java).setAction("fire"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun schedule(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        try {
            if (android.os.Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endAt, pi(ctx))
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endAt, pi(ctx))
        } catch (_: Throwable) {}
        // backup while the app is awake
        val target = endAt
        Ui.postDelayed((endAt - System.currentTimeMillis()).coerceAtLeast(0)) { if (endAt == target) fire(ctx) }
    }

    fun cancel(ctx: Context, broadcast: Boolean) {
        endAt = 0
        Prefs.set("timer_end", "0")
        try { (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pi(ctx)) } catch (_: Throwable) {}
        Notif.cancel(ctx, NOTIF_ID)
        IslandController.stopTimer()
        if (broadcast) for (p in Hub.peers()) Remote.request(p, "timer", "stop")
    }

    fun fire(ctx: Context) {
        if (endAt == 0L) return
        endAt = 0
        Prefs.set("timer_end", "0")
        IslandController.stopTimer()
        Notif.cancel(ctx, NOTIF_ID)
        Notif.notify(ctx, NOTIF_ID + 2, Notif.builder(ctx, Notif.CH_TIMER).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("$label is done").setAutoCancel(true).build())
        IslandController.eco("$label done", "Time's up")
        try {
            val r = RingtoneManager.getRingtone(ctx, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))
            r.audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
            r.play()
            Ui.postDelayed(6000) { try { r.stop() } catch (_: Throwable) {} }
        } catch (_: Throwable) {}
        try { (ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator).vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 200, 400, 200, 400), -1)) } catch (_: Throwable) {}
    }

    fun onEvent(ctx: Context, link: PeerLink, d: JSONObject) {}
}

class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            "fire" -> Timers.fire(c.applicationContext)
            "cancel" -> Timers.cancel(c.applicationContext, broadcast = true)
        }
    }
}
