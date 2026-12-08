package com.unicosystem.app.feature.files

import android.app.Activity
import android.app.Notification
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import com.unicosystem.app.core.Notif
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.crypto.Crypto
import com.unicosystem.app.core.toHex
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.Msg
import com.unicosystem.app.core.net.PacketWriter
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.feature.clipboard.ClipHistory
import com.unicosystem.app.feature.island.CardKind
import com.unicosystem.app.feature.island.CardPriority
import com.unicosystem.app.feature.island.IslandCard
import com.unicosystem.app.feature.island.IslandController
import com.unicosystem.app.feature.remote.Remote
import com.unicosystem.app.feature.windows.WinViewer
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Links, videos and text shared from another device (Share → UniCosystem → a device).
 *
 *  - Text is copied to the clipboard; nothing opens.
 *  - A link gets an "Open" button on the island and in a notification, or opens by itself with
 *    "Open shared things automatically" on.
 *  - A video link (YouTube, TikTok, Instagram reels, a .mp4 …) opens in the same app it was shared
 *    from when that app is on this device, so it continues "in the same platform".
 *  - With "Play links and videos on the device that shared them", the device that shared it plays
 *    it in an app window and this screen only shows it (its battery and data do the work).
 *
 * Before v2.2 shares were sent like copied text, so they only landed on the clipboard.
 */
object Shared {
    enum class Kind { TEXT, LINK, VIDEO }

    class Item(val text: String, val url: String?, val kind: Kind, val pkg: String)

    var autoOpen: Boolean
        get() = Prefs.bool("share_auto_open", false)
        set(v) = Prefs.set("share_auto_open", v)

    /** Links and videos play on the device that shared them and only show here. */
    var playOnSender: Boolean
        get() = Prefs.bool("share_play_sender", false)
        set(v) = Prefs.set("share_play_sender", v)

    /** Which app handles which site, when the link didn't say (to open videos in their own app). */
    private val SITE_APPS = listOf(
        listOf("youtube.com", "youtu.be") to listOf("com.google.android.youtube", "app.revanced.android.youtube", "com.google.android.apps.youtube.music"),
        listOf("music.youtube.com") to listOf("com.google.android.apps.youtube.music"),
        listOf("tiktok.com") to listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
        listOf("instagram.com") to listOf("com.instagram.android"),
        listOf("twitch.tv") to listOf("tv.twitch.android.app"),
        listOf("netflix.com") to listOf("com.netflix.mediaclient"),
        listOf("open.spotify.com", "spotify.link") to listOf("com.spotify.music"),
        listOf("x.com", "twitter.com") to listOf("com.twitter.android"),
        listOf("facebook.com", "fb.watch") to listOf("com.facebook.katana"),
        listOf("reddit.com", "redd.it") to listOf("com.reddit.frontpage"),
        listOf("vimeo.com") to listOf("com.vimeo.android.videoapp"),
        listOf("dailymotion.com", "dai.ly") to listOf("com.dailymotion.dailymotion")
    )

    // ---- reading what was shared ---------------------------------------------------------------

    /** The first web address in [text] (also "www.x.com" without https), or null. */
    fun firstUrl(text: String): String? = LinkKind.firstUrl(text)

    private fun hostOf(url: String): String = LinkKind.host(url)

    private fun hostIs(host: String, site: String) = LinkKind.hostIs(host, site)

    fun classify(text: String, pkg: String = ""): Item {
        val url = firstUrl(text) ?: return Item(text, null, Kind.TEXT, pkg)
        return Item(text, url, if (LinkKind.isVideo(url)) Kind.VIDEO else Kind.LINK, pkg)
    }

    // ---- sending -------------------------------------------------------------------------------

    private val sent = ConcurrentHashMap<String, Long>()

    /** True when this device shared [url] to [peerId] in the last few minutes (no need to ask again). */
    fun sharedRecently(peerId: String, url: String): Boolean {
        val t = sent["$peerId|$url"] ?: return false
        return System.currentTimeMillis() - t < 5 * 60_000
    }

    /**
     * Sends shared [text] to [link]. [fromPkg] is the app it was shared from (so a video opens in
     * the same app over there). [say] gets the result for a toast.
     */
    fun send(link: PeerLink, text: String, fromPkg: String, say: (String) -> Unit) {
        firstUrl(text)?.let { sent["${link.peerId}|$it"] = System.currentTimeMillis() }
        Remote.request(link, "share_in", "receive", JSONObject().put("text", text).put("pkg", fromPkg)) { r ->
            if (!r.ok && r.message.contains("doesn't know")) {
                // the other device has an older UniCosystem: send it like copied text, as before
                link.send(Msg.CLIP, PacketWriter().str(text).str(Crypto.sha256(text.toByteArray()).toHex()).build())
                say("Sent to ${link.peerName}'s clipboard (update UniCosystem there for an Open button)")
            } else say(r.message.ifEmpty { "Sent to ${link.peerName}" })
        }
    }

    // ---- receiving -----------------------------------------------------------------------------

    private var app: Context? = null

    /** Another device shared something with this one ("share_in"/"receive"). */
    fun receive(c: Context, link: PeerLink, a: JSONObject): Remote.Result {
        app = c.applicationContext
        val text = a.optString("text").take(100_000)
        if (text.isBlank()) return Remote.Result(Remote.ERROR, "Nothing was shared")
        val pkg = a.optString("pkg").takeIf { it.matches(Regex("[A-Za-z0-9_.]{1,120}")) } ?: ""
        val item = classify(text, pkg)
        val me = Prefs.deviceName
        try { ClipHistory.add(text, "Shared from ${link.peerName}", link.peerName) } catch (_: Throwable) {}
        if (item.kind == Kind.TEXT) {
            copy(c, text)
            Notif.notify(c, notifId(text), Notif.builder(c, Notif.CH_ALERT).setSmallIcon(android.R.drawable.ic_menu_edit)
                .setContentTitle("Text from ${link.peerName} (copied)").setContentText(text.take(200))
                .setStyle(Notification.BigTextStyle().bigText(text.take(2000))).setAutoCancel(true).build())
            IslandController.eco("Copied from ${link.peerName}", text.take(60))
            return Remote.Result(Remote.OK, "Copied on $me")
        }
        // a link you caught with your hand opens straight away (you asked for it with the gesture)
        if (autoOpen || AirDrop.justCaughtFrom(link.peerId)) {
            Ui.post { go(c, item, link.peerId, playOnSender) }
            return Remote.Result(Remote.OK, if (playOnSender) "Opening it from $me" else "Opened on $me")
        }
        offer(c, item, link)
        return Remote.Result(Remote.OK, "On $me: tap Open there")
    }

    private fun notifId(key: String) = Notif.ID_ALERT_BASE + 460 + (key.hashCode() and 0x1f)

    private fun what(item: Item) = if (item.kind == Kind.VIDEO) "Video" else "Link"

    /** Island card + notification with Open / Play on … / Copy. */
    private fun offer(c: Context, item: Item, link: PeerLink) {
        val url = item.url ?: return
        val id = notifId(url)
        val title = "${what(item)} from ${link.peerName}"
        val sub = describe(item)
        fun pi(action: String, code: Int): PendingIntent {
            val i = Intent(c, SharedOpenActivity::class.java).putExtra("text", item.text).putExtra("pkg", item.pkg)
                .putExtra("peer", link.peerId).putExtra("do", action).putExtra("nid", id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            return PendingIntent.getActivity(c, id * 4 + code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val b = Notif.builder(c, Notif.CH_ALERT).setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle(title).setContentText(sub)
            .setStyle(Notification.BigTextStyle().bigText("$sub\n$url"))
            .setContentIntent(pi("open", 0)).setAutoCancel(true)
            .setCategory(Notification.CATEGORY_RECOMMENDATION)
            .addAction(Notification.Action.Builder(null, if (item.kind == Kind.VIDEO) "Play here" else "Open", pi("here", 1)).build())
            .addAction(Notification.Action.Builder(null, "Play on ${link.peerName}", pi("sender", 2)).build())
            .addAction(Notification.Action.Builder(null, "Copy", pi("copy", 3)).build())
        Notif.notify(c, id, b.build())
        if (IslandController.isStarted) {
            val now = System.currentTimeMillis()
            val peer = link.peerId
            IslandController.post(IslandCard("shared", CardKind.ECO, CardPriority.ECO + 3, "Open ${what(item).lowercase()} from ${link.peerName}?", sub,
                icon = com.unicosystem.app.feature.handoff.Handoff.appIcon(item.pkg), startedAt = now, expiresAt = now + 12_000,
                onTap = { Notif.cancel(c, id); go(c, item, peer, playOnSender) }))
        }
    }

    private fun describe(item: Item): String {
        val url = item.url ?: return item.text.take(80)
        val rest = item.text.replace(url.removePrefix("https://"), "").replace(url, "").trim()
        val site = hostOf(url)
        return if (rest.length in 3..120) "$rest · $site" else site + (Uri.parse(url).path?.takeIf { it.length > 1 }?.let { it.take(40) } ?: "")
    }

    /** Opens [item]: on the sharing device (shown here) when [onSender], otherwise here. */
    fun go(c: Context, item: Item, peerId: String, onSender: Boolean) {
        val url = item.url ?: run { copy(c, item.text); return }
        IslandController.removeCard("shared")
        val link = Hub.link(peerId)
        if (onSender && link != null) {
            WinViewer.pullUrl(c, link, url, item.pkg, item.kind == Kind.VIDEO, { m -> toast(c, m) }) { openHere(c, item) }
            return
        }
        if (onSender) toast(c, "That device isn't linked any more. Opened it here")
        openHere(c, item)
    }

    /** Opens the link here, in the app it came from when possible (videos stay "on the same platform"). */
    fun openHere(c: Context, item: Item): Boolean {
        val url = item.url ?: return false
        val i = viewIntent(c, url, item.pkg, item.kind == Kind.VIDEO)
        if (Perms.canOverlay(c) || c is Activity) {
            try { c.startActivity(i); return true } catch (_: Throwable) {}
            try { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return true } catch (_: Throwable) {}
        }
        // Android didn't let it open from the background: a tap on this opens it
        val id = notifId(url)
        Notif.notify(c, id, Notif.builder(c, Notif.CH_ALERT).setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Tap to open").setContentText(url)
            .setContentIntent(PendingIntent.getActivity(c, id, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true).build())
        return false
    }

    fun viewIntent(c: Context, url: String, fromPkg: String, video: Boolean): Intent {
        val u = Uri.parse(url)
        val base = Intent(Intent.ACTION_VIEW, u).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pm = c.packageManager
        // a plain video file: a video player
        if (video && LinkKind.VIDEO_EXT.containsMatchIn(u.path ?: "")) {
            val v = Intent(Intent.ACTION_VIEW).setDataAndType(u, "video/*").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (v.resolveActivity(pm) != null) return v
        }
        // 1) the app it was shared from, 2) the app made for that site, 3) whatever opens links
        val host = hostOf(url)
        val candidates = ArrayList<String>()
        if (fromPkg.isNotEmpty() && fromPkg != c.packageName) candidates.add(fromPkg)
        for ((sites, apps) in SITE_APPS) if (sites.any { hostIs(host, it) }) candidates.addAll(apps)
        for (p in candidates) {
            val i = Intent(base).setPackage(p)
            if (try { i.resolveActivity(pm) != null } catch (_: Throwable) { false }) return i
        }
        return base
    }

    fun copy(c: Context, text: String) {
        Ui.post {
            try { (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("UniCosystem", text)) } catch (_: Throwable) {}
        }
    }

    private fun toast(c: Context, s: String) = Ui.post { Toast.makeText(c.applicationContext, s, Toast.LENGTH_LONG).show() }

    /** A received file finished: open it right away when "Open shared things automatically" is on. */
    fun fileReceived(c: Context, open: Intent?): Boolean {
        if (!autoOpen || open == null) return false
        if (!Perms.canOverlay(c)) return false
        return try { c.startActivity(Intent(open).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (_: Throwable) { false }
    }
}

/** The buttons on a shared-link notification (an activity, because only activities may open other apps). */
class SharedOpenActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val i = intent
        val text = i?.getStringExtra("text") ?: ""
        val item = Shared.classify(text, i?.getStringExtra("pkg") ?: "")
        val peer = i?.getStringExtra("peer") ?: ""
        i?.getIntExtra("nid", 0)?.takeIf { it != 0 }?.let { Notif.cancel(this, it) }
        when (i?.getStringExtra("do")) {
            "copy" -> { Shared.copy(this, text); Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show() }
            "here" -> Shared.go(this, item, peer, false)
            "sender" -> Shared.go(applicationContext, item, peer, true)
            else -> Shared.go(this, item, peer, Shared.playOnSender)
        }
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}
