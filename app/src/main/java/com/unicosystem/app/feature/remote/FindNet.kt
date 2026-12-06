package com.unicosystem.app.feature.remote

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.location.Location
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Notif
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.feature.island.IslandController
import com.unicosystem.app.service.UniAccessibilityService
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.label
import org.json.JSONObject

/**
 * The network side of Find my device:
 *  - every device tells your other devices where it is now and then (and its battery), so you can
 *    still see its last known place after it goes offline or its battery dies;
 *  - actions for an offline device wait until it reconnects (ring it, turn on lost mode, or just
 *    tell me when it's back);
 *  - lost mode: a full-screen message with your phone number on the lost device, it locks itself
 *    and reports its location more often until you turn lost mode off.
 */
object FindNet {
    class Last(val lat: Double, val lon: Double, val acc: Float, val time: Long, val batt: Int, val charging: Boolean) {
        fun toJson(): JSONObject = JSONObject().put("lat", lat).put("lon", lon).put("acc", acc.toDouble()).put("t", time).put("b", batt).put("c", charging)
        companion object {
            fun of(o: JSONObject?): Last? = o?.takeIf { it.has("lat") }?.let {
                Last(it.optDouble("lat"), it.optDouble("lon"), it.optDouble("acc", 0.0).toFloat(), it.optLong("t"), it.optInt("b", -1), it.optBoolean("c"))
            }
        }
    }

    private lateinit var app: Context
    private var started = false
    private var lastShare = 0L
    private var lastFix: Location? = null
    private var linked = HashSet<String>()

    /** Share this device's location with your linked devices. */
    var shareLocation: Boolean
        get() = Prefs.bool("find_share_loc", true)
        set(v) { Prefs.set("find_share_loc", v); if (v) shareNow(true) }

    // ---- stored knowledge about other devices -------------------------------------------------

    fun lastFor(id: String): Last? = try { Last.of(JSONObject(Prefs.str("lastloc_$id", "{}"))) } catch (_: Throwable) { null }
    fun lastSeen(id: String): Long = Prefs.long("lastseen_$id", 0L)
    fun lastBattery(id: String): Int = Prefs.int("last_batt_$id", -1)

    /** Things to do when [id] reconnects: "ring", "lost", "notify". */
    fun pending(id: String): Set<String> = Prefs.strSet("findq_$id")
    fun queue(id: String, what: String, on: Boolean) {
        val s = pending(id).toMutableSet()
        if (on) s.add(what) else s.remove(what)
        Prefs.setStrSet("findq_$id", s)
    }
    fun queuedLost(id: String): JSONObject = try { JSONObject(Prefs.str("findq_lost_$id", "{}")) } catch (_: Throwable) { JSONObject() }
    fun queueLost(id: String, msg: String, phone: String) {
        Prefs.set("findq_lost_$id", JSONObject().put("msg", msg).put("phone", phone).toString())
        queue(id, "lost", true)
    }

    // ---- this device's lost mode --------------------------------------------------------------

    val lost: Boolean get() = Prefs.bool("lost_on", false)
    val lostMsg: String get() = Prefs.str("lost_msg", "")
    val lostPhone: String get() = Prefs.str("lost_phone", "")
    val lostFrom: String get() = Prefs.str("lost_from", "")

    fun setLost(ctx: Context, on: Boolean, msg: String = "", phone: String = "", from: String = "") {
        val c = ctx.applicationContext
        Prefs.set("lost_on", on)
        if (on) {
            Prefs.set("lost_msg", msg.take(300)); Prefs.set("lost_phone", phone.take(40)); Prefs.set("lost_from", from)
            UniAccessibilityService.global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
            showLost(c)
            shareNow(true)
        } else {
            Notif.cancel(c, NOTIF_LOST)
            LostActivity.current?.finish()
            Remote.broadcastEvent("lost_state", JSONObject().put("on", false))
        }
        Ui.main.removeCallbacks(loop)
        Ui.main.postDelayed(loop, if (on) LOST_EVERY else 5000)
    }

    private const val NOTIF_LOST = 3210
    private const val SHARE_EVERY = 15 * 60_000L
    private const val LOST_EVERY = 2 * 60_000L

    private fun showLost(c: Context) {
        val i = Intent(c, LostActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi = PendingIntent.getActivity(c, NOTIF_LOST, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        Notif.notify(c, NOTIF_LOST, Notif.builder(c, Notif.CH_FIND)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("This device is in lost mode")
            .setContentText(lostMsg.ifEmpty { "Please return it to its owner" } + if (lostPhone.isNotEmpty()) " · $lostPhone" else "")
            .setCategory(android.app.Notification.CATEGORY_ALARM)
            .setFullScreenIntent(pi, true)
            .setContentIntent(pi)
            .setOngoing(true)
            .setVisibility(android.app.Notification.VISIBILITY_PUBLIC)
            .build())
        if (Perms.canOverlay(c)) try { c.startActivity(i) } catch (_: Throwable) {}
    }

    // ---- lifecycle ----------------------------------------------------------------------------

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_ON -> if (lost) showLost(app)
                Intent.ACTION_BATTERY_LOW -> shareNow(true) // last gasp before the battery dies
            }
        }
    }

    private val hubL = object : Hub.Listener {
        override fun onPeersChanged() { Ui.post { peersChanged() } }
    }

    private val loop = object : Runnable {
        override fun run() {
            Ui.main.removeCallbacks(this)
            val now = System.currentTimeMillis()
            for (p in Hub.peers()) Prefs.set("lastseen_${p.peerId}", now)
            shareNow(false)
            Ui.main.postDelayed(this, if (lost) LOST_EVERY else 60_000L)
        }
    }

    fun start(ctx: Context) {
        app = ctx.applicationContext
        if (started) return
        started = true
        try { app.registerReceiver(screen, IntentFilter().apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_BATTERY_LOW) }) } catch (_: Throwable) {}
        Hub.listeners.add(hubL)
        Ui.main.postDelayed(loop, 8000)
        if (lost) Ui.main.postDelayed({ showLost(app) }, 3000)
    }

    private fun peersChanged() {
        if (!::app.isInitialized) return
        val now = System.currentTimeMillis()
        val peers = Hub.peers()
        val ids = peers.map { it.peerId }.toHashSet()
        for (id in linked) if (id !in ids) Prefs.set("lastseen_$id", now)
        for (p in peers) {
            Prefs.set("lastseen_${p.peerId}", now)
            if (p.peerId in linked) continue
            // a device (re)connected: tell it where we are and run what was waiting for it
            Ui.main.postDelayed({ sendTo(p) }, 2500)
            val q = pending(p.peerId)
            if (q.isEmpty()) continue
            if ("notify" in q) {
                IslandController.eco("${p.peerName} is back", "Connected again")
                Notif.notify(app, Notif.ID_ALERT_BASE + 530 + (p.peerId.hashCode() and 0xf), Notif.builder(app, Notif.CH_ALERT)
                    .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                    .setContentTitle("${p.peerName} is back online")
                    .setContentText("Open UniCosystem to ring it or see where it is").setAutoCancel(true).build())
            }
            if ("ring" in q) Remote.request(p, "find", "ring") { r -> if (r.ok) IslandController.eco("Ringing ${p.peerName}", "It came back online") }
            if ("lost" in q) {
                val l = queuedLost(p.peerId)
                Remote.request(p, "find", "lost_on", l) { r -> if (r.ok) IslandController.eco("Lost mode on ${p.peerName}", "It came back online") }
            }
            Prefs.setStrSet("findq_${p.peerId}", emptySet())
        }
        linked = ids
    }

    // ---- sharing this device's location ------------------------------------------------------

    private fun battery(): Pair<Int, Boolean> {
        val i = try { app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) } catch (_: Throwable) { null } ?: return -1 to false
        val lvl = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val sc = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        return (if (lvl < 0) -1 else lvl * 100 / sc) to (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
    }

    fun hasLocation(c: Context) = c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun hasBackgroundLocation(c: Context) = c.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun shareNow(force: Boolean) {
        if (!::app.isInitialized || !shareLocation || Hub.peers().isEmpty() || !hasLocation(app)) return
        val now = System.currentTimeMillis()
        val every = if (lost) LOST_EVERY else SHARE_EVERY
        if (!force && now - lastShare < every) return
        lastShare = now
        FindDevice.locate(app) { loc ->
            if (loc != null) lastFix = loc
            val l = loc ?: lastFix ?: return@locate
            val (b, c) = battery()
            val o = Last(l.latitude, l.longitude, l.accuracy, l.time, b, c).toJson().put("lost", lost)
            Remote.broadcastEvent("loc", o)
        }
    }

    private fun sendTo(p: PeerLink) {
        if (!shareLocation || !hasLocation(app)) return
        val send: (Location?) -> Unit = { loc ->
            val l = loc ?: lastFix
            if (l != null) {
                val (b, c) = battery()
                Remote.event(p, "loc", Last(l.latitude, l.longitude, l.accuracy, l.time, b, c).toJson().put("lost", lost))
            }
        }
        if (lastFix != null && System.currentTimeMillis() - (lastFix?.time ?: 0) < SHARE_EVERY) send(lastFix) else FindDevice.locate(app) { if (it != null) lastFix = it; send(it) }
    }

    /** Another device told us where it is. */
    fun onLoc(link: PeerLink, d: JSONObject) {
        val l = Last.of(d) ?: return
        Prefs.set("lastloc_${link.peerId}", l.toJson().toString())
        Prefs.set("lastseen_${link.peerId}", System.currentTimeMillis())
        if (l.batt >= 0) Prefs.set("last_batt_${link.peerId}", l.batt)
        Prefs.set("lost_state_${link.peerId}", d.optBoolean("lost"))
        for (x in listeners) try { x() } catch (_: Throwable) {}
    }

    fun onLostState(link: PeerLink, d: JSONObject) {
        Prefs.set("lost_state_${link.peerId}", d.optBoolean("on"))
        for (x in listeners) try { x() } catch (_: Throwable) {}
    }

    fun peerLost(id: String) = Prefs.bool("lost_state_$id", false)

    val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    /** Remote actions for "find" (ring / stop / locate live in [Handlers]). */
    fun handle(c: Context, link: PeerLink, action: String, args: JSONObject): Remote.Result? = when (action) {
        "lost_on" -> {
            setLost(c, true, args.optString("msg"), args.optString("phone"), link.peerName)
            Remote.Result(Remote.OK, "Lost mode is on for ${Prefs.deviceName}. It locked itself and shows your message.")
        }
        "lost_off" -> { setLost(c, false); Remote.Result(Remote.OK, "Lost mode is off on ${Prefs.deviceName}") }
        "status" -> {
            val (b, ch) = battery()
            Remote.Result(Remote.OK, "", JSONObject().put("lost", lost).put("b", b).put("c", ch).put("loc", hasLocation(c)).put("bg", hasBackgroundLocation(c)))
        }
        else -> null
    }

    fun distanceText(from: Location?, to: Last): String? {
        from ?: return null
        val r = FloatArray(1)
        Location.distanceBetween(from.latitude, from.longitude, to.lat, to.lon, r)
        val m = r[0]
        return when {
            m < 30 -> "right here"
            m < 1000 -> "${(m / 10).toInt() * 10} m away"
            m < 100_000 -> "%.1f km away".format(m / 1000f)
            else -> "${(m / 1000).toInt()} km away"
        }
    }

    fun mapsIntent(name: String, l: Last): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse("geo:${l.lat},${l.lon}?q=${l.lat},${l.lon}(${Uri.encode(name)})"))

    fun lastKnownHere(): Location? = lastFix
}

/** Full-screen lost-mode window. Only the owner (who can unlock the device) can turn it off here. */
class LostActivity : Activity() {
    companion object { @Volatile var current: LostActivity? = null }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (!FindNet.lost) { finish(); return }
        current = this
        setShowWhenLocked(true)
        val root = FrameLayout(this)
        root.setBackgroundColor(0xFF02040C.toInt())
        root.addView(Rings(this), FrameLayout.LayoutParams(-1, -1))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding((28f.dp).toInt(), 0, (28f.dp).toInt(), 0) }
        col.add(label("This device is lost", 30f, Theme.TEXT, Theme.light, Gravity.CENTER))
        col.add(label(FindNet.lostMsg.ifEmpty { "If you found it, please return it to its owner." }, 16f, Theme.TEXT2, gravity = Gravity.CENTER), top = 12, bottom = 26)
        val phone = FindNet.lostPhone
        if (phone.isNotEmpty()) {
            col.add(GlassButton(this, "Call the owner · $phone", primary = true) {
                try { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(phone)))) } catch (_: Throwable) {}
            }, w = (300f.dp).toInt(), bottom = 12)
        }
        col.add(GlassButton(this, "I'm the owner · unlock to turn off") { ownerOff() }, w = (300f.dp).toInt())
        root.addView(col, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).also { it.bottomMargin = (80f.dp).toInt() })
        setContentView(root)
    }

    private fun ownerOff() {
        val km = getSystemService(KeyguardManager::class.java)
        if (km == null || !km.isKeyguardLocked) { off(); return }
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { off() }
        })
    }

    private fun off() {
        FindNet.setLost(this, false)
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { /* stays up while lost mode is on */ }

    override fun onDestroy() {
        if (current === this) current = null
        super.onDestroy()
    }

    private class Rings(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val t0 = System.nanoTime()
        override fun onDraw(cv: Canvas) {
            val t = (System.nanoTime() - t0) / 1e9f
            val cx = width / 2f
            val cy = height * 0.30f
            for (k in 0 until 3) {
                val ph = ((t * 0.35f + k / 3f) % 1f)
                p.strokeWidth = (8f * (1f - ph) + 1f).dp
                p.color = Theme.withAlpha(Theme.WARN, (1f - ph) * 0.8f)
                cv.drawCircle(cx, cy, (34f + ph * 150f).dp, p)
            }
            p.style = Paint.Style.FILL; p.color = Theme.WARN
            cv.drawCircle(cx, cy, 26f.dp, p); p.style = Paint.Style.STROKE
            postInvalidateOnAnimation()
        }
    }
}
