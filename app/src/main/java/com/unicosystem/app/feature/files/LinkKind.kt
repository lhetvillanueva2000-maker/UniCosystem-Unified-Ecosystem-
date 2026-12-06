package com.unicosystem.app.feature.files

import java.net.URI

/**
 * Finds the web address in shared text and tells a video link from a plain link. Plain Kotlin (no
 * Android classes), so it is covered by unit tests.
 */
object LinkKind {
    private val URL = Regex("""(?i)\b((?:https?://|www\.)[^\s<>"'`]+|(?:[a-z0-9-]+\.)+[a-z]{2,}/[^\s<>"'`]*)""")
    private val TRAIL = charArrayOf('.', ',', ')', ']', '!', '?', ';', ':', '"', '\'', '>', '}')

    private val VIDEO_HOSTS = setOf("youtube.com", "youtu.be", "tiktok.com", "twitch.tv", "netflix.com", "vimeo.com", "dailymotion.com", "dai.ly", "fb.watch")
    val VIDEO_EXT = Regex("\\.(mp4|m4v|webm|mkv|mov|3gp|m3u8|mpd)$", RegexOption.IGNORE_CASE)

    /** The first web address in [text], with https:// added to "www.x.com/…", or null. */
    fun firstUrl(text: String): String? {
        for (m in URL.findAll(text)) {
            var u = m.value.trimEnd(*TRAIL)
            // keep a closing bracket that belongs to the address, e.g. Wikipedia's ..._(film)
            if (m.value.length > u.length && m.value[u.length] == ')' && u.count { it == '(' } > u.count { it == ')' }) u += ")"
            val lower = u.lowercase()
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) u = "https://$u"
            if (host(u).contains('.')) return u
        }
        return null
    }

    /** "youtube.com" for "https://m.youtube.com/watch?v=…" ("www." and "m." dropped). */
    fun host(url: String): String = try {
        (URI(url.replace(" ", "%20")).host ?: "").lowercase().removePrefix("www.").removePrefix("m.")
    } catch (_: Throwable) {
        url.substringAfter("://").substringBefore('/').substringBefore('?').lowercase().removePrefix("www.").removePrefix("m.")
    }

    fun path(url: String): String = try { URI(url.replace(" ", "%20")).rawPath ?: "" } catch (_: Throwable) {
        url.substringAfter("://").substringAfter('/', "").substringBefore('?').let { "/$it" }
    }

    fun hostIs(host: String, site: String) = host == site || host.endsWith(".$site")

    /** A link people watch: YouTube, TikTok, Twitch, Netflix, reels, a .mp4 … */
    fun isVideo(url: String): Boolean {
        val h = host(url)
        val p = path(url).lowercase()
        if (hostIs(h, "music.youtube.com")) return false
        return VIDEO_HOSTS.any { hostIs(h, it) } ||
            (hostIs(h, "instagram.com") && (p.startsWith("/reel") || p.startsWith("/tv"))) ||
            (hostIs(h, "facebook.com") && (p.contains("/watch") || p.contains("/videos") || p.contains("/reel"))) ||
            (hostIs(h, "x.com") && p.contains("/video")) ||
            VIDEO_EXT.containsMatchIn(p)
    }
}
