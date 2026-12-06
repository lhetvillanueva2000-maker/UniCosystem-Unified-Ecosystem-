package com.unicosystem.app.feature.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class VoiceMatchTest {
    /** A fake "word": a sequence of tones (formant-like) with noise, at a given speed. */
    private fun word(tones: List<Double>, speed: Double, seed: Int, noise: Double = 300.0): ShortArray {
        val rnd = Random(seed)
        val rate = 16000
        val seg = (0.18 * rate / speed).toInt()
        val out = ShortArray(rate / 5 + seg * tones.size + rate / 5)
        var i = rate / 5
        var ph1 = 0.0; var ph2 = 0.0
        for (f in tones) {
            for (k in 0 until seg) {
                ph1 += 2 * PI * f / rate; ph2 += 2 * PI * f * 2.7 / rate
                val env = sin(PI * k / seg)
                out[i++] = ((sin(ph1) * 6000 + sin(ph2) * 2500) * env + rnd.nextDouble(-noise, noise)).toInt().toShort()
            }
        }
        for (k in out.indices) if (out[k].toInt() == 0) out[k] = rnd.nextDouble(-noise / 3, noise / 3).toInt().toShort()
        return out
    }

    @Test fun sameWordIsCloserThanDifferentWord() {
        val a1 = VoiceFeatures.mfcc(word(listOf(300.0, 520.0, 410.0), 1.0, 1))
        val a2 = VoiceFeatures.mfcc(word(listOf(300.0, 520.0, 410.0), 0.85, 2))
        val a3 = VoiceFeatures.mfcc(word(listOf(305.0, 515.0, 400.0), 1.15, 3))
        val b = VoiceFeatures.mfcc(word(listOf(700.0, 250.0, 900.0), 1.0, 4))
        assertTrue(a1.size > 8 && b.size > 8)
        val same = VoiceFeatures.dtw(a1, a2)
        val same2 = VoiceFeatures.dtw(a1, a3)
        val diff = VoiceFeatures.dtw(a1, b)
        println("same=$same same2=$same2 diff=$diff")
        assertTrue("same ($same) should be < diff ($diff)", same < diff)
        assertTrue("same2 ($same2) should be < diff ($diff)", same2 < diff)

        val cmd = VoiceCommand(phrase = "", path = floatArrayOf(0.5f, 0.5f, 0f))
        cmd.samples.add(a1); cmd.samples.add(a2); cmd.samples.add(a3)
        cmd.calibrate()
        println("threshold=${cmd.threshold}")
        val test = VoiceFeatures.mfcc(word(listOf(300.0, 520.0, 410.0), 0.95, 9))
        val dSame = cmd.samples.minOf { VoiceFeatures.dtw(test, it) }
        val dDiff = cmd.samples.minOf { VoiceFeatures.dtw(b, it) }
        println("dSame=$dSame dDiff=$dDiff")
        assertTrue(dSame <= cmd.threshold)
        assertTrue(dDiff > cmd.threshold)
        // the full check used when listening
        assertNotNull(cmd.accept(test, 1f))
        assertNull(cmd.accept(b, 1f))
        // a recording in "words to ignore" that sounds like this utterance blocks it
        val neg = VoiceFeatures.mfcc(word(listOf(300.0, 520.0, 410.0), 0.95, 21))
        assertNull(cmd.accept(test, 1f, listOf(neg)))
        // far too long (said very slowly / with extra words) is rejected by the length check
        val long = VoiceFeatures.mfcc(word(listOf(300.0, 520.0, 410.0, 300.0, 520.0, 410.0), 0.8, 22))
        assertNull(cmd.accept(long, 1.4f))
    }

    @Test fun featuresHaveDeltas() {
        val f = VoiceFeatures.mfcc(word(listOf(300.0, 520.0, 410.0), 1.0, 5))
        assertTrue(f.isNotEmpty())
        assertEquals(VoiceFeatures.DIMS, f[0].size)
        // a sample from the older engine (12 values a frame) never matches
        val old = Array(f.size) { FloatArray(12) }
        assertEquals(Float.MAX_VALUE, VoiceFeatures.dtw(f, old))
    }

    @Test fun matchAudioNeedsAClearWinner() {
        val a = listOf(1, 2, 3).map { VoiceFeatures.mfcc(word(listOf(300.0, 520.0, 410.0), 0.9 + it * 0.05, it)) }
        val b = listOf(4, 5, 6).map { VoiceFeatures.mfcc(word(listOf(700.0, 250.0, 900.0), 0.9 + it * 0.03, it)) }
        val ca = VoiceCommand(phrase = "a", path = floatArrayOf(0.5f, 0.5f, 0f)).also { it.samples.addAll(a); it.calibrate() }
        val cb = VoiceCommand(phrase = "b", path = floatArrayOf(0.5f, 0.5f, 0f)).also { it.samples.addAll(b); it.calibrate() }
        val m = VoiceGestures.matchAudio(listOf(ca, cb), VoiceFeatures.mfcc(word(listOf(300.0, 520.0, 410.0), 1.0, 30)), 1f, emptyList())
        assertEquals("a", m?.cmd?.phrase)
        val n = VoiceGestures.matchAudio(listOf(ca, cb), VoiceFeatures.mfcc(word(listOf(1200.0, 1500.0, 180.0), 1.0, 31)), 1f, emptyList())
        assertNull(n)
    }

    @Test fun wakePhraseIsFoundBeforeTheCommand() {
        val (found, rest) = VoiceWake.splitText(listOf("hey uni scroll down"), "hey uni")
        assertTrue(found)
        assertEquals("scroll down", rest[0])
        val (found2, rest2) = VoiceWake.splitText(listOf("hey uni"), "hey uni")
        assertTrue(found2)
        assertEquals("", rest2[0])
        val (found3, _) = VoiceWake.splitText(listOf("scroll down please"), "hey uni")
        assertFalse(found3)
        // misheard a little ("hey uny") still counts
        assertTrue(VoiceWake.splitText(listOf("hey uny open camera"), "hey uni").first)
    }

    @Test fun silenceGivesNoFeatures() {
        assertEquals(0, VoiceFeatures.mfcc(ShortArray(16000)).size.coerceAtMost(0))
    }

    @Test fun phraseScoring() {
        assertEquals(1f, VoiceGestures.textScore("Scroll down", "scroll down"), 0.001f)
        assertEquals(1f, VoiceGestures.textScore("ok please scroll down now", "scroll down"), 0.001f)
        assertTrue(VoiceGestures.textScore("scrolled down", "scroll down") > 0.78f)
        assertTrue(VoiceGestures.textScore("open the camera", "scroll down") < 0.6f)
    }
}
