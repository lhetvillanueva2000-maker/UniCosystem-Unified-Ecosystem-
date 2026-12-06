package com.unicosystem.app.core

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.unicosystem.app.core.shizuku.Priv

/**
 * Starting an activity while the phone is locked / our app is in the background is restricted by
 * Android. We try, in order: the Shizuku shell (exempt), a normal start (works with the overlay
 * permission) and finally a full-screen notification (how alarm clocks do it).
 */
object ActivityLauncher {
    fun launch(ctx: Context, cls: Class<*>, ints: Map<String, Int> = emptyMap(), notifId: Int = Notif.ID_ALERT_BASE + 9) {
        val i = Intent(ctx, cls).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION or
                Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
        )
        for ((k, v) in ints) i.putExtra(k, v)
        if (Priv.isReady) {
            val extras = ints.entries.joinToString(" ") { "--ei ${it.key} ${it.value}" }
            Priv.execAsync("am start -n ${ctx.packageName}/${cls.name} --activity-single-top --activity-no-animation --activity-exclude-from-recents $extras", 4000)
            return
        }
        try {
            ctx.startActivity(i)
        } catch (_: Throwable) {
            try {
                val pi = PendingIntent.getActivity(ctx, cls.name.hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                val n = Notif.builder(ctx, Notif.CH_ALERT)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("UniCosystem")
                    .setFullScreenIntent(pi, true)
                    .setCategory("alarm")
                    .setAutoCancel(true)
                    .build()
                Notif.notify(ctx, notifId, n)
            } catch (_: Throwable) {}
        }
    }
}
