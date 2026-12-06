package com.unicosystem.app.feature.island

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Gives the island access to notifications and to the active media sessions. */
class UniNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        instance = this
        IslandController.onListenerReady(this)
        com.unicosystem.app.feature.notifs.NotifCenter.changed()
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        IslandController.onNotificationPosted(this, sbn)
        try { com.unicosystem.app.feature.remote.Syncs.onLocalPosted(this, sbn) } catch (_: Throwable) {}
        com.unicosystem.app.feature.notifs.NotifCenter.changed()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        IslandController.onNotificationRemoved(sbn)
        try { com.unicosystem.app.feature.remote.Syncs.onLocalRemoved(sbn) } catch (_: Throwable) {}
        com.unicosystem.app.feature.notifs.NotifCenter.changed()
    }

    companion object {
        @Volatile var instance: UniNotificationListener? = null
    }
}
