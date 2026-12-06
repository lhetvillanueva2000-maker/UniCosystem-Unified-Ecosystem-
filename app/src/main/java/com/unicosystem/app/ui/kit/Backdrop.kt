package com.unicosystem.app.ui.kit

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.view.View
import com.unicosystem.app.core.Diag

/**
 * Real "see-through" glass: records the live content behind a view into a RenderNode and blurs it
 * on the GPU (Android 12+). Liquid mode adds a refraction lens at the rim (Android 13+, AGSL).
 */
class Backdrop(private val host: View) {
    var source: View? = null
    private var node: RenderNode? = null
    private val hostLoc = IntArray(2)
    private val srcLoc = IntArray(2)
    private var lens: RuntimeShader? = null
    private var lensFailed = false
    private var lastKey = ""
    private var effect: RenderEffect? = null

    val supported: Boolean get() = Build.VERSION.SDK_INT >= 31

    private fun lensShader(): RuntimeShader? {
        if (Build.VERSION.SDK_INT < 33 || lensFailed) return null
        if (lens == null) {
            try { lens = RuntimeShader(LENS_AGSL) } catch (t: Throwable) { lensFailed = true; Diag.err("backdrop", "lens shader", t) }
        }
        return lens
    }

    /**
     * Draws the blurred backdrop clipped to [clip]. Returns false when unsupported so the caller
     * can fall back to a plain translucent fill.
     */
    private var broken = false

    fun draw(c: Canvas, w: Int, h: Int, clip: Path, blurPx: Float, liquid: Boolean, cornerPx: Float, refractPx: Float): Boolean {
        if (broken) return false
        return try {
            drawInner(c, w, h, clip, blurPx, liquid, cornerPx, refractPx)
        } catch (t: Throwable) {
            broken = true
            Diag.err("backdrop", "disabled after error", t)
            false
        }
    }

    private fun drawInner(c: Canvas, w: Int, h: Int, clip: Path, blurPx: Float, liquid: Boolean, cornerPx: Float, refractPx: Float): Boolean {
        val src = source ?: return false
        if (Build.VERSION.SDK_INT < 31 || !c.isHardwareAccelerated || w <= 0 || h <= 0) return false
        val pad = (blurPx * 2f).toInt() + 2
        val rn = node ?: RenderNode("uni-backdrop").also { node = it }
        val nw = w + pad * 2
        val nh = h + pad * 2
        rn.setPosition(0, 0, nw, nh)

        val key = "$nw x$nh x$blurPx x$liquid x$cornerPx x$refractPx"
        if (key != lastKey || effect == null) {
            lastKey = key
            var e = RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
            if (liquid && Build.VERSION.SDK_INT >= 33) {
                val s = lensShader()
                if (s != null) {
                    s.setFloatUniform("size", w.toFloat(), h.toFloat())
                    s.setFloatUniform("origin", pad.toFloat(), pad.toFloat())
                    s.setFloatUniform("nodeSize", nw.toFloat(), nh.toFloat())
                    s.setFloatUniform("radius", cornerPx)
                    s.setFloatUniform("strength", refractPx)
                    s.setFloatUniform("lift", 0.015f)
                    e = RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(s, "content"), e)
                }
            }
            effect = e
        }
        rn.setRenderEffect(effect)

        host.getLocationInWindow(hostLoc)
        src.getLocationInWindow(srcLoc)
        val rc = rn.beginRecording()
        try {
            rc.translate((srcLoc[0] - hostLoc[0] + pad).toFloat(), (srcLoc[1] - hostLoc[1] + pad).toFloat())
            src.draw(rc)
        } finally {
            rn.endRecording()
        }
        c.save()
        c.clipPath(clip)
        c.translate(-pad.toFloat(), -pad.toFloat())
        c.drawRenderNode(rn)
        c.restore()
        return true
    }

    companion object {
        /** Validated offline with Skia's SkSL compiler. */
        const val LENS_AGSL = """
uniform shader content;
uniform float2 size;
uniform float2 origin;
uniform float2 nodeSize;
uniform float radius;
uniform float strength;
uniform float lift;

float sdRR(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + float2(r, r);
    return min(max(q.x, q.y), 0.0) + length(max(q, float2(0.0, 0.0))) - r;
}

float2 cl(float2 v) {
    return clamp(v, float2(0.5, 0.5), nodeSize - float2(0.5, 0.5));
}

half4 main(float2 fc) {
    float2 c = size * 0.5;
    float2 p = fc - origin - c;
    float d = sdRR(p, c, radius);
    float depth = clamp(-d / (radius * 0.85), 0.0, 1.0);
    float bend = pow(1.0 - depth, 2.4);
    float2 gx = float2(1.0, 0.0);
    float2 gy = float2(0.0, 1.0);
    float2 n = float2(
        sdRR(p + gx, c, radius) - sdRR(p - gx, c, radius),
        sdRR(p + gy, c, radius) - sdRR(p - gy, c, radius));
    float nl = length(n);
    n = nl > 0.0001 ? n / nl : float2(0.0, 0.0);
    float2 off = -n * bend * strength;
    half4 col;
    col.r = content.eval(cl(fc + off * 1.10)).r;
    col.g = content.eval(cl(fc + off)).g;
    col.b = content.eval(cl(fc + off * 0.90)).b;
    col.a = 1.0;
    float rim = 1.0 - smoothstep(0.0, 2.2, -d);
    float light = 0.5 + 0.5 * dot(n, normalize(float2(-0.7, -1.0)));
    float spec = rim * (0.20 + 0.55 * light);
    float inner = bend * 0.10;
    col.rgb = col.rgb + half3(spec + inner + lift);
    return col;
}
"""
    }
}
