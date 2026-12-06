package com.unicosystem.app.feature.island

import android.app.Activity
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.drawable.Icon
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Notif
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import java.util.concurrent.ConcurrentHashMap

/**
 * Hands the island over to a separate island app when you have one.
 *
 * Dynamic Island (com.akira.island) and Material Capsule (com.pryshedko.mtisland) are found
 * automatically; any other app that reads notifications can be picked by hand. Neither app offers
 * a way for other apps to talk to it directly, but both show notifications on their island. So
 * while one of them is installed and switched on, UniCosystem's own island stays off and the
 * things only UniCosystem knows about (your other devices, their battery, file transfers,
 * Handoff) are posted as quiet notifications, which that app then shows. Music, calls, messages
 * and so on are already shown by that app itself, so they are not sent twice.
 *
 * If the app is installed but not set up yet (its notification access is off), the built-in
 * island keeps working until it is.
 */
object ExternalIsland {
    val KNOWN: Map<String, String> = linkedMapOf(
        "com.akira.island" to "Dynamic Island",
        "com.pryshedko.mtisland" to "Material Capsule"
    )

    const val MODE_AUTO = "auto"
    const val MODE_BUILTIN = "builtin"

    /** "auto", "builtin", or "pkg:<package>" for an app picked by hand. */
    var mode: String
        get() = Prefs.str("isl_engine", MODE_AUTO)
        set(v) = Prefs.set("isl_engine", v)

    /** The island app events are being handed to right now (null = built-in island or none). */
    @Volatile var relayTo: String? = null
        internal set
    val on: Boolean get() = relayTo != null

    fun installed(c: Context, pkg: String): Boolean = try { c.packageManager.getPackageInfo(pkg, 0); true } catch (_: PackageManager.NameNotFoundException) { false } catch (_: Throwable) { false }

    /** Switched on = its notification access (or its accessibility service) is enabled. */
    fun ready(c: Context, pkg: String): Boolean {
        val n = Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners") ?: ""
        val a = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return n.split(':').any { it.startsWith("$pkg/") } || a.split(':').any { it.startsWith("$pkg/") }
    }

    fun label(c: Context, pkg: String): String = KNOWN[pkg] ?: try {
        c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) { pkg }

    /** The app the current setting points at, whether or not it is ready. */
    fun wanted(c: Context): String? = when {
        mode == MODE_BUILTIN -> null
        mode.startsWith("pkg:") -> mode.removePrefix("pkg:").takeIf { installed(c, it) }
        else -> KNOWN.keys.firstOrNull { installed(c, it) && ready(c, it) } ?: KNOWN.keys.firstOrNull { installed(c, it) }
    }

    /** The app to hand the island to now, or null to use the built-in island. */
    fun chosen(c: Context): String? = wanted(c)?.takeIf { ready(c, it) }

    /** One line for the Island page. */
    fun status(c: Context): String {
        val w = wanted(c)
        return when {
            mode == MODE_BUILTIN -> "Using UniCosystem's own island." + KNOWN.keys.filter { installed(c, it) }.let { if (it.isEmpty()) "" else " ${it.joinToString(" and ") { p -> label(c, p) }} is installed but not used." }
            w == null && mode.startsWith("pkg:") -> "The app you picked isn't installed any more. Using UniCosystem's own island."
            w == null -> "No island app found. Using UniCosystem's own island. Install Dynamic Island or Material Capsule and UniCosystem uses it automatically."
            !ready(c, w) -> "${label(c, w)} is installed but not switched on yet (its notification access is off). Open it to finish its setup. Until then UniCosystem's own island is used."
            else -> "Using ${label(c, w)}. UniCosystem's own island is off; your devices, battery, transfers and Handoff show up in ${label(c, w)}."
        }
    }

    /** Apps that read notifications (possible island apps), for picking one by hand. */
    fun candidates(c: Context): List<Pair<String, String>> = try {
        c.packageManager.queryIntentServices(Intent(NotificationListenerService.SERVICE_INTERFACE), 0)
            .map { it.serviceInfo.packageName }.distinct().filter { it != c.packageName }
            .map { it to label(c, it) }.sortedBy { it.second.lowercase() }
    } catch (_: Throwable) { emptyList() }

    // ---- watching for the app being installed / switched on ----------------------------------

    private var watching = false

    /** Calls [changed] (on the main thread) when an island app is installed, removed, or switched on/off. */
    fun watch(c: Context, changed: () -> Unit) {
        if (watching) return
        watching = true
        val app = c.applicationContext
        var last = chosen(app)
        val check = {
            val now = chosen(app)
            if (now != last) { last = now; Diag.log("island", "island app now: ${now ?: "built-in"}"); changed() }
        }
        val obs = object : ContentObserver(Ui.main) { override fun onChange(selfChange: Boolean) { check() } }
        try {
            app.contentResolver.registerContentObserver(Settings.Secure.getUriFor("enabled_notification_listeners"), false, obs)
            app.contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, obs)
        } catch (_: Throwable) {}
        val pkgs = object : BroadcastReceiver() { override fun onReceive(ctx: Context, i: Intent) { Ui.main.postDelayed({ check() }, 800) } }
        try {
            app.registerReceiver(pkgs, IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED); addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            })
        } catch (_: Throwable) {}
    }

    // ---- relaying island cards as notifications ----------------------------------------------

    private val taps = ConcurrentHashMap<Int, () -> Unit>()
    private val lastPost = ConcurrentHashMap<Int, Long>()
    private val relayKinds = setOf(CardKind.ECO, CardKind.TEST, CardKind.BATTERY, CardKind.PROGRESS)
    private lateinit var app: Context

    private fun idOf(cardId: String) = 7400 + (cardId.hashCode() and 0x3ff)

    fun relay(c: Context, card: IslandCard) {
        if (relayTo == null || card.kind !in relayKinds) return
        app = c.applicationContext
        val id = idOf(card.id)
        val now = System.currentTimeMillis()
        // progress updates arrive many times a second: Android drops floods, so keep it calm
        if (card.kind == CardKind.PROGRESS && card.progress in 0f..0.999f && now - (lastPost[id] ?: 0L) < 700) return
        lastPost[id] = now
        val small = when (card.kind) {
            CardKind.BATTERY -> android.R.drawable.ic_lock_idle_low_battery
            CardKind.PROGRESS -> android.R.drawable.stat_sys_download
            else -> android.R.drawable.ic_menu_share
        }
        val b = Notif.builder(app, Notif.CH_ISLAND)
            .setSmallIcon(small)
            .setContentTitle(when (card.kind) { CardKind.BATTERY -> card.subtitle; else -> card.title })
            .setContentText(when (card.kind) { CardKind.BATTERY -> "${card.number}% · ${card.extra}"; else -> card.subtitle })
            .setOnlyAlertOnce(true)
            .setShowWhen(true)
            .setWhen(if (card.startedAt > 0) card.startedAt else now)
            .setCategory(when (card.kind) { CardKind.PROGRESS -> Notification.CATEGORY_PROGRESS; CardKind.BATTERY -> Notification.CATEGORY_STATUS; else -> Notification.CATEGORY_EVENT })
        (card.art ?: card.icon)?.let { b.setLargeIcon(Icon.createWithBitmap(it)) }
        if (card.kind == CardKind.PROGRESS && card.progress >= 0f) {
            b.setProgress(1000, (card.progress * 1000).toInt(), false)
            b.setOngoing(card.progress < 1f)
        }
        if (card.kind == CardKind.BATTERY) b.setProgress(100, card.number.coerceIn(0, 100), false)
        if (card.expiresAt > now) b.setTimeoutAfter(card.expiresAt - now + if (card.kind == CardKind.ECO) 2000 else 0)
        val tap = card.onTap
        val i = Intent(app, IslandTapActivity::class.java).putExtra("id", id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        if (tap != null) taps[id] = tap else taps.remove(id)
        b.setContentIntent(PendingIntent.getActivity(app, id, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        b.setAutoCancel(true)
        Notif.notify(app, id, b.build())
    }

    fun cancel(c: Context, cardId: String) {
        if (!::app.isInitialized) app = c.applicationContext
        val id = idOf(cardId)
        taps.remove(id)
        Notif.cancel(app, id)
    }

    internal fun tapped(c: Context, id: Int) {
        val t = taps.remove(id)
        if (t != null) Ui.post(t)
        else c.startActivity(Intent(c, com.unicosystem.app.ui.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** Runs what a relayed island card does when tapped (an activity, so it may open other apps). */
class IslandTapActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        ExternalIsland.tapped(this, intent?.getIntExtra("id", -1) ?: -1)
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}
