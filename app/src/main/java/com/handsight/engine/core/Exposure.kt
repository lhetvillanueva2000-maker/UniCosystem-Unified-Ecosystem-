package com.handsight.engine.core

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

class MeterStats(
    val mean: Float, val cmean: Float, val cmeanNoHi: Float,
    val p02: Float, val p50: Float, val p98: Float,
    val clip: Float, val dark: Float, val edge: Float,
    val rgb: FloatArray,
    /** median skin luma over the hand sample points, or null if no hand */
    val handY: Float?
)

/** Statistics from a tiny RGBA frame (rows top-down, display space). */
object Meter {
    private val hist = IntArray(64)

    @Synchronized
    fun analyze(px: ByteBuffer, mw: Int, mh: Int, handPts: List<List<Pt>>): MeterStats {
        hist.fill(0)
        var hsum = 0.0; var hw = 0.0; var sum = 0.0; var csum = 0.0; var cw = 0.0
        var clip = 0; var dark = 0; var rs = 0.0; var gs = 0.0; var bs = 0.0; var ws = 0; var edge = 0.0; var edgeN = 0
        val n = mw * mh
        for (row in 0 until mh) {
            val dy = (row + 0.5f) / mh - 0.5f
            for (col in 0 until mw) {
                val i = (row * mw + col) * 4
                val r = (px.get(i).toInt() and 255) / 255f
                val g = (px.get(i + 1).toInt() and 255) / 255f
                val b = (px.get(i + 2).toInt() and 255) / 255f
                val y = 0.2126f * r + 0.7152f * g + 0.0722f * b
                hist[minOf(63, (y * 64).toInt())]++
                sum += y
                val dx = (col + 0.5f) / mw - 0.5f
                val w = 1.0 + 2.5 * exp(-(dx * dx + dy * dy) / 0.06)
                csum += minOf(y, 0.9f) * w; cw += w
                if (y < 0.85f) { hsum += y * w; hw += w }
                if (y > 0.96f) clip++
                if (y < 0.04f) dark++
                if (y > 0.06f && y < 0.94f) { rs += r; gs += g; bs += b; ws++ }
                if (abs(dx) > 0.38f || abs(dy) > 0.38f) { edge += y; edgeN++ }
            }
        }
        fun pct(q: Float): Float {
            var acc = 0; val tgt = q * n
            for (i in 0 until 64) { acc += hist[i]; if (acc >= tgt) return (i + 0.5f) / 64f }
            return 1f
        }
        fun lumAt(x: Float, y: Float): Float {
            val c0 = floor(x * mw).toInt().coerceIn(0, mw - 1); val r0 = floor(y * mh).toInt().coerceIn(0, mh - 1)
            var s = 0f; var k = 0
            for (oy in -1..1) for (ox in -1..1) {
                val cc = c0 + ox; val rr = r0 + oy
                if (cc < 0 || cc >= mw || rr < 0 || rr >= mh) continue
                val i = (rr * mw + cc) * 4
                s += (0.2126f * (px.get(i).toInt() and 255) + 0.7152f * (px.get(i + 1).toInt() and 255) + 0.0722f * (px.get(i + 2).toInt() and 255)) / 255f; k++
            }
            return if (k > 0) s / k else 0f
        }
        var hs = 0f; var hn = 0
        for (pts in handPts) {
            if (pts.isEmpty()) continue
            val v = pts.map { lumAt(it.x, it.y) }.sorted()
            hs += v[v.size / 2]; hn++
        }
        val cmean = (csum / cw).toFloat()
        return MeterStats(
            mean = (sum / n).toFloat(), cmean = cmean,
            cmeanNoHi = if (hw > cw * 0.3) (hsum / hw).toFloat() else cmean,
            p02 = pct(0.02f), p50 = pct(0.5f), p98 = pct(0.98f),
            clip = clip.toFloat() / n, dark = dark.toFloat() / n,
            edge = if (edgeN > 0) (edge / edgeN).toFloat() else (sum / n).toFloat(),
            rgb = if (ws > 0) floatArrayOf((rs / ws).toFloat(), (gs / ws).toFloat(), (bs / ws).toFloat()) else floatArrayOf(1f, 1f, 1f),
            handY = if (hn > 0) hs / hn else null
        )
    }
}

/**
 * Exposure brain: software EV, white balance, denoise, scene class, residual hand boost,
 * and the error signal for the camera's hardware exposure.
 */
class ExposureBrain(private val cfg: HandSightConfig) {
    @Volatile var evNeed = 0f; private set
    @Volatile var evNeedS = 0f; private set
    @Volatile var ev = 0f; private set
    val wb = floatArrayOf(1f, 1f, 1f)
    @Volatile var denoise = 0f; private set
    @Volatile var denoiseNeed = 0f; private set
    @Volatile var knee = 0.5f; private set
    @Volatile var bgMul = 0.9f; private set
    @Volatile var handLin = 0f; private set
    @Volatile var handEV = 0f; private set
    @Volatile var scene = Scene.BALANCED; private set
    @Volatile var stats: MeterStats? = null; private set
    @Volatile var handY: Float? = null; private set
    private var sceneCand = Scene.BALANCED
    private var sceneSince = 0.0

    private fun log2(v: Float) = (ln(v.toDouble()) / ln(2.0)).toFloat()

    fun update(st: MeterStats, dt: Double, t: Double) {
        stats = st
        val hp = if (cfg.handPriority && st.handY != null) st.handY else null
        handY = st.handY
        val meterY = if (hp != null) hp * 0.85f + st.cmean * 0.15f else st.cmeanNoHi
        val tLin = 0.5f.pow(2.2f)
        val mLin = M.clamp(meterY, 0.004f, 1f).pow(2.2f)
        evNeed = M.clamp(log2(tLin / mLin), -3f, 4f)
        evNeedS += (evNeed - evNeedS) * M.expK(dt, 0.22)
        var tgt = if (cfg.enhance) M.clamp(evNeedS * cfg.exposureStrength, -1.6f, 2.6f) else 0f
        if (hp == null) tgt = max(tgt, -0.4f)   // no hand yet: never darken much (skin is usually darker than the scene)
        if (abs(tgt - ev) > 0.05f) ev += (tgt - ev) * M.expK(dt, 0.28)
        // gray-world white balance (partial, smoothed)
        val r = st.rgb[0]; val g = st.rgb[1]; val b = st.rgb[2]
        val gm = ((r + g + b) / 3f).let { if (it == 0f) 1f else it }
        val tw = if (cfg.enhance) floatArrayOf(
            M.clamp(sqrt(gm / max(r, 1e-3f)), 0.82f, 1.22f), M.clamp(sqrt(gm / max(g, 1e-3f)), 0.9f, 1.1f), M.clamp(sqrt(gm / max(b, 1e-3f)), 0.82f, 1.22f)
        ) else floatArrayOf(1f, 1f, 1f)
        val kw = M.expK(dt, 0.9)
        for (i in 0..2) wb[i] += (tw[i] - wb[i]) * kw
        // scene classification with 0.5 s hysteresis
        val hy = st.handY
        val stops = if (hy != null) 2.2f * log2(max(st.mean, 0.01f) / max(hy, 0.01f)) else 0f
        val sc = when {
            st.mean < 0.15f && st.p98 < 0.6f -> Scene.LOW_LIGHT
            hy != null && (stops > 2f || (st.clip > 0.08f && hy < 0.35f)) -> Scene.BACKLIT
            hy == null && st.clip > 0.12f && st.cmeanNoHi < st.mean - 0.2f -> Scene.BACKLIT
            st.mean > 0.8f || st.clip > 0.3f || (hy != null && hy > 0.88f) -> Scene.TOO_BRIGHT
            st.p98 - st.p02 > 0.88f -> Scene.HIGH_CONTRAST
            else -> Scene.BALANCED
        }
        if (sc != sceneCand) { sceneCand = sc; sceneSince = t } else if (sc != scene && t - sceneSince > 0.5) scene = sc
        // residual boost for the hand itself (view only) when the global EV can't reach it, e.g. strong backlight
        if (hp != null && cfg.enhance) {
            val hl = M.clamp(hp, 0.004f, 1f).pow(2.2f)
            handLin += (hl - handLin) * M.expK(dt, 0.2)
            val want = M.clamp(log2(tLin / max(handLin * 2f.pow(ev), 1e-4f)) * 0.8f, 0f, 2.5f)
            handEV += (want - handEV) * M.expK(dt, 0.3)
        } else { handEV += (0f - handEV) * M.expK(dt, 0.3); if (handEV < 0.01f) handLin = 0f }
        denoiseNeed = if (cfg.enhance) M.clamp((ev - 0.35f) / 1.6f + (if (st.mean < 0.1f) 0.3f else 0f), 0f, 1f) else 0f
        denoise = if (cfg.denoiseView) M.clamp(max(denoiseNeed, (handEV - 0.3f) / 1.5f), 0f, 1f) else 0f
        knee = M.clamp(0.45f + st.clip * 3f, 0.4f, 1f)
        bgMul = when (scene) { Scene.BACKLIT -> 1.4f; Scene.TOO_BRIGHT, Scene.HIGH_CONTRAST -> 1.15f; else -> 0.9f }
    }
}
