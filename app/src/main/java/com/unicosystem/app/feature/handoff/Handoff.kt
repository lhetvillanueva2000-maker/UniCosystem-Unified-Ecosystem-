package com.unicosystem.app.feature.handoff

import android.app.KeyguardManager
import android.app.PendingIntent
import android.app.SearchManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import android.provider.MediaStore
import android.text.InputType
import android.view.accessibility.AccessibilityNodeInfo
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Notif
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.feature.island.CardKind
import com.unicosystem.app.feature.island.CardPriority
import com.unicosystem.app.feature.island.IslandCard
import com.unicosystem.app.feature.island.IslandController
import com.unicosystem.app.feature.island.UniNotificationListener
import com.unicosystem.app.feature.remote.Remote
import com.unicosystem.app.feature.remote.Syncs
import com.unicosystem.app.service.UniAccessibilityService
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Handoff: start something on one device, continue it on another.
 *
 * While you use a device, it notes what you're doing every few seconds (only with Handoff on):
 *  - the page open in a web browser (read from the browser's address bar),
 *  - the song or video playing (from the media controls Android already shares with UniCosystem),
 *  - the note you're writing in a notes app (the text box you're typing in; never passwords).
 * It sends that only to your own linked devices, over the encrypted link. When you put the device
 * down (screen off) or pick up another one (unlock), the other device asks "Continue on this
 * device?" on its island. Tap it and the page / song / video / note opens there; music and video
 * pause on the first device.
 */
object Handoff {
    const val WEB = "web"
    const val MEDIA = "media"
    const val VIDEO = "video"
    const val NOTE = "note"

    /** One thing you were doing on a device. */
    class Act(
        val kind: String,
        val title: String,
        val sub: String = "",
        val url: String = "",
        val pkg: String = "",
        val app: String = "",
        val text: String = "",
        val mediaId: String = "",
        val pos: Long = 0,
        val playing: Boolean = false,
        val at: Long = System.currentTimeMillis()
    ) {
        fun sig() = "$kind|$pkg|$title|$url|${text.hashCode()}"
        fun toJson(): JSONObject = JSONObject().put("k", kind).put("t", title).put("s", sub).put("u", url).put("p", pkg).put("a", app)
            .put("x", text).put("m", mediaId).put("pos", pos).put("pl", playing).put("at", at)

        companion object {
            fun of(o: JSONObject) = Act(o.optString("k"), o.optString("t"), o.optString("s"), o.optString("u"), o.optString("p"), o.optString("a"),
                o.optString("x"), o.optString("m"), o.optLong("pos"), o.optBoolean("pl"), o.optLong("at", System.currentTimeMillis()))
        }
    }

    /** What another device was doing, as last reported. */
    class FromPeer(val peerId: String, val peerName: String, val acts: List<Act>, val left: Boolean, val at: Long)

    val fromPeers = ConcurrentHashMap<String, FromPeer>()
    val listeners = CopyOnWriteArrayList<() -> Unit>()

    private lateinit var app: Context
    private var started = false
    private var mine: List<Act> = emptyList()
    private var lastSentSig = ""
    private var lastSentAt = 0L
    private var lastOffered = ""
    private val iconCache = HashMap<String, Bitmap?>()

    // ---- settings ------------------------------------------------------------------------------

    val on: Boolean get() = Syncs.on("handoff")
    var shareWeb: Boolean
        get() = Prefs.bool("ho_web", true)
        set(v) = Prefs.set("ho_web", v)
    var shareMedia: Boolean
        get() = Prefs.bool("ho_media", true)
        set(v) = Prefs.set("ho_media", v)
    var shareNotes: Boolean
        get() = Prefs.bool("ho_notes", true)
        set(v) = Prefs.set("ho_notes", v)
    /** Ask "Continue on this device?" on the island (off = only listed on Home). */
    var offer: Boolean
        get() = Prefs.bool("ho_offer", true)
        set(v) = Prefs.set("ho_offer", v)

    // ---- known apps ----------------------------------------------------------------------------

    private val urlBars = mapOf(
        "com.android.chrome" to "com.android.chrome:id/url_bar",
        "com.chrome.beta" to "com.chrome.beta:id/url_bar",
        "com.chrome.dev" to "com.chrome.dev:id/url_bar",
        "com.sec.android.app.sbrowser" to "com.sec.android.app.sbrowser:id/location_bar_edit_text",
        "com.sec.android.app.sbrowser.beta" to "com.sec.android.app.sbrowser.beta:id/location_bar_edit_text",
        "org.mozilla.firefox" to "org.mozilla.firefox:id/mozac_browser_toolbar_url_view",
        "org.mozilla.firefox_beta" to "org.mozilla.firefox_beta:id/mozac_browser_toolbar_url_view",
        "org.mozilla.focus" to "org.mozilla.focus:id/mozac_browser_toolbar_url_view",
        "com.microsoft.emmx" to "com.microsoft.emmx:id/url_bar",
        "com.brave.browser" to "com.brave.browser:id/url_bar",
        "com.vivaldi.browser" to "com.vivaldi.browser:id/url_bar",
        "com.kiwibrowser.browser" to "com.kiwibrowser.browser:id/url_bar",
        "com.opera.browser" to "com.opera.browser:id/url_field",
        "com.opera.gx" to "com.opera.gx:id/url_field",
        "com.duckduckgo.mobile.android" to "com.duckduckgo.mobile.android:id/omnibarTextInput",
        "com.mi.globalbrowser" to "com.mi.globalbrowser:id/url",
        "com.heytap.browser" to "com.heytap.browser:id/url_bar"
    )

    private val noteApps = setOf(
        "com.samsung.android.app.notes", "com.google.android.keep", "com.socialnmobile.dongdong", "com.microsoft.office.onenote",
        "notion.id", "md.obsidian", "com.evernote", "net.cozic.joplin", "com.simplemobiletools.notes.pro", "org.fossify.notes",
        "com.miui.notes", "com.oneplus.note", "com.coloros.note", "com.oplus.note", "com.huawei.notepad", "com.standardnotes",
        "com.automattic.simplenote", "com.google.android.apps.docs.editors.docs", "com.microsoft.office.word", "com.nononsenseapps.notepad",
        "org.mozilla.notes", "com.samsung.android.app.memo", "com.apple.notes"
    )

    private val videoApps = setOf(
        "com.google.android.youtube", "com.google.android.apps.youtube.kids", "com.netflix.mediaclient", "org.videolan.vlc",
        "com.mxtech.videoplayer.ad", "com.mxtech.videoplayer.pro", "com.amazon.avod.thirdpartyclient", "com.disney.disneyplus",
        "tv.twitch.android.app", "com.google.android.videos", "com.hbo.hbonow", "com.wbd.stream", "com.plexapp.android",
        "org.jellyfin.mobile", "is.xyz.mpv", "com.crunchyroll.crunchyroid", "com.samsung.android.video", "com.miui.videoplayer"
    )

    private const val YOUTUBE = "com.google.android.youtube"

    // ---- lifecycle -----------------------------------------------------------------------------

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> { Ui.main.removeCallbacks(loop); putDown() }
                Intent.ACTION_SCREEN_ON -> { Ui.main.removeCallbacks(loop); Ui.main.postDelayed(loop, 1500) }
                Intent.ACTION_USER_PRESENT -> { pickedUp() }
            }
        }
    }

    private val loop = object : Runnable {
        override fun run() {
            Ui.main.removeCallbacks(this)
            try { poll() } catch (t: Throwable) { Diag.err("handoff", "poll", t) }
            if (interactive()) Ui.main.postDelayed(this, 3000)
        }
    }

    fun start(ctx: Context) {
        app = ctx.applicationContext
        if (started) return
        started = true
        val f = IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT) }
        try { app.registerReceiver(screen, f) } catch (_: Throwable) {}
        Ui.main.postDelayed(loop, 2000)
    }

    private fun interactive(): Boolean = try { app.getSystemService(PowerManager::class.java).isInteractive } catch (_: Throwable) { true }
    private fun unlocked(): Boolean = interactive() && try { !app.getSystemService(KeyguardManager::class.java).isKeyguardLocked } catch (_: Throwable) { true }

    // ---- this device: what am I doing? ---------------------------------------------------------

    private fun poll() {
        if (!on || Hub.peers().isEmpty() || !unlocked()) return
        val acts = ArrayList<Act>()
        val fg = foreground()
        if (fg != null) {
            val (pkg, root) = fg
            if (shareWeb) browserPage(pkg, root)?.let { acts.add(it) }
            if (shareNotes && acts.isEmpty() && pkg in noteApps) openNote(pkg, root)?.let { acts.add(it) }
        }
        if (shareMedia) playing()?.let { m -> acts.add(m) }
        mine = acts
        val sig = acts.joinToString("#") { it.sig() }
        val now = System.currentTimeMillis()
        // send when it changes, and refresh every 30 s (media position, "still here")
        if (sig != lastSentSig || (acts.isNotEmpty() && now - lastSentAt > 30_000)) {
            lastSentSig = sig
            lastSentAt = now
            send(acts, left = false)
        }
    }

    private fun send(acts: List<Act>, left: Boolean) {
        val a = JSONArray()
        for (x in acts) a.put(x.toJson())
        Remote.broadcastEvent("handoff", JSONObject().put("acts", a).put("left", left))
    }

    /** Screen went off: tell the others, so the device you pick up next can offer to continue. */
    private fun putDown() {
        if (!on || Hub.peers().isEmpty()) return
        val fresh = mine.filter { System.currentTimeMillis() - it.at < 5 * 60_000 }
        if (fresh.isEmpty()) return
        val m = fresh.map { if (it.kind == MEDIA || it.kind == VIDEO) refreshPos(it) else it }
        send(m, left = true)
        lastSentSig = ""
    }

    private fun foreground(): Pair<String, AccessibilityNodeInfo>? {
        val svc = UniAccessibilityService.instance ?: return null
        val root = try { svc.rootInActiveWindow } catch (_: Throwable) { null } ?: return null
        val pkg = root.packageName?.toString() ?: return null
        if (pkg == app.packageName || pkg == "com.android.systemui") return null
        return pkg to root
    }

    private fun appName(pkg: String): String = try {
        app.packageManager.getApplicationLabel(app.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) { pkg }

    private fun isBrowser(pkg: String): Boolean = try {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
        app.packageManager.queryIntentActivities(i, 0).any { it.activityInfo.packageName == pkg }
    } catch (_: Throwable) { false }

    private val urlLike = Regex("^(https?://)?([a-z0-9-]+\\.)+[a-z]{2,}(:\\d+)?(/\\S*)?$", RegexOption.IGNORE_CASE)

    private fun browserPage(pkg: String, root: AccessibilityNodeInfo): Act? {
        var text: String? = null
        urlBars[pkg]?.let { id ->
            text = try { root.findAccessibilityNodeInfosByViewId(id)?.firstOrNull()?.text?.toString() } catch (_: Throwable) { null }
        }
        if (text == null) {
            if (!isBrowser(pkg)) return null
            // unknown browser: look for an address-bar-like text near the top of the screen
            text = findUrlNode(root)
        }
        val raw = text?.trim()?.takeIf { it.isNotEmpty() && !it.contains(' ') && urlLike.matches(it) } ?: return null
        // the bar has focus while you're typing a new address: don't send half-typed text
        if (focusedEditable(root)?.text?.toString()?.trim() == raw) return null
        var url = if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) raw else "https://$raw"
        // Chrome and most browsers show only the site in the bar ("en.wikipedia.org"). The page itself
        // tells accessibility services its full address, so use that to open the same page, not the home page.
        if (!raw.contains('/')) pageAddress(pkg, root, Uri.parse(url).host ?: "")?.let { url = it }
        val host = try { Uri.parse(url).host?.removePrefix("www.") } catch (_: Throwable) { null } ?: raw
        return Act(WEB, host, url.take(200), url = url.take(4000), pkg = pkg, app = appName(pkg))
    }

    private var pageCacheKey = ""
    private var pageCacheUrl: String? = null
    private var pageCacheAt = 0L

    /** The page's full address from the browser's web content (Chromium puts it in the "url" extra). */
    private fun pageAddress(pkg: String, root: AccessibilityNodeInfo, host: String): String? {
        // walking the page is the costly part: at most every 9 s while you stay on the same site
        val key = pkg + "|" + host + "|" + root.windowId
        val now = System.currentTimeMillis()
        if (key == pageCacheKey && now - pageCacheAt < 9000) return pageCacheUrl
        pageCacheAt = now
        var found: String? = null
        try {
            val q = ArrayDeque<AccessibilityNodeInfo>()
            q.add(root)
            var seen = 0
            while (q.isNotEmpty() && seen < 250 && found == null) {
                val n = q.removeFirst(); seen++
                if (n.className?.toString() == "android.webkit.WebView") {
                    val u = n.extras?.getCharSequence("url")?.toString()
                    if (u != null && (u.startsWith("https://") || u.startsWith("http://"))) {
                        val h = Uri.parse(u).host?.removePrefix("www.") ?: ""
                        if (host.isEmpty() || h == host.removePrefix("www.") || h.endsWith("." + host.removePrefix("www.")) || host.removePrefix("www.").endsWith(".$h")) { found = u; break }
                    }
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { q.add(it) }
            }
        } catch (_: Throwable) {}
        pageCacheKey = key
        pageCacheUrl = found?.take(4000)
        return pageCacheUrl
    }

    private fun findUrlNode(root: AccessibilityNodeInfo): String? {
        val screenH = app.resources.displayMetrics.heightPixels
        val r = android.graphics.Rect()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        var seen = 0
        while (stack.isNotEmpty() && seen < 350) {
            val n = stack.removeLast()
            seen++
            n.getBoundsInScreen(r)
            if (r.top > screenH * 0.3f && r.bottom < screenH * 0.85f) continue
            val t = n.text?.toString()
            if (t != null && (n.isEditable || n.className?.contains("EditText") == true || n.viewIdResourceName?.contains("url", true) == true) && urlLike.matches(t.trim())) return t
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it) }
        }
        return null
    }

    private fun focusedEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? = try {
        root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
    } catch (_: Throwable) { null }

    private fun openNote(pkg: String, root: AccessibilityNodeInfo): Act? {
        val n = focusedEditable(root) ?: return null
        if (n.isPassword) return null
        val cls = n.inputType and InputType.TYPE_MASK_VARIATION
        if (cls == InputType.TYPE_TEXT_VARIATION_PASSWORD || cls == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD || cls == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) return null
        val text = n.text?.toString()?.trim() ?: return null
        if (text.isEmpty() || (n.hintText?.toString() == text)) return null
        val first = text.lineSequence().firstOrNull { it.isNotBlank() }?.take(80) ?: "Note"
        return Act(NOTE, first, "${text.length} characters", pkg = pkg, app = appName(pkg), text = text.take(50_000))
    }

    private fun sessions(): List<MediaController> = try {
        if (!Perms.notificationListenerOn(app)) emptyList()
        else app.getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(app, UniNotificationListener::class.java))
    } catch (_: Throwable) { emptyList() }

    private fun playing(): Act? {
        val c = sessions().firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: return null
        val t = com.unicosystem.app.feature.media.NowPlaying.of(c) ?: return null
        val kind = if (c.packageName in videoApps) VIDEO else MEDIA
        // The exact link (Spotify track, YouTube video…). YouTube doesn't say which video it is, so
        // it is looked up once by title in the background and sent with the next update.
        val url = com.unicosystem.app.feature.media.NowPlaying.linkNow(t, 0) ?: ""
        if (url.isEmpty()) com.unicosystem.app.feature.media.NowPlaying.prefetch(t) { lastSentSig = "" }
        return Act(kind, t.title, t.artist, url = url, pkg = c.packageName, app = appName(c.packageName),
            mediaId = t.mediaId.take(200), pos = position(c), playing = true)
    }

    private fun position(c: MediaController): Long {
        val st = c.playbackState ?: return 0
        if (st.position < 0) return 0
        if (st.state != PlaybackState.STATE_PLAYING) return st.position
        val elapsed = SystemClock.elapsedRealtime() - st.lastPositionUpdateTime
        return st.position + (elapsed * st.playbackSpeed).toLong()
    }

    private fun refreshPos(a: Act): Act {
        val c = sessions().firstOrNull { it.packageName == a.pkg } ?: return a
        return Act(a.kind, a.title, a.sub, a.url, a.pkg, a.app, a.text, a.mediaId, position(c), a.playing, System.currentTimeMillis())
    }

    // ---- other devices -------------------------------------------------------------------------

    fun onEvent(ctx: Context, link: PeerLink, d: JSONObject) {
        if (!::app.isInitialized) app = ctx.applicationContext
        val a = d.optJSONArray("acts") ?: JSONArray()
        val acts = (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { o -> Act.of(o) } }.filter { it.kind in setOf(WEB, MEDIA, VIDEO, NOTE) }
        val left = d.optBoolean("left")
        if (acts.isEmpty() && !left) fromPeers.remove(link.peerId)
        else if (acts.isNotEmpty()) fromPeers[link.peerId] = FromPeer(link.peerId, link.peerName, acts, left, System.currentTimeMillis())
        for (l in listeners) try { l() } catch (_: Throwable) {}
        // you put that device down while using this one: offer it right away
        if (left && acts.isNotEmpty() && unlocked()) offerNow(fromPeers[link.peerId] ?: return)
    }

    /** You unlocked this device: offer what you were just doing on another one. */
    private fun pickedUp() {
        Ui.main.removeCallbacks(loop); Ui.main.postDelayed(loop, 1500)
        val now = System.currentTimeMillis()
        val best = fromPeers.values.filter { now - it.at < 3 * 60_000 && Hub.link(it.peerId) != null }.maxByOrNull { it.at } ?: return
        offerNow(best)
    }

    private fun offerNow(p: FromPeer) {
        if (!on || !offer) return
        val a = p.acts.first()
        val sig = p.peerId + a.sig()
        if (sig == lastOffered) return
        lastOffered = sig
        val what = "${label(a.kind)} from ${p.peerName}: ${a.title}"
        val icon = appIcon(a.pkg)
        Ui.post {
            if (IslandController.isStarted) {
                val now = System.currentTimeMillis()
                IslandController.post(IslandCard("handoff", CardKind.ECO, CardPriority.ECO + 4, "Continue on this device?", what,
                    icon = icon, startedAt = now, expiresAt = now + 14_000, onTap = { continueHere(app, p.peerId, 0) }))
            } else notifyOffer(p, a, what)
        }
    }

    private fun notifyOffer(p: FromPeer, a: Act, what: String) {
        val i = Intent(app, HandoffActivity::class.java).putExtra("peer", p.peerId).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        val pi = PendingIntent.getActivity(app, 7101, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        Notif.notify(app, Notif.ID_ALERT_BASE + 520, Notif.builder(app, Notif.CH_ALERT).setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentTitle("Continue on this device?").setContentText(what).setContentIntent(pi).setAutoCancel(true)
            .setTimeoutAfter(60_000).build())
    }

    fun label(kind: String) = when (kind) { WEB -> "Web page"; MEDIA -> "Music"; VIDEO -> "Video"; NOTE -> "Note"; else -> "Activity" }

    fun appIcon(pkg: String): Bitmap? = synchronized(iconCache) {
        if (iconCache.containsKey(pkg)) return iconCache[pkg]
        val b = try {
            val d = app.packageManager.getApplicationIcon(pkg)
            val bmp = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, 96, 96); d.draw(Canvas(bmp)); bmp
        } catch (_: Throwable) { null }
        iconCache[pkg] = b
        b
    }

    /** All the things you can continue here, newest first. */
    fun available(): List<Pair<FromPeer, Act>> {
        val now = System.currentTimeMillis()
        return fromPeers.values.filter { now - it.at < 30 * 60_000 }.sortedByDescending { it.at }.flatMap { p -> p.acts.map { p to it } }
    }

    private fun installed(pkg: String): Boolean = pkg.isNotEmpty() && try { app.packageManager.getPackageInfo(pkg, 0); true } catch (_: Throwable) { false }

    /** Opens activity [index] from device [peerId] here. Returns a short message for a toast. */
    fun continueHere(ctx: Context, peerId: String, index: Int): String {
        if (!::app.isInitialized) app = ctx.applicationContext
        val p = fromPeers[peerId] ?: return "That's no longer available"
        val a = p.acts.getOrNull(index) ?: return "That's no longer available"
        com.unicosystem.app.feature.shortcuts.WidgetItems.bump("a:handoff")
        IslandController.removeCard("handoff")
        val msg = try {
            when (a.kind) {
                WEB -> {
                    val i = Intent(Intent.ACTION_VIEW, Uri.parse(a.url)).addCategory(Intent.CATEGORY_BROWSABLE)
                    if (installed(a.pkg)) i.setPackage(a.pkg)
                    if (!start(i)) start(Intent(Intent.ACTION_VIEW, Uri.parse(a.url)))
                    "Opened ${a.title}"
                }
                NOTE -> {
                    com.unicosystem.app.feature.clipboard.ClipboardSync.setLocal(a.text, quiet = true)
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, a.text).putExtra(Intent.EXTRA_SUBJECT, a.title)
                    if (installed(a.pkg)) send.setPackage(a.pkg)
                    if (!start(send)) start(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, a.text), "Continue your note in"))
                    "Note opened (it's also on the clipboard)"
                }
                VIDEO, MEDIA -> {
                    val elapsed = if (a.playing) System.currentTimeMillis() - a.at else 0
                    val pos = a.pos + elapsed
                    val exact = exactLink(a, pos)
                    if (exact != null) {
                        // the exact video or track, in the same app when it's installed here
                        val u = Uri.parse(exact)
                        val i = Intent(Intent.ACTION_VIEW, u).addCategory(Intent.CATEGORY_BROWSABLE)
                        val viaApp = installed(a.pkg) && start(Intent(i).setPackage(a.pkg))
                        if (!viaApp && !start(i)) start(Intent(Intent.ACTION_VIEW, u))
                        // YouTube links carry the time; other apps are moved there once they play
                        if (!exact.contains("youtube.com") && pos > 5000) Ui.main.postDelayed({ seekWhenReady(a, pos + 4000, 0) }, 4000)
                    } else if (a.pkg == YOUTUBE && a.mediaId.matches(Regex("[A-Za-z0-9_-]{11}"))) {
                        val u = Uri.parse("https://www.youtube.com/watch?v=${a.mediaId}&t=${pos / 1000}s")
                        val i = Intent(Intent.ACTION_VIEW, u)
                        if (installed(YOUTUBE)) i.setPackage(YOUTUBE)
                        start(i)
                    } else if (com.unicosystem.app.feature.media.MediaLinks.isYouTube(a.pkg)) {
                        // not found yet: open YouTube's results for that title (not just the app)
                        val u = Uri.parse(com.unicosystem.app.feature.media.MediaLinks.youTubeSearchPage(a.title, a.sub))
                        val i = Intent(Intent.ACTION_VIEW, u)
                        if (!(installed(YOUTUBE) && start(Intent(i).setPackage(YOUTUBE)))) start(i)
                    } else {
                        val i = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                            .putExtra(SearchManager.QUERY, "${a.title} ${a.sub}".trim())
                            .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, if (a.kind == VIDEO) "vnd.android.cursor.item/video" else MediaStore.Audio.Media.ENTRY_CONTENT_TYPE)
                            .putExtra(MediaStore.EXTRA_MEDIA_TITLE, a.title)
                        if (a.sub.isNotEmpty()) i.putExtra(MediaStore.EXTRA_MEDIA_ARTIST, a.sub)
                        if (installed(a.pkg)) i.setPackage(a.pkg)
                        if (!start(i)) {
                            // no app here plays from a search: open the app at least
                            app.packageManager.getLaunchIntentForPackage(a.pkg)?.let { start(it) }
                                ?: start(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode("${a.title} ${a.sub}"))))
                        }
                        // jump to where you were, once the player is up
                        if (pos > 5000) Ui.main.postDelayed({ seekWhenReady(a, pos + 4000, 0) }, 4000)
                    }
                    "Playing ${a.title}"
                }
                else -> "Can't continue that here"
            }
        } catch (t: Throwable) { Diag.err("handoff", "continue", t); "Couldn't open it here" }
        // let the first device pause what you moved over
        Hub.link(peerId)?.let { Remote.event(it, "handoff_taken", JSONObject().put("k", a.kind).put("p", a.pkg)) }
        fromPeers.remove(peerId)
        for (l in listeners) try { l() } catch (_: Throwable) {}
        return msg
    }

    /** The link to exactly this track/video, with the time where the site supports it. */
    private fun exactLink(a: Act, pos: Long): String? {
        val fromId = com.unicosystem.app.feature.media.MediaLinks.exact(a.pkg, a.mediaId, "", pos)
        if (fromId != null) return fromId
        val u = a.url.takeIf { it.startsWith("https://") } ?: return null
        // a YouTube link found by title: refresh its start time to now
        val m = Regex("[?&]v=([A-Za-z0-9_-]{11})").find(u)
        return if (m != null && u.contains("youtube.com")) com.unicosystem.app.feature.media.MediaLinks.youtube(m.groupValues[1], pos, u.contains("music.youtube.com")) else u
    }

    private fun seekWhenReady(a: Act, pos: Long, tries: Int) {
        val c = sessions().firstOrNull { it.packageName == a.pkg || it.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) == a.title }
        if (c != null && c.playbackState?.state == PlaybackState.STATE_PLAYING) {
            val dur = c.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
            if (dur <= 0 || pos < dur - 3000) try { c.transportControls.seekTo(pos) } catch (_: Throwable) {}
        } else if (tries < 4) Ui.main.postDelayed({ seekWhenReady(a, pos + 2000, tries + 1) }, 2000)
    }

    private fun start(i: Intent): Boolean {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            if (i.`package` != null && app.packageManager.resolveActivity(i, 0) == null && i.action != Intent.ACTION_CHOOSER) return false
            if (Perms.canOverlay(app)) { app.startActivity(i); true }
            else com.unicosystem.app.feature.remote.Handlers.startOrNotify(app, i, "Continue here", "Handoff").let { true }
        } catch (_: Throwable) { false }
    }

    /** The other device continued something from here: pause it on this one. */
    fun onTaken(ctx: Context, link: PeerLink, d: JSONObject) {
        if (!::app.isInitialized) app = ctx.applicationContext
        val kind = d.optString("k")
        if (kind == MEDIA || kind == VIDEO) {
            sessions().firstOrNull { it.packageName == d.optString("p") && it.playbackState?.state == PlaybackState.STATE_PLAYING }
                ?.let { try { it.transportControls.pause() } catch (_: Throwable) {} }
        }
        IslandController.eco("Continued on ${link.peerName}", label(kind))
    }
}

/** Notification tap target for "Continue on this device?" when the island is off (an activity, since Android 12 blocks opening apps from a notification's broadcast). */
class HandoffActivity : android.app.Activity() {
    override fun onCreate(b: android.os.Bundle?) {
        super.onCreate(b)
        val peer = intent?.getStringExtra("peer")
        if (peer != null) android.widget.Toast.makeText(this, Handoff.continueHere(this, peer, intent.getIntExtra("i", 0)), android.widget.Toast.LENGTH_SHORT).show()
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}
