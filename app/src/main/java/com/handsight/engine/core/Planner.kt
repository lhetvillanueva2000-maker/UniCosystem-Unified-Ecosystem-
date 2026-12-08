package com.handsight.engine.core

import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/** Everything the GPU shader needs for one pass (pure data, shared by detector and view passes). */
class ShaderParams {
    @JvmField val crop = Crop()
    @JvmField var mirror = true
    @JvmField var enhance = true
    @JvmField var ev = 0f
    @JvmField val wb = floatArrayOf(1f, 1f, 1f)
    @JvmField var local = 0f
    @JvmField var detail = 1f
    @JvmField var knee = 0f
    @JvmField var shadow = 0f
    @JvmField var sat = 1f
    @JvmField var denoise = 0f
    @JvmField var sharpen = 0f
    @JvmField val hands = FloatArray(8)
    @JvmField var handCount = 0
    @JvmField var handLin = 0f
    @JvmField var handEV = 0f
    @JvmField var bgEV = 0f
    @JvmField var bgDesat = 0f
    /** x position (0..1) left of which the raw image is shown; <=0 = off */
    @JvmField var split = -1f
    /** pre-blur mip level (anti-aliased downscale / denoise for the detector) */
    @JvmField var baseLod = 0f
    /** rows top-down in the output (for glReadPixels) */
    @JvmField var flipY = false
}

/** Detector-input profiles, tuned on a lighting benchmark (backlight, dark, haze, overexposure, far hands). */
class DetectorProfile(val name: String, val ev: Float, val local: Float, val shadow: Float, val denoiseMin: Float, val knee: Float)

val PROFILES = arrayOf(
    DetectorProfile("Balanced", 0f, 0.3f, 0.1f, 0.35f, 0f),
    DetectorProfile("Shadow lift", 0.6f, 0.4f, 0.2f, 0.5f, 0f),
    DetectorProfile("Highlight tame", -0.7f, 0.35f, 0f, 0.35f, 0.7f)
)

/** Smart zoom: gives small/far hands more detector pixels; rate-limited so the model's own tracking never sees jumps. */
class SmartZoom {
    val c = Crop()

    fun force(o: Crop): Crop = c.set(o)

    fun update(dt: Double, t: Double, tracker: Tracker, cfg: HandSightConfig): Crop {
        val tr = tracker.tracks
        val live = tr.filter { it.state == Track.State.LIVE }
        // hand just dropped out: hold the crop briefly so the AI can re-find it where it was
        if (live.isEmpty() && tr.isNotEmpty() && tr.all { t - it.coastSince < 0.2 }) return c
        var tx = 0f; var ty = 0f; var ts = 1f; var urgent = false
        if (cfg.smartZoom && live.isNotEmpty() && live.size == tr.size) {
            var x0 = 1f; var y0 = 1f; var x1 = 0f; var y1 = 0f; var sp = 0f
            for (k in live) {
                val ox = k.vx * 0.08f; val oy = k.vy * 0.08f
                x0 = min(x0, k.bbox[0] + min(0f, ox)); x1 = max(x1, k.bbox[2] + max(0f, ox))
                y0 = min(y0, k.bbox[1] + min(0f, oy)); y1 = max(y1, k.bbox[3] + max(0f, oy))
                sp = max(sp, hypot(k.vx, k.vy))
            }
            var s = M.clamp(max(x1 - x0, y1 - y0) * 2.6f + sp * 0.25f, if (cfg.numHands > 1 && live.size < 2) 0.7f else 0.5f, 1f)
            if (s > 0.82f) s = 1f
            val cx = (x0 + x1) / 2f; val cy = (y0 + y1) / 2f
            ts = s; tx = M.clamp(cx - s / 2f, 0f, 1f - s); ty = M.clamp(cy - s / 2f, 0f, 1f - s)
            val m = 0.06f * c.s
            for (k in live) if (k.bbox[0] < c.x + m || k.bbox[2] > c.x + c.s - m || k.bbox[1] < c.y + m || k.bbox[3] > c.y + c.s - m) urgent = true
        }
        val tc = if (urgent) 0.05 else if (ts > c.s + 0.01f) 0.14 else 0.45
        val k = M.expK(dt, tc)
        val ms = if (urgent) 0.3f else 0.08f; val mp = if (urgent) 0.2f else 0.06f
        c.s += M.clamp((ts - c.s) * k, -ms, ms); c.x += M.clamp((tx - c.x) * k, -mp, mp); c.y += M.clamp((ty - c.y) * k, -mp, mp)
        if (c.s > 0.995f) { c.s = 1f; c.x = 0f; c.y = 0f }
        c.x = M.clamp(c.x, 0f, 1f - c.s); c.y = M.clamp(c.y, 0f, 1f - c.s)
        return c
    }
}

/** Rescue search: when no hand is found, alternate full frames (cycling exposure profiles) with zoomed tiles (far hands). */
class RescueSearch {
    class Plan(val profile: Int, val crop: Crop?)

    @Volatile var active = false; private set
    @Volatile var profile = 0; private set
    private var step = 0
    private val learned = HashMap<Scene, IntArray>()

    private fun best(scene: Scene): Int {
        val a = learned[scene] ?: intArrayOf(1, 0, 0)
        var b = 0; for (i in 1 until a.size) if (a[i] > a[b]) b = i
        return b
    }

    fun plan(t: Double, tracker: Tracker, cfg: HandSightConfig, scene: Scene): Plan {
        if (tracker.liveCount() > 0 || t - tracker.lastLiveT < 0.35 || !cfg.rescueSearch || tracker.tracks.isNotEmpty()) {
            active = false; return Plan(profile, null)
        }
        active = true
        val b = best(scene); val i = step++
        val lost = tracker.lastLost?.takeIf { t - it.t < 3.0 }
        if (i % 2 == 0 || !cfg.smartZoom) {
            val fulls = intArrayOf(b, 1, b, 2)
            return Plan(if (cfg.enhance) fulls[(i shr 1) % 4] else 0, Crop.FULL)
        }
        val tiles = ArrayList<Crop>()
        if (lost != null) tiles.add(Crop(M.clamp(lost.x - 0.3f, 0f, 0.4f), M.clamp(lost.y - 0.3f, 0f, 0.4f), 0.6f))
        tiles.add(Crop(0.2f, 0.2f, 0.6f)); tiles.add(Crop(0f, 0f, 0.55f)); tiles.add(Crop(0.45f, 0f, 0.55f))
        tiles.add(Crop(0f, 0.45f, 0.55f)); tiles.add(Crop(0.45f, 0.45f, 0.55f))
        return Plan(if (cfg.enhance) b else 0, tiles[(i shr 1) % tiles.size])
    }

    fun found(p: Int, scene: Scene) { learned.getOrPut(scene) { intArrayOf(1, 0, 0) }[p] += 1; profile = p }
}

object ParamBuilder {
    private fun log2(v: Float) = (ln(v.toDouble()) / ln(2.0)).toFloat()

    /** Pre-blur level matched to how many pixels the hand has in the detector image. */
    fun trackLod(tracker: Tracker, crop: Crop, bw: Int, bh: Int): Float {
        var px = Float.MAX_VALUE
        for (k in tracker.tracks) px = min(px, max((k.bbox[2] - k.bbox[0]) * bw, (k.bbox[3] - k.bbox[1]) * bh) / crop.s)
        return if (px == Float.MAX_VALUE) 1f else M.clamp(log2(px / 150f), 0f, 1.3f)
    }

    fun detector(out: ShaderParams, b: ExposureBrain, cfg: HandSightConfig, prof: DetectorProfile, crop: Crop, mirror: Boolean,
                 searching: Boolean, hands: FloatArray, handCount: Int, lod: Float): ShaderParams {
        out.crop.set(crop); out.mirror = mirror; out.enhance = cfg.enhance
        out.ev = b.ev + prof.ev + (if (searching) 0.3f else 0f)
        b.wb.copyInto(out.wb)
        out.local = prof.local; out.detail = 1f; out.knee = max(b.knee, prof.knee); out.shadow = prof.shadow; out.sat = 1f
        out.denoise = max(b.denoiseNeed, prof.denoiseMin); out.sharpen = 0f
        hands.copyInto(out.hands); out.handCount = handCount; out.handLin = 0f; out.handEV = 0f
        out.bgEV = -min(0.6f, cfg.backgroundTame * 0.5f * b.bgMul); out.bgDesat = 0f
        out.split = -1f; out.baseLod = if (searching) (if (crop.s < 0.99f) 0.8f else 1.3f) else lod
        out.flipY = true
        return out
    }

    fun view(out: ShaderParams, b: ExposureBrain, cfg: HandSightConfig, mirror: Boolean, hands: FloatArray, handCount: Int): ShaderParams {
        out.crop.set(Crop.FULL); out.mirror = mirror
        out.enhance = cfg.enhance && cfg.viewMode != ViewMode.RAW
        out.ev = b.ev; b.wb.copyInto(out.wb)
        out.local = cfg.localToneMapping * 0.9f; out.detail = 1.08f; out.knee = b.knee
        out.shadow = 0.1f + 0.15f * cfg.localToneMapping; out.sat = 1.06f; out.denoise = b.denoise; out.sharpen = 0.2f
        hands.copyInto(out.hands); out.handCount = handCount; out.handLin = b.handLin; out.handEV = b.handEV
        out.bgEV = -cfg.backgroundTame * b.bgMul; out.bgDesat = 0.35f * cfg.backgroundTame
        out.split = if (cfg.viewMode == ViewMode.SPLIT) 0.5f else -1f
        out.baseLod = 0f; out.flipY = false
        return out
    }

    fun meter(out: ShaderParams, mirror: Boolean): ShaderParams {
        out.crop.set(Crop.FULL); out.mirror = mirror; out.enhance = false
        out.wb[0] = 1f; out.wb[1] = 1f; out.wb[2] = 1f
        out.handCount = 0; out.split = -1f; out.baseLod = 0f; out.flipY = true
        return out
    }
}
