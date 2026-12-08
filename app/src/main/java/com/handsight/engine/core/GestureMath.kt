package com.handsight.engine.core

import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Per-frame hand shape features. ext = extension 0..1 for [thumb, index, middle, ring, pinky]. */
class HandFeatures {
    @JvmField val ext = FloatArray(5)
    @JvmField var pinch = 0f      // 0..1 (1 = thumb and index touching)
    @JvmField var pinchR = 1f     // thumb–index distance / palm size
    @JvmField var up = 0f         // thumb pointing up (screen space)
    @JvmField var down = 0f
    @JvmField var palm = 0f
    fun copyFrom(o: HandFeatures) { o.ext.copyInto(ext); pinch = o.pinch; pinchR = o.pinchR; up = o.up; down = o.down; palm = o.palm }
}

/**
 * Rotation-invariant gesture math on MediaPipe *world* landmarks (metric, hand-centered),
 * plus screen-space thumb direction for thumbs up/down. Identical to the HTML lab's tuned version.
 */
object GestureMath {
    private const val RAD2DEG = 57.29578f
    // [mcp, pip, dip, tip, ratio-curled, ratio-extended]
    private val FINGERS = arrayOf(
        floatArrayOf(5f, 6f, 7f, 8f, 1.25f, 1.7f), floatArrayOf(9f, 10f, 11f, 12f, 1.25f, 1.75f),
        floatArrayOf(13f, 14f, 15f, 16f, 1.22f, 1.7f), floatArrayOf(17f, 18f, 19f, 20f, 1.18f, 1.58f)
    )

    fun dist3(a: Pt, b: Pt): Float { val dx = a.x - b.x; val dy = a.y - b.y; val dz = a.z - b.z; return sqrt(dx * dx + dy * dy + dz * dz) }

    /** Bend angle at b in degrees (0 = straight). */
    fun bend(a: Pt, b: Pt, c: Pt): Float {
        val ux = b.x - a.x; val uy = b.y - a.y; val uz = b.z - a.z
        val wx = c.x - b.x; val wy = c.y - b.y; val wz = c.z - b.z
        val lu = sqrt(ux * ux + uy * uy + uz * uz); val lw = sqrt(wx * wx + wy * wy + wz * wz)
        val cs = (ux * wx + uy * wy + uz * wz) / (lu * lw + 1e-9f)
        return acos(M.clamp(cs, -1f, 1f)) * RAD2DEG
    }

    /** @param aspect display height / width (to make screen directions isotropic) */
    fun features(w: Array<Pt>, l: Array<Pt>, aspect: Float, out: HandFeatures): HandFeatures {
        val palm = dist3(w[0], w[9]).let { if (it == 0f) 1e-3f else it }
        out.palm = palm
        // thumb
        val tb = bend(w[1], w[2], w[3]) + bend(w[2], w[3], w[4])
        val tuck = min(min(dist3(w[4], w[6]), dist3(w[4], w[10])), min(dist3(w[4], w[9]), dist3(w[4], w[13]))) / palm
        out.ext[0] = M.clamp(0.4f * (1f - M.ramp(tb, 35f, 85f)) + 0.6f * M.ramp(tuck, 0.33f, 0.68f), 0f, 1f)
        for (i in 0 until 4) {
            val f = FINGERS[i]
            val m = f[0].toInt(); val p = f[1].toInt(); val d = f[2].toInt(); val t = f[3].toInt()
            val sum = bend(w[0], w[m], w[p]) + bend(w[m], w[p], w[d]) + bend(w[p], w[d], w[t])
            val base = dist3(w[m], w[0]).let { if (it == 0f) 1e-3f else it }
            val ratio = dist3(w[t], w[0]) / base
            out.ext[i + 1] = M.clamp(0.55f * (1f - M.ramp(sum, 55f, 165f)) + 0.45f * M.ramp(ratio, f[4], f[5]), 0f, 1f)
        }
        out.pinchR = dist3(w[4], w[8]) / palm
        out.pinch = 1f - M.ramp(out.pinchR, 0.22f, 0.42f)
        val dx = l[4].x - l[2].x; val dy = (l[4].y - l[2].y) * aspect
        val dl = hypot(dx, dy).let { if (it == 0f) 1e-6f else it }
        val dirY = dy / dl
        val top = min(min(l[6].y, l[10].y), min(l[14].y, l[18].y))
        val bot = max(max(l[6].y, l[10].y), max(l[14].y, l[18].y))
        out.up = M.ramp(-dirY, 0.45f, 0.8f) * (if (l[4].y < top) 1f else 0.4f)
        out.down = M.ramp(dirY, 0.45f, 0.8f) * (if (l[4].y > bot) 1f else 0.4f)
        return out
    }

    /** Scores per [HandPose] ordinal (index 0 = NONE is left at 0). */
    fun scores(f: HandFeatures, out: FloatArray): FloatArray {
        val eT = f.ext[0]; val eI = f.ext[1]; val eM = f.ext[2]; val eR = f.ext[3]; val eP = f.ext[4]
        val cT = 1 - eT; val cI = 1 - eI; val cM = 1 - eM; val cR = 1 - eR; val cP = 1 - eP
        val curled4 = min(min(cI, cM), min(cR, cP))
        fun mn(vararg v: Float): Float { var r = v[0]; for (x in v) if (x < r) r = x; return r }
        out[HandPose.NONE.ordinal] = 0f
        out[HandPose.OPEN.ordinal] = mn(eI, eM, eR, eP, 0.35f + 0.65f * eT)
        out[HandPose.FOUR.ordinal] = mn(eI, eM, eR, eP, cT)
        out[HandPose.FIST.ordinal] = min(curled4, 1f - 0.85f * eT * max(f.up, f.down))
        out[HandPose.THUMBS_UP.ordinal] = mn(curled4, eT, f.up)
        out[HandPose.THUMBS_DOWN.ordinal] = mn(curled4, eT, f.down)
        out[HandPose.POINT.ordinal] = mn(eI, cM, cR, cP, 1f - 0.6f * eT) * (1f - 0.4f * f.pinch)
        out[HandPose.L_SHAPE.ordinal] = mn(eI, eT, cM, cR, cP)
        out[HandPose.PEACE.ordinal] = mn(eI, eM, cR, cP)
        out[HandPose.THREE.ordinal] = mn(eI, eM, eR, cP)
        out[HandPose.ROCK.ordinal] = mn(eI, eP, cM, cR, cT)
        out[HandPose.ILY.ordinal] = mn(eI, eP, eT, cM, cR)
        out[HandPose.SHAKA.ordinal] = mn(eT, eP, cI, cM, cR)
        out[HandPose.OK.ordinal] = mn(f.pinch, eM, eR, eP)
        out[HandPose.PINCH.ordinal] = f.pinch * 0.92f * (1f - 0.5f * mn(eM, eR, eP))
        return out
    }

    /** Best pose without temporal smoothing (threshold 0.5). */
    fun classify(f: HandFeatures): HandPose {
        val s = scores(f, FloatArray(HandPose.values().size))
        var best = HandPose.NONE; var bv = 0.5f
        for (p in HandPose.values()) if (s[p.ordinal] > bv) { bv = s[p.ordinal]; best = p }
        return best
    }
}
