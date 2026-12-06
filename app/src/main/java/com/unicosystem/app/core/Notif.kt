package com.unicosystem.app.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

/** Notification channels + a few helpers used by every service. */
object Notif {
    const val CH_SERVICE = "uni_service"
    const val CH_TRANSFER = "uni_transfer"
    const val CH_ALERT = "uni_alert"
    const val CH_SCREEN = "uni_screen"

    const val ID_SERVICE = 1001
    const val ID_SCREEN = 1002
    const val ID_GESTURE = 1003
    const val ID_TRANSFER_BASE = 2000
    const val ID_ALERT_BASE = 3000

    fun init(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CH_SERVICE, "Ecosystem running", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Keeps your devices connected"
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_TRANSFER, "File transfers", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ALERT, "Requests", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Pairing, screen share and file requests"
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_SCREEN, "Screen sharing", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) }
        )
    }

    fun builder(ctx: Context, channel: String): Notification.Builder = Notification.Builder(ctx, channel)

    fun notify(ctx: Context, id: Int, n: Notification) {
        try {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(id, n)
        } catch (_: Throwable) {}
    }

    fun cancel(ctx: Context, id: Int) {
        try { (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(id) } catch (_: Throwable) {}
    }
}
