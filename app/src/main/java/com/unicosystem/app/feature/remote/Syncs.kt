package com.unicosystem.app.feature.remote

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.service.notification.StatusBarNotification
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import com.unicosystem.app.core.Notif
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.feature.island.IslandController
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Things that follow each other across devices: notifications, calls, sound mode, Do Not
 * Disturb, plus "smart alerts" about the other devices (low battery, charged, left).
 */
object Syncs {
    private lateinit var app: Context
    private var started = false
    @Volatile private var applyingUntil = 0L
    private val lastBattery = ConcurrentHashMap<String, Int>()
    private val lastCharging = ConcurrentHashMap<String, Boolean>()
    private var knownPeers = emptyMap<String, String>()
    private val recentNotifs = object : LinkedHashMap<String, Long>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Long>?) = size > 60
    }

    // features that are off until the user turns them on
    val defaultOff = setOf("notif_mirror", "sound_sync", "dnd_sync")

    fun on(id: String): Boolean = Prefs.bool("feat_$id", id !in defaultOff)

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (System.currentTimeMillis() < applyingUntil) return
            when (i.action) {
                AudioManager.RINGER_MODE_CHANGED_ACTION -> if (on("sound_sync")) {
                    val mode = (c.getSystemService(Context.AUDIO_SERVICE) as AudioManager).ringerMode
                    Remote.broadcastEvent("sound", JSONObject().put("mode", mode))
                }
                NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> if (on("dnd_sync")) {
                    val f = c.getSystemService(NotificationManager::class.java).currentInterruptionFilter
                    Remote.broadcastEvent("dnd", JSONObject().put("on", f > NotificationManager.INTERRUPTION_FILTER_ALL))
                }
            }
        }
    }

    private val hubListener = object : Hub.Listener {
        override fun onPeersChanged() { smartAlerts() }
    }

    fun start(ctx: Context) {
        app = ctx.applicationContext
        if (started) return
        started = true
        val f = IntentFilter().apply { addAction(AudioManager.RINGER_MODE_CHANGED_ACTION); addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED) }
        try { app.registerReceiver(receiver, f) } catch (_: Throwable) {}
        Hub.listeners.add(hubListener)
        watchCalls()
        Timers.restore(app)
    }

    // ---- notifications ---------------------------------------------------------------------

    fun onLocalPosted(c: Context, sbn: StatusBarNotification) {
        if (!on("notif_mirror") || Hub.peers().isEmpty()) return
        val n = sbn.notification ?: return
        if (sbn.packageName == c.packageName || sbn.isOngoing || (n.flags and android.app.Notification.FLAG_GROUP_SUMMARY) != 0) return
        if (n.category in setOf(android.app.Notification.CATEGORY_SERVICE, android.app.Notification.CATEGORY_PROGRESS, android.app.Notification.CATEGORY_TRANSPORT)) return
        val title = n.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString() ?: return
        val text = (n.extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT) ?: n.extras.getCharSequence(android.app.Notification.EXTRA_TEXT))?.toString() ?: ""
        val sig = sbn.key + "|" + title + "|" + text
        synchronized(recentNotifs) { if (recentNotifs.containsKey(sig)) return; recentNotifs[sig] = System.currentTimeMillis() }
        val appName = try { c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(sbn.packageName, 0)).toString() } catch (_: Throwable) { sbn.packageName }
        Remote.broadcastEvent("notif", JSONObject().put("key", sbn.key).put("app", appName).put("title", title.take(200)).put("text", text.take(1000)))
    }

    fun onLocalRemoved(sbn: StatusBarNotification) {
        if (!on("notif_mirror") || Hub.peers().isEmpty()) return
        Remote.broadcastEvent("notif_rm", JSONObject().put("key", sbn.key))
    }

    private fun mirrorId(link: PeerLink, key: String) = 5000 + ((link.peerId + key).hashCode() and 0x7ff)

    fun showMirrored(c: Context, link: PeerLink, d: JSONObject) {
        if (!Prefs.bool("mirror_receive", true)) return
        val title = d.optString("title"); val text = d.optString("text"); val appName = d.optString("app")
        val n = Notif.builder(c, Notif.CH_MIRROR)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setSubText("${link.peerName} · $appName")
            .setContentTitle(title).setContentText(text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setGroup("mirror_${link.peerId}")
            .setAutoCancel(true).build()
        Notif.notify(c, mirrorId(link, d.optString("key")), n)
        IslandController.notify(appName, title, link.peerName)
    }

    fun removeMirrored(c: Context, link: PeerLink, d: JSONObject) = Notif.cancel(c, mirrorId(link, d.optString("key")))

    // ---- calls -----------------------------------------------------------------------------

    private fun watchCalls() {
        if (!Perms.phoneState(app)) return
        fun report(state: Int) {
            if (!on("call_relay")) return
            val s = when (state) { TelephonyManager.CALL_STATE_RINGING -> "ringing"; TelephonyManager.CALL_STATE_OFFHOOK -> "active"; else -> "idle" }
            Remote.broadcastEvent("call", JSONObject().put("state", s))
        }
        try {
            val tm = app.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                tm.registerTelephonyCallback(app.mainExecutor, object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(state: Int) = report(state)
                })
            } else {
                @Suppress("DEPRECATION")
                tm.listen(object : android.telephony.PhoneStateListener() {
                    @Deprecated("Deprecated in Java")
                    override fun onCallStateChanged(state: Int, phoneNumber: String?) = report(state)
                }, android.telephony.PhoneStateListener.LISTEN_CALL_STATE)
            }
        } catch (_: Throwable) {}
    }

    fun onRemoteCall(c: Context, link: PeerLink, d: JSONObject) {
        val id = 5900 + (link.peerId.hashCode() and 0x3f)
        when (d.optString("state")) {
            "ringing" -> {
                fun act(a: String, rc: Int) = PendingIntent.getBroadcast(c, id * 4 + rc,
                    Intent(c, RemoteActionReceiver::class.java).putExtra("peer", link.peerId).putExtra("f", "call_relay").putExtra("a", a),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                val n = Notif.builder(c, Notif.CH_MIRROR)
                    .setSmallIcon(android.R.drawable.sym_call_incoming)
                    .setContentTitle("Incoming call on ${link.peerName}")
                    .setContentText("Answer or hang up from here")
                    .setCategory(android.app.Notification.CATEGORY_CALL)
                    .addAction(android.app.Notification.Action.Builder(null, "Answer", act("answer", 1)).build())
                    .addAction(android.app.Notification.Action.Builder(null, "Hang up", act("end", 2)).build())
                    .setTimeoutAfter(60_000).build()
                Notif.notify(c, id, n)
                IslandController.remoteCall(link.peerId, link.peerName, true)
            }
            else -> { Notif.cancel(c, id); IslandController.remoteCall(link.peerId, link.peerName, false) }
        }
    }

    // ---- sound / dnd -----------------------------------------------------------------------

    fun applySound(c: Context, d: JSONObject) {
        if (!on("sound_sync") || Features.policy("sound_sync") == Policy.NEVER) return
        applyingUntil = System.currentTimeMillis() + 3000
        Handlers.setRinger(c, d.optInt("mode", AudioManager.RINGER_MODE_NORMAL))
    }

    fun applyDnd(c: Context, d: JSONObject) {
        if (!on("dnd_sync") || Features.policy("dnd_sync") == Policy.NEVER) return
        applyingUntil = System.currentTimeMillis() + 3000
        Handlers.setDnd(c, d.optBoolean("on"))
    }

    // ---- smart alerts ----------------------------------------------------------------------

    private fun smartAlerts() {
        val peers = Hub.peers()
        val now = peers.associate { it.peerId to it.peerName }
        if (on("smart_alerts")) {
            for ((id, name) in knownPeers) if (id !in now) IslandController.eco("Disconnected", "$name left")
            for (p in peers) {
                val b = p.info.battery
                val ch = p.info.charging
                val prevB = lastBattery[p.peerId]
                val prevC = lastCharging[p.peerId]
                if (b >= 0 && prevB != null) {
                    if (!ch && b <= 15 && prevB > 15) alert(p, "${p.peerName} battery low", "$b% left")
                    if (ch && b >= 100 && prevB < 100) alert(p, "${p.peerName} is fully charged", "You can unplug it")
                }
                if (prevC != null && prevC != ch) IslandController.eco(if (ch) "Charging" else "Unplugged", "${p.peerName} · $b%")
            }
        }
        for (p in peers) { if (p.info.battery >= 0) lastBattery[p.peerId] = p.info.battery; lastCharging[p.peerId] = p.info.charging }
        // battery of linked devices on the island
        val summary = peers.filter { it.info.battery >= 0 }.joinToString(" · ") { "${it.peerName} ${it.info.battery}%${if (it.info.charging) "⚡" else ""}" }
        for (p in peers) IslandController.peerBattery(p.peerId, p.peerName, p.info.battery, p.info.charging, summary)
        for (id in knownPeers.keys) if (id !in now) IslandController.clearPeerBattery(id)
        for (p in peers) Prefs.set("last_batt_${p.peerId}", p.info.battery)
        knownPeers = now
    }

    private fun alert(p: PeerLink, title: String, text: String) {
        Notif.notify(app, 5800 + (p.peerId.hashCode() and 0x3f), Notif.builder(app, Notif.CH_MIRROR)
            .setSmallIcon(android.R.drawable.ic_lock_idle_low_battery).setContentTitle(title).setContentText(text).setAutoCancel(true).build())
        IslandController.eco(title, text)
    }
}

/** Notification buttons that send a command to another device (e.g. answer its call). */
class RemoteActionReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val link = Hub.link(i.getStringExtra("peer") ?: return) ?: return
        val f = i.getStringExtra("f") ?: return
        val a = i.getStringExtra("a") ?: return
        Remote.request(link, f, a) { r -> android.widget.Toast.makeText(c.applicationContext, r.message.ifEmpty { "Done" }, android.widget.Toast.LENGTH_SHORT).show() }
    }
}
