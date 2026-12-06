package com.unicosystem.app.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Notif
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.formatBytes
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.feature.clipboard.ClipboardSync
import com.unicosystem.app.feature.display.DisplayController
import com.unicosystem.app.feature.files.FileTransfer
import com.unicosystem.app.feature.files.RemoteFiles
import com.unicosystem.app.feature.files.TransferState
import com.unicosystem.app.feature.gestures.GestureService
import com.unicosystem.app.feature.island.IslandController
import com.unicosystem.app.feature.screen.ScreenHost
import com.unicosystem.app.feature.screen.ScreenViewer
import com.unicosystem.app.ui.MainActivity

/** The always-on heart of the app: owns the hub and starts / stops every feature. */
class EcosystemService : Service() {
    companion object {
        const val ACTION_STOP = "uni.eco.stop"
        @Volatile var running = false
            private set

        fun start(ctx: Context) {
            try { ctx.startForegroundService(Intent(ctx, EcosystemService::class.java)) } catch (t: Throwable) { Diag.err("service", "start", t) }
        }

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, EcosystemService::class.java)) }

        /** Re-apply module switches (called from the UI when something is toggled). */
        fun syncModules(ctx: Context) {
            if (!running) return
            IslandController.start(ctx)
            if (!Prefs.moduleOn(Prefs.Module.ISLAND, false)) IslandController.stop()
            if (Prefs.moduleOn(Prefs.Module.OFFSCREEN, false)) { if (!GestureService.running) GestureService.start(ctx) } else if (GestureService.running) GestureService.stop(ctx)
        }
    }

    private var lastPeerIds = emptySet<String>()
    private var lastBatteryPush = 0L

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val now = System.currentTimeMillis()
            if (now - lastBatteryPush > 60_000) { lastBatteryPush = now; Hub.pushState() }
        }
    }

    private val btLinks = HashSet<String>()

    private val shortcutsListener: () -> Unit = {
        com.unicosystem.app.core.Ui.post {
            com.unicosystem.app.feature.shortcuts.Widgets.refreshAll(this)
            com.unicosystem.app.feature.shortcuts.Tiles.refreshAll(this)
        }
    }

    private val hubListener = object : Hub.Listener {
        override fun onPeersChanged() {
            val ids = Hub.peers().map { it.peerId }.toSet()
            for (id in ids - lastPeerIds) Hub.link(id)?.let {
                if (it.viaBluetooth) IslandController.eco("${it.peerName} · Bluetooth only", "Works, but slower and less smooth than Wi-Fi")
                else IslandController.eco("Linked", it.peerName)
            }
            // a link that moved from Bluetooth to Wi-Fi
            for (l in Hub.peers()) {
                val was = btLinks.contains(l.peerId)
                if (was && !l.viaBluetooth && l.peerId in lastPeerIds) IslandController.eco("${l.peerName} · back on Wi-Fi", "Everything is fast again")
            }
            btLinks.clear(); for (l in Hub.peers()) if (l.viaBluetooth) btLinks.add(l.peerId)
            lastPeerIds = ids
            refreshNotification()
            com.unicosystem.app.core.Ui.post { com.unicosystem.app.feature.shortcuts.Widgets.refreshDevices(this@EcosystemService, force = true) }
        }

        override fun onPairFinished(name: String, ok: Boolean) {
            if (ok) IslandController.eco("Paired", name)
        }
    }

    private val fileListener = object : FileTransfer.Listener {
        private val lastProgress = HashMap<Long, Long>()
        override fun onTransfer(t: TransferState) {
            com.unicosystem.app.feature.fx.TransferOverlay.onTransfer(this@EcosystemService, t)
            if (t.outgoing || t.purpose != FileTransfer.PURPOSE_SAVE) return
            val id = Notif.ID_TRANSFER_BASE + (t.id % 500).toInt()
            if (t.finished) {
                lastProgress.remove(t.id)
                if (t.failed) { Notif.cancel(this@EcosystemService, id); return }
                val open = FileTransfer.openIntent(t)
                if (com.unicosystem.app.feature.files.Shared.fileReceived(this@EcosystemService, open)) {
                    IslandController.eco("Opened", t.name)
                    return
                }
                val b = Notif.builder(this@EcosystemService, Notif.CH_TRANSFER)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("Received ${t.name}")
                    .setContentText("From ${t.peerName} · ${formatBytes(t.size)}")
                    .setAutoCancel(true)
                if (open != null) {
                    val pi = PendingIntent.getActivity(this@EcosystemService, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                    b.setContentIntent(pi).addAction(Notification.Action.Builder(null, "Open", pi).build())
                }
                Notif.notify(this@EcosystemService, id, b.build())
                IslandController.eco("Received", t.name) { open?.let { startActivity(it) } }
                return
            }
            val now = System.currentTimeMillis()
            if (now - (lastProgress[t.id] ?: 0L) < 400) return
            lastProgress[t.id] = now
            val n = Notif.builder(this@EcosystemService, Notif.CH_TRANSFER)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Receiving ${t.name}")
                .setContentText("From ${t.peerName}")
                .setProgress(100, if (t.size > 0) (t.done * 100 / t.size).toInt() else 0, t.size <= 0)
                .setOngoing(true).setOnlyAlertOnce(true).build()
            Notif.notify(this@EcosystemService, id, n)
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Prefs.set("hubEnabled", false)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val types = if (android.os.Build.VERSION.SDK_INT >= 34)
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            else ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            startForeground(Notif.ID_SERVICE, notification(), types)
        } catch (t: Throwable) {
            Diag.err("service", "startForeground", t)
            stopSelf(); return START_NOT_STICKY
        }
        if (!running) boot()
        return START_STICKY
    }

    private fun boot() {
        running = true
        Prefs.set("hubEnabled", true)
        Hub.start(this)
        Hub.listeners.add(hubListener)
        ClipboardSync.start(this)
        com.unicosystem.app.feature.handoff.Handoff.start(this)
        com.unicosystem.app.feature.remote.FindNet.start(this)
        com.unicosystem.app.feature.island.ExternalIsland.watch(this) { syncModules(this) }
        com.unicosystem.app.feature.windows.AppWindows.start(this)
        com.unicosystem.app.feature.shortcuts.Widgets.init(this)
        // other devices' battery news, for the "My devices" widget (at most every 20 s)
        Hub.on(com.unicosystem.app.core.net.Msg.STATE) { _, _ -> com.unicosystem.app.core.Ui.post { com.unicosystem.app.feature.shortcuts.Widgets.refreshDevices(this) } }
        com.unicosystem.app.feature.shortcuts.Shortcuts.listeners.add(shortcutsListener)
        com.unicosystem.app.feature.windows.WinViewer.start(this)
        FileTransfer.start(this)
        FileTransfer.listeners.add(fileListener)
        RemoteFiles.start(this)
        ScreenHost.start(this)
        ScreenViewer.start(this)
        DisplayController.start(this)
        com.unicosystem.app.feature.remote.Remote.start(this)
        try { registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) } catch (_: Throwable) {}
        if (Prefs.moduleOn(Prefs.Module.ISLAND, false)) IslandController.start(this)
        if (Prefs.moduleOn(Prefs.Module.OFFSCREEN, false) && Perms.camera(this)) GestureService.start(this)
        Diag.log("service", "ecosystem running")
    }

    private fun notification(): Notification {
        val n = Hub.peers().size
        val open = PendingIntent.getActivity(this, 10, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 12, Intent(this, EcosystemService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notif.builder(this, Notif.CH_SERVICE)
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentTitle("UniCosystem")
            .setContentText(if (n == 0) "Looking for your devices" else "$n device${if (n == 1) "" else "s"} linked")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    private fun refreshNotification() {
        Notif.notify(this, Notif.ID_SERVICE, notification())
    }

    override fun onDestroy() {
        running = false
        Hub.listeners.remove(hubListener)
        com.unicosystem.app.feature.shortcuts.Shortcuts.listeners.remove(shortcutsListener)
        FileTransfer.listeners.remove(fileListener)
        try { unregisterReceiver(batteryReceiver) } catch (_: Throwable) {}
        DisplayController.stop()
        com.unicosystem.app.feature.windows.AppWindows.closeAll()
        ClipboardSync.stop()
        IslandController.stop()
        GestureService.stop(this)
        Hub.stop()
        super.onDestroy()
    }
}
