package com.unicosystem.app.feature.media

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.feature.island.UniNotificationListener
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * What's playing on this device, and the link that opens exactly that on another device.
 * Reading other apps' players needs "Notification access" (Android's rule for media sessions).
 */
object NowPlaying {
    class Track(
        val pkg: String,
        val title: String,
        val artist: String,
        val mediaId: String,
        val mediaUri: String,
        val posMs: Long,
        val durationMs: Long,
        val playing: Boolean,
    )

    /** A link and whether it is the exact track/video (false = a search for it). */
    class Link(val url: String, val exact: Boolean)

    fun sessions(ctx: Context): List<MediaController> = try {
        if (!Perms.notificationListenerOn(ctx)) emptyList()
        else ctx.getSystemService(MediaSessionManager::class.java)
            .getActiveSessions(ComponentName(ctx, UniNotificationListener::class.java))
    } catch (_: Throwable) { emptyList() }

    /** The track that is playing right now, or null. */
    fun current(ctx: Context): Track? {
        val c = sessions(ctx).firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: return null
        return of(c)
    }

    fun of(c: MediaController): Track? {
        val md = c.metadata ?: return null
        val title = md.getString(MediaMetadata.METADATA_KEY_TITLE) ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: return null
        val artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: ""
        val uri = md.getString(MediaMetadata.METADATA_KEY_MEDIA_URI) ?: c.metadata?.description?.mediaUri?.toString() ?: ""
        return Track(c.packageName, title.take(200), artist.take(200),
            md.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)?.take(300) ?: c.metadata?.description?.mediaId?.take(300) ?: "",
            uri.take(2000), position(c), md.getLong(MediaMetadata.METADATA_KEY_DURATION), c.playbackState?.state == PlaybackState.STATE_PLAYING)
    }

    fun position(c: MediaController): Long {
        val st = c.playbackState ?: return 0
        if (st.position < 0) return 0
        if (st.state != PlaybackState.STATE_PLAYING) return st.position
        val elapsed = SystemClock.elapsedRealtime() - st.lastPositionUpdateTime
        return st.position + (elapsed * st.playbackSpeed).toLong()
    }

    // YouTube's own player doesn't say which video it is, so it is looked up by title once and remembered.
    private val ytCache = ConcurrentHashMap<String, String>()

    /** True when finding the exact video may need a lookup on youtube.com (slow: off the main thread). */
    fun needsLookup(t: Track): Boolean =
        MediaLinks.exact(t.pkg, t.mediaId, t.mediaUri, t.posMs) == null && (MediaLinks.isYouTube(t.pkg) || MediaLinks.isYouTubeMusic(t.pkg))

    /**
     * The link for [t]. Exact when the app says which track it is; for YouTube, looked up by title
     * and channel on youtube.com (only if "Find the exact YouTube video" is on); otherwise a search.
     * May block for a few seconds: call off the main thread.
     */
    fun link(t: Track, posMs: Long = t.posMs): Link {
        MediaLinks.exact(t.pkg, t.mediaId, t.mediaUri, posMs)?.let { return Link(it, true) }
        if ((MediaLinks.isYouTube(t.pkg) || MediaLinks.isYouTubeMusic(t.pkg)) && lookupAllowed) {
            val key = t.title + "|" + t.artist
            val id = ytCache[key] ?: lookUpYouTube(t.title, t.artist)?.also { ytCache[key] = it }
            if (id != null) return Link(MediaLinks.youtube(id, posMs, MediaLinks.isYouTubeMusic(t.pkg)), true)
        }
        return Link(MediaLinks.search(t.pkg, t.title, t.artist), false)
    }

    /** The exact link if it is known right now (no network). */
    fun linkNow(t: Track, posMs: Long = t.posMs): String? {
        MediaLinks.exact(t.pkg, t.mediaId, t.mediaUri, posMs)?.let { return it }
        val id = ytCache[t.title + "|" + t.artist] ?: return null
        return MediaLinks.youtube(id, posMs, MediaLinks.isYouTubeMusic(t.pkg))
    }

    private val looking = java.util.Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    /** Starts a background YouTube lookup for [t] (once per title); [done] runs on a worker thread. */
    fun prefetch(t: Track, done: (() -> Unit)? = null) {
        if (!needsLookup(t) || !lookupAllowed) return
        val key = t.title + "|" + t.artist
        if (ytCache.containsKey(key) || !looking.add(key)) return
        Thread({
            try { lookUpYouTube(t.title, t.artist)?.let { ytCache[key] = it; done?.invoke() } } finally { looking.remove(key) }
        }, "uni-yt-lookup").also { it.isDaemon = true }.start()
    }

    /** Setting: look a YouTube video up by its title on youtube.com to get its exact link. */
    var lookupAllowed: Boolean
        get() = Prefs.bool("media_yt_lookup", true)
        set(v) = Prefs.set("media_yt_lookup", v)

    private fun lookUpYouTube(title: String, channel: String): String? = try {
        val c = URL(MediaLinks.youTubeSearchPage(title, channel)).openConnection() as HttpURLConnection
        c.connectTimeout = 5000; c.readTimeout = 7000
        c.instanceFollowRedirects = true
        c.setRequestProperty("Accept-Language", "en")
        // without cookies YouTube shows a consent page in some countries; this asks for the plain results
        c.setRequestProperty("Cookie", "CONSENT=YES+1")
        val html = c.inputStream.use { s -> s.readNBytesCompat(3_000_000).toString(Charsets.UTF_8) }
        c.disconnect()
        MediaLinks.pickFromSearchPage(html, title, channel).also { Diag.log("media", "YouTube lookup '${title.take(40)}': ${it ?: "not found"}") }
    } catch (t: Throwable) { Diag.log("media", "YouTube lookup failed: ${t.javaClass.simpleName}"); null }

    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (out.size() < max) { val n = read(buf); if (n < 0) break; out.write(buf, 0, n) }
        return out.toByteArray()
    }
}
