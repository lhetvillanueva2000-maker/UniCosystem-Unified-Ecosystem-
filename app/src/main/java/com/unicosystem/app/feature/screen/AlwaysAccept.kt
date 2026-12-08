package com.unicosystem.app.feature.screen

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Notif
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.shizuku.Priv

/**
 * "Always accept" screen sharing: a paired device's request starts the share straight away and you
 * only get a notification ("Your screen is being shared with …", with Stop).
 *
 * Android itself asks "Start recording or casting?" before any app may capture the screen. With
 * Shizuku running, UniCosystem gives itself Android's screen-capture permission once
 * (`appops set … PROJECT_MEDIA allow`), so that question is skipped too. Without Shizuku, Android
 * still shows its question every time: no app can switch that off by itself.
 *
 * Only paired devices can ask, a backup never turns this on, and turning it off puts Android's
 * permission back to "ask".
 */
object AlwaysAccept {
    const val KEY = "scr_always_accept"

    val on: Boolean get() = Prefs.bool(KEY, false)

    fun enable(ctx: Context, done: (systemSkips: Boolean) -> Unit) {
        Prefs.set(KEY, true)
        Prefs.set("scr_always_accept_at", System.currentTimeMillis())
        Diag.log("screen", "always accept: on")
        grantSystem(ctx, done)
    }

    fun disable(ctx: Context) {
        Prefs.set(KEY, false)
        Diag.log("screen", "always accept: off")
        if (Priv.isReady) Priv.execAsync("appops set ${ctx.packageName} PROJECT_MEDIA default")
    }

    /** With Shizuku: let Android skip its own screen-capture question for this app. */
    fun grantSystem(ctx: Context, done: ((Boolean) -> Unit)? = null) {
        if (!Priv.isReady) { done?.invoke(false); return }
        val pkg = ctx.packageName
        Priv.execAsync("appops set $pkg PROJECT_MEDIA allow && appops get $pkg PROJECT_MEDIA") { out ->
            val ok = out?.contains("allow", ignoreCase = true) == true
            Diag.log("screen", "PROJECT_MEDIA allow via Shizuku: ${if (ok) "ok" else "failed"}")
            done?.invoke(ok)
        }
    }

    /** A request came in while Always accept is on: start without our prompt. */
    fun autoStart(ctx: Context) {
        val app = ctx.applicationContext
        grantSystem(app) // re-assert quietly: some phones reset app-ops after an update
        val i = Intent(app, ScreenGrantActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(ScreenGrantActivity.EXTRA_AUTO, true)
        try { app.startActivity(i) } catch (t: Throwable) {
            Diag.err("screen", "always accept: couldn't start", t)
            if (Priv.isReady) Priv.execAsync("am start -n ${app.packageName}/${ScreenGrantActivity::class.java.name} --ez ${ScreenGrantActivity.EXTRA_AUTO} true")
        }
    }

    /** "Your screen is being shared with …" with a Stop button. */
    fun notifyStarted(ctx: Context, peerName: String, control: Boolean) {
        val stop = PendingIntent.getService(
            ctx, 3, Intent(ctx, ScreenCaptureService::class.java).setAction(ScreenCaptureService.ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notif.builder(ctx, Notif.CH_ALERT)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Your screen is being shared with $peerName")
            .setContentText(if (control) "They can see and touch it. Accepted automatically (Always accept is on)." else "Accepted automatically (Always accept is on).")
            .setStyle(Notification.BigTextStyle().bigText(
                (if (control) "$peerName can see and touch your screen." else "$peerName can see your screen.") +
                    " It was accepted automatically because Always accept is on. Tap Stop to end it, or turn Always accept off in Settings → Sharing."))
            .setAutoCancel(true)
            .setTimeoutAfter(60_000)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
        Notif.notify(ctx, Notif.ID_ALERT_BASE + 2, n)
        // and a short note on the island, if it's running
        runCatching { com.unicosystem.app.feature.island.IslandController.eco("Screen shared with $peerName", "Accepted automatically") }
    }
}
