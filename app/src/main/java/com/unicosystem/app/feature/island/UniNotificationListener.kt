package com.unicosystem.app.feature.island

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Gives the island access to notifications and to the active media sessions. */
class UniNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        instance = this
        IslandController.onListenerReady(this)
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        IslandController.onNotificationPosted(this, sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        IslandController.onNotificationRemoved(sbn)
    }

    companion object {
        @Volatile var instance: UniNotificationListener? = null
    }
}
