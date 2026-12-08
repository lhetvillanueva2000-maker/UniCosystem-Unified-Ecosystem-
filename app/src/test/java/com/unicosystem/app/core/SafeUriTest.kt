package com.unicosystem.app.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeUriTest {
    @Test fun sharedStorageIsAllowed() {
        assertTrue(SafeUri.isSharedStorage("/storage/emulated/0/Download/photo.jpg"))
        assertTrue(SafeUri.isSharedStorage("/sdcard/Music/song.mp3"))
    }

    @Test fun privateStorageIsRefused() {
        assertFalse(SafeUri.isSharedStorage("/data/data/com.unicosystem.app/shared_prefs/uni_pairing.xml"))
        assertFalse(SafeUri.isSharedStorage("/data/user/0/com.unicosystem.app/files/account/backup.ucbak"))
        assertFalse(SafeUri.isSharedStorage("/proc/self/maps"))
        assertFalse(SafeUri.isSharedStorage("/storage/emulated/0/../../data/data/x"))
    }
}

class FileNameTest {
    @Test fun namesCannotClimbOutOrHide() {
        org.junit.Assert.assertEquals("_.._etc_passwd", SafeUri.cleanName("/../etc/passwd"))
        org.junit.Assert.assertEquals("file", SafeUri.cleanName(".."))
        org.junit.Assert.assertEquals("bashrc", SafeUri.cleanName(".bashrc"))
        org.junit.Assert.assertEquals("ab.txt", SafeUri.cleanName("a\u0000b.txt"))
        val long = SafeUri.cleanName("x".repeat(500) + ".mp4")
        org.junit.Assert.assertEquals(120, long.length)
        org.junit.Assert.assertTrue(long.endsWith(".mp4"))
    }
}
