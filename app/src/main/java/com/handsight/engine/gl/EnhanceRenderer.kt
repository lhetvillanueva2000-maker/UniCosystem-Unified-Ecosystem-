package com.handsight.engine.gl

import android.opengl.GLES30
import com.handsight.engine.core.ShaderParams
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow

/**
 * GPU enhancement engine (OpenGL ES 3.0). One shader, three passes over the same mipmapped camera texture:
 *  - meter pass    : tiny raw frame → pixel-pack buffer + fence (read a frame later, never stalls)
 *  - detector pass : AI profile + smart-zoom crop + pre-blur → FBO → glReadPixels (rows top-down) → MediaPipe
 *  - view pass     : natural enhanced look, background tamed → window surface
 * The fragment shader is the same one benchmarked in the HTML lab.
 */
class EnhanceRenderer {
    private var prog = 0
    private var vao = 0
    private val u = HashMap<String, Int>()
    private var tex = 0
    var frameW = 0; private set
    var frameH = 0; private set
    private var mipLod = 0f
    // meter
    private var mFbo = 0; private var mTex = 0; private var mPbo = 0; private var fence = 0L
    var meterW = 0; private set
    var meterH = 0; private set
    private var meterBuf: ByteBuffer = ByteBuffer.allocateDirect(4)
    val meterPending get() = fence != 0L
    // detector
    private var dFbo = 0; private var dTex = 0
    var detW = 0; private set
    var detH = 0; private set

    fun init() {
        val vs = compile(GLES30.GL_VERTEX_SHADER, VS)
        val fs = compile(GLES30.GL_FRAGMENT_SHADER, FS)
        prog = GLES30.glCreateProgram()
        GLES30.glAttachShader(prog, vs); GLES30.glAttachShader(prog, fs)
        GLES30.glLinkProgram(prog)
        val ok = IntArray(1); GLES30.glGetProgramiv(prog, GLES30.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw IllegalStateException("link: " + GLES30.glGetProgramInfoLog(prog))
        GLES30.glDeleteShader(vs); GLES30.glDeleteShader(fs)
        GLES30.glUseProgram(prog)
        for (name in UNIFORMS) u[name] = GLES30.glGetUniformLocation(prog, name)
        val a = IntArray(1); GLES30.glGenVertexArrays(1, a, 0); vao = a[0]
        GLES30.glBindVertexArray(vao)
        GLES30.glUniform1i(u.getValue("uTex"), 0)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST); GLES30.glDisable(GLES30.GL_BLEND)
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src); GLES30.glCompileShader(s)
        val ok = IntArray(1); GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) { val log = GLES30.glGetShaderInfoLog(s); GLES30.glDeleteShader(s); throw IllegalStateException("shader: $log") }
        return s
    }

    /** (Re)allocate the camera texture with a full mip chain. */
    fun ensureFrame(w: Int, h: Int) {
        if (tex != 0 && w == frameW && h == frameH) return
        if (tex != 0) GLES30.glDeleteTextures(1, intArrayOf(tex), 0)
        frameW = w; frameH = h
        val levels = floor(ln(max(w, h).toDouble()) / ln(2.0)).toInt() + 1
        val t = IntArray(1); GLES30.glGenTextures(1, t, 0); tex = t[0]
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, levels, GLES30.GL_RGBA8, w, h)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        mipLod = max(0f, (ln(max(w, h) / 28.0) / ln(2.0)).toFloat())
        val mw = max(8, Math.round(w * 64f / max(w, h))); val mh = max(8, Math.round(h * 64f / max(w, h)))
        ensureMeter(mw, mh)
    }

    /** Upload one RGBA camera frame (rows top-down) and rebuild mipmaps. */
    fun upload(buf: ByteBuffer, rowStride: Int, w: Int, h: Int) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        val rowPx = rowStride / 4
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, if (rowPx != w) rowPx else 0)
        buf.rewind()
        GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, 0)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
    }

    private fun ensureMeter(mw: Int, mh: Int) {
        if (mFbo != 0 && mw == meterW && mh == meterH) return
        releaseMeter()
        meterW = mw; meterH = mh
        meterBuf = ByteBuffer.allocateDirect(mw * mh * 4).order(ByteOrder.nativeOrder())
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0); mTex = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mTex)
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, mw, mh)
        GLES30.glGenFramebuffers(1, ids, 0); mFbo = ids[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, mFbo)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, mTex, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glGenBuffers(1, ids, 0); mPbo = ids[0]
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, mPbo)
        GLES30.glBufferData(GLES30.GL_PIXEL_PACK_BUFFER, mw * mh * 4, null, GLES30.GL_STREAM_READ)
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
    }

    private fun releaseMeter() {
        if (fence != 0L) { GLES30.glDeleteSync(fence); fence = 0L }
        if (mFbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(mFbo), 0)
        if (mTex != 0) GLES30.glDeleteTextures(1, intArrayOf(mTex), 0)
        if (mPbo != 0) GLES30.glDeleteBuffers(1, intArrayOf(mPbo), 0)
        mFbo = 0; mTex = 0; mPbo = 0
    }

    /** Draw the tiny raw meter frame and start an async read-back. */
    fun meterKick(p: ShaderParams) {
        draw(p, mFbo, meterW, meterH)
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, mPbo)
        GLES30.glReadPixels(0, 0, meterW, meterH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, 0)
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        fence = GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
        GLES30.glFlush()
    }

    /** @return the meter pixels (RGBA, rows top-down) once the GPU has finished, else null. Never blocks. */
    fun meterPoll(): ByteBuffer? {
        if (fence == 0L) return null
        val r = GLES30.glClientWaitSync(fence, 0, 0L)
        if (r == GLES30.GL_TIMEOUT_EXPIRED) return null
        GLES30.glDeleteSync(fence); fence = 0L
        if (r == GLES30.GL_WAIT_FAILED) return null
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, mPbo)
        val mapped = GLES30.glMapBufferRange(GLES30.GL_PIXEL_PACK_BUFFER, 0, meterW * meterH * 4, GLES30.GL_MAP_READ_BIT) as? ByteBuffer
        if (mapped != null) { meterBuf.clear(); meterBuf.put(mapped); meterBuf.rewind() }
        GLES30.glUnmapBuffer(GLES30.GL_PIXEL_PACK_BUFFER)
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
        return if (mapped != null) meterBuf else null
    }

    private fun ensureDetector(w: Int, h: Int) {
        if (dFbo != 0 && w == detW && h == detH) return
        if (dFbo != 0) { GLES30.glDeleteFramebuffers(1, intArrayOf(dFbo), 0); GLES30.glDeleteTextures(1, intArrayOf(dTex), 0) }
        detW = w; detH = h
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0); dTex = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, dTex)
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, w, h)
        GLES30.glGenFramebuffers(1, ids, 0); dFbo = ids[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, dFbo)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, dTex, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
    }

    /** Render the detector input and read it back into [out] (RGBA, rows top-down, w*h*4 bytes). */
    fun renderDetector(p: ShaderParams, w: Int, h: Int, out: ByteBuffer) {
        ensureDetector(w, h)
        draw(p, dFbo, w, h)
        GLES30.glPixelStorei(GLES30.GL_PACK_ALIGNMENT, 4)
        out.clear()
        GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, out)
        out.rewind()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    /** Render the enhanced view into the current window surface. */
    fun renderView(p: ShaderParams, surfaceW: Int, surfaceH: Int) {
        draw(p, 0, surfaceW, surfaceH)
    }

    private fun draw(p: ShaderParams, fbo: Int, w: Int, h: Int) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glViewport(0, 0, w, h)
        GLES30.glUseProgram(prog)
        GLES30.glBindVertexArray(vao)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        f2("uTexel", 1f / frameW, 1f / frameH)
        f4("uCrop", p.crop.x, p.crop.y, p.crop.s, p.crop.s)
        f1("uMirror", if (p.mirror) 1f else 0f)
        f1("uEnhance", if (p.enhance) 1f else 0f)
        f1("uEV", p.ev)
        GLES30.glUniform3f(u.getValue("uWB"), p.wb[0], p.wb[1], p.wb[2])
        f1("uLocal", p.local); f1("uDetail", p.detail); f1("uLod", mipLod); f1("uKnee", p.knee)
        f1("uShadow", p.shadow); f1("uSat", p.sat); f1("uDenoise", p.denoise); f1("uSharpen", p.sharpen)
        f1("uHandN", p.handCount.toFloat())
        val h0 = p.hands
        if (p.handCount > 0) f4("uHandA", h0[0], h0[1], max(h0[2], 1e-3f), max(h0[3], 1e-3f)) else f4("uHandA", 0f, 0f, 1f, 1f)
        if (p.handCount > 1) f4("uHandB", h0[4], h0[5], max(h0[6], 1e-3f), max(h0[7], 1e-3f)) else f4("uHandB", 0f, 0f, 1f, 1f)
        f1("uBgEV", p.bgEV); f1("uBgDesat", p.bgDesat)
        f1("uSplit", if (p.split > 0f) p.split else -1f)
        f1("uTargetLog", TARGET_LOG)
        f1("uBaseLod", p.baseLod)
        f1("uHandLin", p.handLin); f1("uHandEV", p.handEV)
        f1("uFlipY", if (p.flipY) 1f else 0f)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
    }

    private fun f1(n: String, a: Float) = GLES30.glUniform1f(u.getValue(n), a)
    private fun f2(n: String, a: Float, b: Float) = GLES30.glUniform2f(u.getValue(n), a, b)
    private fun f4(n: String, a: Float, b: Float, c: Float, d: Float) = GLES30.glUniform4f(u.getValue(n), a, b, c, d)

    fun release() {
        releaseMeter()
        if (dFbo != 0) { GLES30.glDeleteFramebuffers(1, intArrayOf(dFbo), 0); GLES30.glDeleteTextures(1, intArrayOf(dTex), 0) }
        if (tex != 0) GLES30.glDeleteTextures(1, intArrayOf(tex), 0)
        if (vao != 0) GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0)
        if (prog != 0) GLES30.glDeleteProgram(prog)
        dFbo = 0; dTex = 0; tex = 0; vao = 0; prog = 0; frameW = 0; frameH = 0
    }

    companion object {
        private val TARGET_LOG = (ln(0.5.pow(2.2)) / ln(2.0)).toFloat()
        private val UNIFORMS = listOf(
            "uTex", "uTexel", "uCrop", "uMirror", "uEnhance", "uEV", "uLocal", "uDetail", "uLod", "uKnee", "uShadow", "uSat",
            "uDenoise", "uSharpen", "uHandN", "uBgEV", "uBgDesat", "uSplit", "uTargetLog", "uBaseLod", "uHandLin", "uHandEV",
            "uWB", "uHandA", "uHandB", "uFlipY"
        )

        const val VS = """#version 300 es
const vec2 P[3] = vec2[3](vec2(-1.0,-1.0), vec2(3.0,-1.0), vec2(-1.0,3.0));
out vec2 vUV;
void main(){ vec2 p = P[gl_VertexID]; vUV = p * 0.5 + 0.5; gl_Position = vec4(p, 0.0, 1.0); }
"""

        const val FS = """#version 300 es
precision highp float;
in vec2 vUV;
out vec4 outColor;
uniform sampler2D uTex;
uniform vec2 uTexel;
uniform vec4 uCrop;
uniform float uMirror, uEnhance, uEV, uLocal, uDetail, uLod, uKnee, uShadow, uSat, uDenoise, uSharpen;
uniform float uHandN, uBgEV, uBgDesat, uSplit, uTargetLog, uBaseLod, uHandLin, uHandEV, uFlipY;
uniform vec3 uWB;
uniform vec4 uHandA, uHandB;
const vec3 LUM = vec3(0.2126, 0.7152, 0.0722);
const vec2 OFF[8] = vec2[8](vec2(1.0,0.0), vec2(-1.0,0.0), vec2(0.0,1.0), vec2(0.0,-1.0),
                            vec2(0.7,0.7), vec2(-0.7,0.7), vec2(0.7,-0.7), vec2(-0.7,-0.7));
float luma(vec3 c){ return dot(c, LUM); }
vec3 toLin(vec3 c){ return pow(max(c, vec3(0.0)), vec3(2.2)); }
vec3 toGam(vec3 c){ return pow(max(c, vec3(0.0)), vec3(1.0/2.2)); }
float handMask(vec2 d){
  float m = 0.0;
  if (uHandN > 0.5) { vec2 q = (d - uHandA.xy) / uHandA.zw; m = max(m, 1.0 - smoothstep(0.7, 1.35, length(q))); }
  if (uHandN > 1.5) { vec2 q = (d - uHandB.xy) / uHandB.zw; m = max(m, 1.0 - smoothstep(0.7, 1.35, length(q))); }
  return m;
}
void main(){
  vec2 img = vec2(vUV.x, uFlipY > 0.5 ? vUV.y : 1.0 - vUV.y);
  vec2 d = uCrop.xy + img * uCrop.zw;
  vec2 s = vec2(mix(d.x, 1.0 - d.x, uMirror), d.y);
  vec3 c0 = texture(uTex, s).rgb;
  if (uEnhance > 0.5 && uBaseLod > 0.01) c0 = mix(c0, textureLod(uTex, s, uBaseLod).rgb, clamp(uBaseLod, 0.0, 1.0));
  if (uEnhance < 0.5 || (uSplit > 0.0 && d.x < uSplit)) {
    vec3 c = c0;
    if (uSplit > 0.0 && abs(d.x - uSplit) < 0.002) c = vec3(1.0);
    outColor = vec4(c, 1.0); return;
  }
  vec3 c = c0;
  if (uDenoise > 0.01) {
    vec2 r = uTexel * (1.0 + 1.5 * uDenoise);
    float k = mix(420.0, 90.0, uDenoise);
    vec3 acc = c; float ws = 1.0;
    for (int i = 0; i < 8; i++) {
      vec3 n = texture(uTex, s + OFF[i] * r).rgb;
      vec3 dd = n - c; float w = exp(-dot(dd, dd) * k);
      acc += n * w; ws += w;
    }
    c = mix(c, acc / ws, uDenoise);
  }
  vec3 lin = toLin(c) * uWB;
  float L = max(luma(lin), 1e-4);
  float skin = uHandLin > 0.0 ? 1.0 - smoothstep(uHandLin * 2.5, uHandLin * 7.0, L) : 1.0;
  float hm = handMask(d);
  float hs = hm * skin;
  float bg = uHandN > 0.5 ? 1.0 - hs : 0.0;
  float ev = uEV + bg * uBgEV + hs * uHandEV;
  float B1 = luma(toLin(textureLod(uTex, s, uLod).rgb) * uWB);
  float B2 = luma(toLin(textureLod(uTex, s, uLod + 1.5).rgb) * uWB);
  float B = max(mix(B1, B2, 0.4), 1e-4);
  float logL = log2(L) + ev;
  float logB = log2(B) + ev;
  float logBc = mix(logB, uTargetLog, uLocal);
  float logOut = clamp(logBc + (logL - logB) * uDetail, -14.0, 4.0);
  float Lo = exp2(logOut);
  float kn = mix(0.92, 0.42, uKnee);
  float Lc = Lo <= kn ? Lo : kn + (1.0 - kn) * (1.0 - exp(-(Lo - kn) / (1.0 - kn)));
  lin *= Lc / L;
  float m = max(max(lin.r, lin.g), lin.b);
  if (m > 1.0) lin = mix(vec3(Lc), lin, clamp((1.0 - Lc) / max(m - Lc, 1e-4), 0.0, 1.0));
  vec3 g = toGam(lin);
  g += uShadow * g * (1.0 - g) * (1.0 - g) * 1.6;
  if (uSharpen > 0.0) {
    float det = luma(c0) - luma(textureLod(uTex, s, 1.3).rgb);
    g += uSharpen * det * (0.55 + 0.45 * hs);
  }
  float y = luma(g);
  g = mix(vec3(y), g, uSat * (1.0 - bg * uBgDesat));
  outColor = vec4(clamp(g, 0.0, 1.0), 1.0);
}
"""
    }
}
