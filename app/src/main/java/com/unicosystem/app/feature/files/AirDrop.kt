package com.unicosystem.app.feature.files

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.PowerManager
import com.unicosystem.app.R
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.feature.island.IslandController
import com.unicosystem.app.feature.remote.Remote
import org.json.JSONObject

/**
 * Grab-and-catch sharing between your own devices.
 *
 * Sender ([ShareActivity]): open your hand, then close it, to grab the files. They are offered to
 * every linked device for [HOLD_MS]. On another device, show a closed hand to its camera and open it
 * to catch them ([CatchActivity]): it asks for them and they come over UniCosystem's own encrypted
 * transfer. The first device that catches gets them; the others are told and close their camera.
 *
 * It also keeps Android's Share sheet up to date: every linked device is a direct-share target.
 */
object AirDrop {
    const val HOLD_MS = 60_000L
    const val SHARE_CATEGORY = "com.unicosystem.app.category.SHARE_TO_DEVICE"
    const val SHORTCUT_PREFIX = "dev_"

    /** The activity that is holding grabbed files on this device (sender side). */
    interface Holder {
        val dropId: String
        fun onPull(link: PeerLink)
    }

    @Volatile var holder: Holder? = null
    private lateinit var app: Context
    private var started = false
    private var lastOfferId = ""

    /** Open the camera to catch files when another of your devices grabs them. */
    var catchEnabled: Boolean get() = Prefs.bool("air_catch", true); set(v) = Prefs.set("air_catch", v)

    fun start(ctx: Context) {
        app = ctx.applicationContext
        if (started) return
        started = true
        Remote.eventListeners.add(Remote.EventListener { link, kind, data -> onEvent(link, kind, data) })
        Hub.listeners.add(object : Hub.Listener { override fun onPeersChanged() { updateShareTargets(app) } })
        updateShareTargets(app)
    }

    // ---- sender ------------------------------------------------------------------------------

    fun offer(id: String, summary: String, count: Int) {
        Remote.broadcastEvent("drop_offer", JSONObject().put("id", id).put("summary", summary).put("count", count)
            .put("from", Prefs.deviceName).put("ttl", HOLD_MS))
    }

    fun cancel(id: String) { Remote.broadcastEvent("drop_cancel", JSONObject().put("id", id)) }

    fun taken(id: String, by: PeerLink) {
        Remote.event(by, "drop_ack", JSONObject().put("id", id))
        for (l in Hub.peers()) if (l.peerId != by.peerId) Remote.event(l, "drop_taken", JSONObject().put("id", id).put("by", by.peerName))
    }

    // ---- receiver ----------------------------------------------------------------------------

    fun pull(link: PeerLink, id: String) {
        caughtFrom[link.peerId] = System.currentTimeMillis()
        Remote.event(link, "drop_pull", JSONObject().put("id", id))
    }

    private val caughtFrom = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** You just caught something from [peerId] with your hand: what arrives next should open right away. */
    fun justCaughtFrom(peerId: String): Boolean {
        val t = caughtFrom[peerId] ?: return false
        if (System.currentTimeMillis() - t > 30_000) { caughtFrom.remove(peerId); return false }
        caughtFrom.remove(peerId)
        return true
    }

    private fun onEvent(link: PeerLink, kind: String, data: JSONObject) {
        val id = data.optString("id")
        when (kind) {
            "drop_offer" -> showCatch(link, data)
            "drop_cancel" -> CatchActivity.close(id, null)
            "drop_taken" -> CatchActivity.close(id, "${data.optString("by")} caught it")
            "drop_ack" -> CatchActivity.close(id, null)
            "drop_gone" -> CatchActivity.close(id, "It's no longer being held")
            "drop_pull" -> {
                val h = holder
                if (h != null && h.dropId == id) h.onPull(link) else Remote.event(link, "drop_gone", JSONObject().put("id", id))
            }
        }
    }

    private fun showCatch(link: PeerLink, data: JSONObject) {
        val id = data.optString("id")
        if (!catchEnabled || id.isEmpty() || id == lastOfferId) return
        lastOfferId = id
        val summary = data.optString("summary")
        IslandController.eco("${link.peerName} is holding ${summary.substringBefore(" · ")}", "Show a closed hand, then open it, to catch")
        val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isInteractive) return
        val i = Intent(app, CatchActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("peer", link.peerId).putExtra("id", id).putExtra("from", link.peerName)
            .putExtra("summary", summary).putExtra("until", System.currentTimeMillis() + data.optLong("ttl", HOLD_MS))
        try { app.startActivity(i) } catch (t: Throwable) { Diag.err("drop", "open catch screen", t) }
    }

    // ---- Share sheet -------------------------------------------------------------------------

    /** Publishes each linked device as a direct-share target ("Send to Galaxy Tab"). */
    fun updateShareTargets(ctx: Context) {
        try {
            val sm = ctx.getSystemService(ShortcutManager::class.java) ?: return
            val peers = Hub.peers()
            val max = sm.maxShortcutCountPerActivity.coerceAtMost(4)
            val list = peers.take(max).map { p ->
                ShortcutInfo.Builder(ctx, SHORTCUT_PREFIX + p.peerId)
                    .setShortLabel(p.peerName.ifEmpty { "My device" })
                    .setLongLabel("Send to ${p.peerName} with UniCosystem")
                    .setIcon(Icon.createWithResource(ctx, R.mipmap.ic_launcher))
                    .setCategories(setOf(SHARE_CATEGORY))
                    .setLongLived(true)
                    .setIntent(Intent(Intent.ACTION_DEFAULT).setClassName(ctx, "com.unicosystem.app.ui.MainActivity"))
                    .build()
            }
            val keep = list.map { it.id }.toSet()
            val stale = sm.dynamicShortcuts.filter { it.id.startsWith(SHORTCUT_PREFIX) && it.id !in keep }.map { it.id }
            if (stale.isNotEmpty()) sm.removeDynamicShortcuts(stale)
            if (list.isNotEmpty()) sm.addDynamicShortcuts(list)
        } catch (t: Throwable) { Diag.err("drop", "share targets", t) }
    }
}
