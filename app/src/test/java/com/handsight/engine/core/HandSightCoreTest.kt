package com.handsight.engine.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

/**
 * Pure-JVM tests for the HandSight core (no device needed): `./gradlew test` / `testDebugUnitTest`.
 * gesture_fixtures.txt holds real MediaPipe landmarks of photographed hands (normal, backlit, dark, hazy, far)
 * with the gesture the reference (HTML lab) implementation produced.
 */
class HandSightCoreTest {

    private val poseKey = mapOf(
        "open" to HandPose.OPEN, "four" to HandPose.FOUR, "fist" to HandPose.FIST, "thumbs_up" to HandPose.THUMBS_UP,
        "thumbs_down" to HandPose.THUMBS_DOWN, "point" to HandPose.POINT, "lshape" to HandPose.L_SHAPE, "peace" to HandPose.PEACE,
        "three" to HandPose.THREE, "rock" to HandPose.ROCK, "ily" to HandPose.ILY, "shaka" to HandPose.SHAKA, "ok" to HandPose.OK,
        "pinch" to HandPose.PINCH, "none" to HandPose.NONE
    )

    private fun pts(csv: String): Array<Pt> {
        val v = csv.split(",").map { it.toFloat() }
        return Array(21) { Pt(v[it * 3], v[it * 3 + 1], v[it * 3 + 2]) }
    }

    @Test
    fun gestureMathMatchesReferenceOnRealLandmarks() {
        val text = javaClass.getResourceAsStream("/handsight/gesture_fixtures.txt")!!.bufferedReader().readText()
        var n = 0
        for (line in text.lines().filter { it.isNotBlank() }) {
            val c = line.split("|")
            val want = poseKey.getValue(c[1]); val ref = poseKey.getValue(c[2])
            val ext = c[3].split(",").map { it.toFloat() }
            val f = GestureMath.features(pts(c[8]), pts(c[7]), 360f / 640f, HandFeatures())
            for (i in 0 until 5) assertEquals("${c[0]} ext[$i]", ext[i], f.ext[i], 2e-3f)
            assertEquals("${c[0]} pinch", c[4].toFloat(), f.pinch, 2e-3f)
            assertEquals("${c[0]} up", c[5].toFloat(), f.up, 2e-3f)
            assertEquals("${c[0]} down", c[6].toFloat(), f.down, 2e-3f)
            val got = GestureMath.classify(f)
            assertEquals("${c[0]} vs reference", ref, got)
            assertEquals("${c[0]} vs ground truth", want, got)
            n++
        }
        assertTrue("fixtures loaded", n >= 50)
    }

    // ---------------------------------------------------------------- synthetic tracker scenarios (30 fps)

    private class Env : Tracker.Env {
        override val config = HandSightConfig()
        override val aiFps = 30f
        override val imgAge = 0.0
        var t = 100.0
        val events = ArrayList<MotionGesture>()
        override fun now() = t
        override fun emit(g: MotionGesture, track: Track?) { events.add(g) }
        override fun poseChanged(track: Track, previous: HandPose) {}
        fun take(): List<MotionGesture> { val r = events.toList(); events.clear(); return r }
    }

    private val shape = arrayOf(
        floatArrayOf(0f, 0.5f), floatArrayOf(-0.25f, 0.35f), floatArrayOf(-0.38f, 0.2f), floatArrayOf(-0.45f, 0.05f), floatArrayOf(-0.5f, -0.08f),
        floatArrayOf(-0.15f, 0f), floatArrayOf(-0.17f, -0.25f), floatArrayOf(-0.18f, -0.4f), floatArrayOf(-0.19f, -0.52f),
        floatArrayOf(0f, -0.02f), floatArrayOf(0f, -0.3f), floatArrayOf(0f, -0.47f), floatArrayOf(0f, -0.6f),
        floatArrayOf(0.14f, 0f), floatArrayOf(0.15f, -0.25f), floatArrayOf(0.16f, -0.4f), floatArrayOf(0.17f, -0.5f),
        floatArrayOf(0.27f, 0.05f), floatArrayOf(0.3f, -0.12f), floatArrayOf(0.32f, -0.23f), floatArrayOf(0.33f, -0.32f)
    )

    private fun hand(cx: Float, cy: Float, s: Float, pinch: Boolean = false): Detection {
        val lm = Array(21) { Pt() }; val w = Array(21) { Pt() }
        for (i in 0 until 21) {
            var x = shape[i][0]; var y = shape[i][1]
            if (pinch && i == 8) { x = -0.48f; y = -0.06f }
            if (pinch && i == 7) { x = -0.35f; y = -0.2f }
            lm[i].set(cx + x * s, cy + y * s * 16f / 9f, 0f)
            w[i].set(x * 0.09f / 0.5f, y * 0.09f / 0.5f, 0f)
        }
        return Detection(lm, w, Handedness.RIGHT, 0.95f).computeGeometry(9f / 16f)
    }

    private fun run(tr: Tracker, env: Env, frames: Int, f: (Int) -> Detection?) {
        val dt = 1.0 / 30
        for (k in 0 until frames) { env.t += dt; val d = f(k); tr.update(if (d == null) emptyList() else listOf(d), env.t, dt) }
    }

    @Test
    fun motionGesturesFromSyntheticTracks() {
        val env = Env(); val tr = Tracker(env).apply { aspect = 9f / 16f }
        run(tr, env, 30) { hand(0.3f, 0.5f, 0.12f) }
        assertEquals(HandPose.OPEN, tr.tracks[0].cur); assertEquals(emptyList<MotionGesture>(), env.take())
        run(tr, env, 11) { hand(0.3f + it * 0.04f, 0.5f, 0.12f) }; run(tr, env, 20) { hand(0.7f, 0.5f, 0.12f) }
        assertEquals(listOf(MotionGesture.SWIPE_RIGHT), env.take())
        run(tr, env, 11) { hand(0.7f - it * 0.04f, 0.5f, 0.12f) }; run(tr, env, 20) { hand(0.3f, 0.5f, 0.12f) }
        assertEquals(listOf(MotionGesture.SWIPE_LEFT), env.take())
        run(tr, env, 10) { hand(0.3f, 0.6f - it * 0.04f, 0.12f) }; run(tr, env, 20) { hand(0.3f, 0.2f, 0.12f) }
        assertEquals(listOf(MotionGesture.SWIPE_UP), env.take())
        // a one-frame jump (tracking glitch) must NOT count as a swipe
        run(tr, env, 1) { hand(0.62f, 0.5f, 0.12f) }; run(tr, env, 20) { hand(0.62f, 0.5f, 0.12f) }
        assertEquals(emptyList<MotionGesture>(), env.take())
        run(tr, env, 40) { hand(0.5f + 0.07f * kotlin.math.sin(it / 30.0 * 2 * Math.PI * 2.2).toFloat(), 0.5f, 0.12f) }
        assertEquals(listOf(MotionGesture.WAVE), env.take())
        run(tr, env, 20) { hand(0.5f, 0.5f, 0.12f) }; env.take()
        run(tr, env, 5) { hand(0.5f, 0.5f, 0.12f, pinch = true) }; run(tr, env, 20) { hand(0.5f, 0.5f, 0.12f) }
        assertEquals(listOf(MotionGesture.PINCH_TAP), env.take())
        assertEquals(1, tr.tracks.size)
    }

    @Test
    fun briefDropoutKeepsSameHandId() {
        val env = Env(); val tr = Tracker(env).apply { aspect = 9f / 16f }
        run(tr, env, 20) { hand(0.5f, 0.5f, 0.12f) }
        val id = tr.tracks[0].id
        run(tr, env, 6) { null }                      // 200 ms of nothing (hold is 340 ms)
        assertEquals(Track.State.COAST, tr.tracks[0].state)
        run(tr, env, 3) { hand(0.5f, 0.5f, 0.12f) }
        assertEquals(id, tr.tracks[0].id)
        assertEquals(1, tr.stats.rescued)
        run(tr, env, 15) { null }                     // 500 ms: dropped
        assertEquals(0, tr.tracks.size)
    }

    @Test
    fun smartZoomZoomsOnFarHandAndStepsGradually() {
        val env = Env(); env.config.numHands = 1
        val tr = Tracker(env).apply { aspect = 9f / 16f }
        val z = SmartZoom()
        var lastS = 1f
        for (k in 0 until 60) {
            env.t += 1.0 / 30; tr.update(listOf(hand(0.4f, 0.4f, 0.03f)), env.t, 1.0 / 30)
            val c = z.update(1.0 / 30, env.t, tr, env.config)
            assertTrue("step too big", lastS - c.s <= 0.0801f); lastS = c.s
        }
        assertTrue("should zoom on a far hand, s=${z.c.s}", z.c.s < 0.6f)
        assertTrue(z.c.x <= 0.4f && z.c.x + z.c.s >= 0.4f)
    }

    private fun frame(mw: Int, mh: Int, f: (Float, Float) -> Int): ByteBuffer {
        val b = ByteBuffer.allocateDirect(mw * mh * 4)
        for (y in 0 until mh) for (x in 0 until mw) { val v = f((x + 0.5f) / mw, (y + 0.5f) / mh); val i = (y * mw + x) * 4; b.put(i, v.toByte()); b.put(i + 1, v.toByte()); b.put(i + 2, v.toByte()); b.put(i + 3, -1) }
        return b
    }

    @Test
    fun exposureBrainBrightensDarkAndDetectsBacklight() {
        val cfg = HandSightConfig()
        val dark = ExposureBrain(cfg)
        val px = frame(64, 36) { _, _ -> 14 }
        repeat(60) { dark.update(Meter.analyze(px, 64, 36, emptyList()), 1.0 / 30, it / 30.0) }
        assertEquals(Scene.LOW_LIGHT, dark.scene)
        assertTrue("EV should be strongly positive, was ${dark.ev}", dark.ev > 2f)
        assertTrue(dark.denoiseNeed > 0.8f)

        val back = ExposureBrain(cfg)
        val handBox = { x: Float, y: Float -> x in 0.4f..0.6f && y in 0.3f..0.8f }
        val px2 = frame(64, 36) { x, y -> if (handBox(x, y)) 25 else 252 }
        val pts = listOf(listOf(Pt(0.5f, 0.5f), Pt(0.45f, 0.6f), Pt(0.55f, 0.4f), Pt(0.5f, 0.7f), Pt(0.48f, 0.35f)))
        repeat(60) { back.update(Meter.analyze(px2, 64, 36, pts), 1.0 / 30, it / 30.0) }
        assertNotNull(back.handY)
        assertEquals(Scene.BACKLIT, back.scene)
        assertTrue("hand-priority EV should lift the hand, was ${back.ev}", back.ev > 1.5f)
        assertTrue(back.handEV > 0.3f)
    }

    @Test
    fun oneEuroSmoothsJitterButFollowsMotion() {
        val f = OneEuro(); var t = 0.0; var maxDev = 0f
        val rnd = java.util.Random(1)
        repeat(120) { t += 1.0 / 30; val v = f.filter(0.5f + (rnd.nextFloat() - 0.5f) * 0.01f, t, 1.5f, 10f); maxDev = maxOf(maxDev, kotlin.math.abs(v - 0.5f)) }
        assertTrue("jitter not reduced: $maxDev", maxDev < 0.004f)
        var v = 0f
        repeat(10) { t += 1.0 / 30; v = f.filter(0.5f + (it + 1) * 0.05f, t, 1.5f, 10f) }
        assertTrue("lags too much: $v", v > 0.85f)
    }
}
