package com.unicosystem.app

import com.unicosystem.app.feature.media.MediaLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaLinksTest {
    @Test fun spotifyUrisBecomeLinks() {
        assertEquals("https://open.spotify.com/track/6rqhFgbbKwnb9MLmUQDhG6",
            MediaLinks.exact(MediaLinks.SPOTIFY, "spotify:track:6rqhFgbbKwnb9MLmUQDhG6"))
        assertEquals("https://open.spotify.com/episode/4rOoJ6Egrf8K2IrywzwOMk",
            MediaLinks.exact(MediaLinks.SPOTIFY, "spotify:episode:4rOoJ6Egrf8K2IrywzwOMk"))
    }

    @Test fun youTubeIdsBecomeVideoLinksWithTheTime() {
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=83s", MediaLinks.exact(MediaLinks.YOUTUBE, "dQw4w9WgXcQ", posMs = 83_400))
        assertEquals("https://music.youtube.com/watch?v=dQw4w9WgXcQ", MediaLinks.exact(MediaLinks.YOUTUBE_MUSIC, "dQw4w9WgXcQ"))
        // an 11-character id from some other app is not taken for a YouTube video
        assertNull(MediaLinks.exact("com.example.player", "abcdefghijk"))
        // a full link in the media URI is used as it is
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", MediaLinks.exact("com.example.player", "", "https://youtu.be/dQw4w9WgXcQ"))
    }

    @Test fun searchFallbackStaysOnTheSamePlatform() {
        assertTrue(MediaLinks.search(MediaLinks.SPOTIFY, "Blinding Lights", "The Weeknd").startsWith("https://open.spotify.com/search/Blinding%20Lights"))
        assertTrue(MediaLinks.search(MediaLinks.YOUTUBE, "The Vanishing of Kane 204", "").startsWith("https://www.youtube.com/results?search_query="))
    }

    @Test fun picksTheMatchingVideoFromSearchResults() {
        val html = """...{"videoRenderer":{"videoId":"AAAAAAAAAAA","thumbnail":{},"title":{"runs":[{"text":"Kane reacts to everything"}]},"ownerText":{"runs":[{"text":"Someone"}]}}
            {"videoRenderer":{"videoId":"BBBBBBBBBBB","thumbnail":{},"title":{"runs":[{"text":"The Vanishing of Kane 204"}]},"ownerText":{"runs":[{"text":"Kane Pixels"}]}}..."""
        assertEquals("BBBBBBBBBBB", MediaLinks.pickFromSearchPage(html, "The Vanishing of Kane 204", "Kane Pixels"))
        assertEquals("BBBBBBBBBBB", MediaLinks.pickFromSearchPage(html, "The Vanishing of Kane 204"))
        assertNull(MediaLinks.pickFromSearchPage(html, "Something else entirely"))
    }

    @Test fun unescapesTitles() {
        val html = """{"videoRenderer":{"videoId":"CCCCCCCCCCC","title":{"runs":[{"text":"Rock & Roll \"Live\""}]}}"""
        assertEquals("CCCCCCCCCCC", MediaLinks.pickFromSearchPage(html, "Rock & Roll \"Live\""))
    }
}
