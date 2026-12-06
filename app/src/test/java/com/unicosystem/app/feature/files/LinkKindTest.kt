package com.unicosystem.app.feature.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkKindTest {
    @Test
    fun findsLinksInSharedText() {
        assertEquals("https://example.com/a?b=1", LinkKind.firstUrl("https://example.com/a?b=1"))
        assertEquals("https://youtu.be/dQw4w9WgXcQ?si=x", LinkKind.firstUrl("Check this out! https://youtu.be/dQw4w9WgXcQ?si=x"))
        assertEquals("http://news.site.org/story", LinkKind.firstUrl("Read: http://news.site.org/story."))
        assertEquals("https://www.google.com", LinkKind.firstUrl("go to www.google.com"))
        assertEquals("https://en.wikipedia.org/wiki/Up_(2009_film)", LinkKind.firstUrl("(see https://en.wikipedia.org/wiki/Up_(2009_film))"))
        assertEquals("https://github.com/user/repo", LinkKind.firstUrl("github.com/user/repo is mine"))
    }

    @Test
    fun plainTextIsNotALink() {
        assertNull(LinkKind.firstUrl("Buy milk, eggs and bread"))
        assertNull(LinkKind.firstUrl("e.g. this, i.e. that"))
        assertNull(LinkKind.firstUrl("version 2.2.0 is out"))
        assertNull(LinkKind.firstUrl(""))
    }

    @Test
    fun tellsVideosFromLinks() {
        assertTrue(LinkKind.isVideo("https://www.youtube.com/watch?v=abc"))
        assertTrue(LinkKind.isVideo("https://m.youtube.com/shorts/abc"))
        assertTrue(LinkKind.isVideo("https://youtu.be/abc"))
        assertTrue(LinkKind.isVideo("https://vm.tiktok.com/ZMabc/"))
        assertTrue(LinkKind.isVideo("https://www.instagram.com/reel/abc/"))
        assertTrue(LinkKind.isVideo("https://cdn.site.com/clip.MP4"))
        assertFalse(LinkKind.isVideo("https://www.instagram.com/p/abc/"))
        assertFalse(LinkKind.isVideo("https://music.youtube.com/watch?v=abc"))
        assertFalse(LinkKind.isVideo("https://example.com/watch"))
        assertEquals("youtube.com", LinkKind.host("https://m.youtube.com/watch?v=1"))
    }
}
