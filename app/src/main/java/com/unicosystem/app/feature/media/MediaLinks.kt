package com.unicosystem.app.feature.media

import java.net.URLEncoder

/**
 * Turns what a music or video app reports about the track it's playing into a link that opens the
 * same track or video on another device. Pure Kotlin (no Android), so it is unit-tested.
 */
object MediaLinks {
    const val YOUTUBE = "com.google.android.youtube"
    const val YOUTUBE_MUSIC = "com.google.android.apps.youtube.music"
    const val YOUTUBE_KIDS = "com.google.android.apps.youtube.kids"
    const val SPOTIFY = "com.spotify.music"

    private val ytId = Regex("^[A-Za-z0-9_-]{11}$")
    private val spotifyUri = Regex("^spotify:(track|episode|album|playlist|show|artist):([A-Za-z0-9]{10,40})$")
    private val ytInText = Regex("(?:youtube\\.com/(?:watch\\?(?:.*&)?v=|shorts/|live/)|youtu\\.be/)([A-Za-z0-9_-]{11})")

    fun isYouTube(pkg: String) = pkg == YOUTUBE || pkg == YOUTUBE_KIDS || pkg.startsWith("app.revanced.android.youtube") || pkg == "app.rvx.android.youtube"
    fun isYouTubeMusic(pkg: String) = pkg == YOUTUBE_MUSIC || pkg.startsWith("app.revanced.android.apps.youtube.music")

    /**
     * The exact link, when the app tells us enough: Spotify URIs, YouTube / YouTube Music video IDs,
     * or a web address in the media URI. Null when only a search could find it.
     * [posMs] adds a start time where the site supports it (YouTube).
     */
    fun exact(pkg: String, mediaId: String, mediaUri: String = "", posMs: Long = 0): String? {
        val id = mediaId.trim()
        spotifyUri.matchEntire(id)?.let { m -> return "https://open.spotify.com/${m.groupValues[1]}/${m.groupValues[2]}" }
        // some players put a full link in the media id or URI
        for (s in listOf(id, mediaUri.trim())) {
            ytInText.find(s)?.let { m -> return youtube(m.groupValues[1], posMs, music = isYouTubeMusic(pkg)) }
            if (s.startsWith("https://open.spotify.com/")) return s.substringBefore('?')
        }
        if ((isYouTube(pkg) || isYouTubeMusic(pkg)) && ytId.matches(id)) return youtube(id, posMs, music = isYouTubeMusic(pkg))
        val u = mediaUri.trim()
        if (u.startsWith("https://") && u.length < 2000 && !u.contains(' ')) return u
        return null
    }

    fun youtube(id: String, posMs: Long = 0, music: Boolean = false): String {
        val base = if (music) "https://music.youtube.com/watch?v=$id" else "https://www.youtube.com/watch?v=$id"
        val s = posMs / 1000
        return if (s >= 5) "$base&t=${s}s" else base
    }

    /** A search for the track in the app it was playing in (for players that don't say which track). */
    fun search(pkg: String, title: String, artist: String): String {
        val q = enc(listOf(title, artist).filter { it.isNotBlank() }.joinToString(" "))
        return when {
            pkg == SPOTIFY -> "https://open.spotify.com/search/$q"
            isYouTubeMusic(pkg) -> "https://music.youtube.com/search?q=$q"
            pkg == "com.apple.android.music" -> "https://music.apple.com/search?term=$q"
            pkg == "deezer.android.app" -> "https://www.deezer.com/search/$q"
            pkg == "com.soundcloud.android" -> "https://soundcloud.com/search?q=$q"
            else -> "https://www.youtube.com/results?search_query=$q"
        }
    }

    fun youTubeSearchPage(title: String, channel: String): String =
        "https://www.youtube.com/results?search_query=" + enc(listOf(title, channel).filter { it.isNotBlank() }.joinToString(" "))

    /**
     * Picks the video for [title] (by [channel]) from a YouTube search results page. Prefers an
     * exact title match, then a title that contains it; never guesses from an unrelated result.
     */
    fun pickFromSearchPage(html: String, title: String, channel: String = ""): String? {
        val want = norm(title)
        if (want.isEmpty()) return null
        val re = Regex("\"videoRenderer\":\\{\"videoId\":\"([A-Za-z0-9_-]{11})\"(.{0,4000}?)\"title\":\\{\"runs\":\\[\\{\"text\":\"((?:[^\"\\\\]|\\\\.)*)\"")
        var loose: String? = null
        var n = 0
        for (m in re.findAll(html)) {
            if (++n > 20) break
            val id = m.groupValues[1]
            val t = norm(unescape(m.groupValues[3]))
            val near = html.substring(m.range.last, minOf(html.length, m.range.last + 3000))
            val byChannel = channel.isBlank() || norm(near).contains(norm(channel))
            if (t == want && byChannel) return id
            if (t == want && loose == null) loose = id
            if (loose == null && want.length >= 8 && (t.contains(want) || want.contains(t) && t.length >= 8) && byChannel) loose = id
        }
        return loose
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    private fun unescape(s: String): String {
        val b = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) {
                    'u' -> if (i + 5 < s.length) { s.substring(i + 2, i + 6).toIntOrNull(16)?.let { b.append(it.toChar()) }; i += 6; continue }
                    'n' -> b.append(' ')
                    else -> b.append(n)
                }
                i += 2; continue
            }
            b.append(c); i++
        }
        return b.toString()
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
