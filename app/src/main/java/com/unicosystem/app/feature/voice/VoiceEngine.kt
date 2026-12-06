package com.unicosystem.app.feature.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The on-device part of voice gestures: microphone capture with a simple voice-activity
 * detector, MFCC features and dynamic-time-warping template matching. Nothing leaves the phone.
 */
object VoiceFeatures {
    const val RATE = 16000
    private const val N = 512
    private const val HOP = 256
    private const val BANDS = 24
    private const val CEPS = 12
    /** Values per frame: 12 cepstral coefficients and their 12 deltas (how they change). */
    const val DIMS = CEPS * 2

    private val window = FloatArray(N) { (0.54 - 0.46 * cos(2 * PI * it / (N - 1))).toFloat() }
    private val mel: Array<FloatArray> by lazy { buildMel() }
    private val dct: Array<FloatArray> by lazy {
        Array(CEPS) { k -> FloatArray(BANDS) { m -> cos(PI * (k + 1) * (m + 0.5) / BANDS).toFloat() } }
    }

    private fun hz2mel(f: Double) = 2595.0 * log10(1.0 + f / 700.0)
    private fun mel2hz(m: Double) = 700.0 * (10.0.pow(m / 2595.0) - 1.0)

    private fun buildMel(): Array<FloatArray> {
        val bins = N / 2 + 1
        val lo = hz2mel(80.0); val hi = hz2mel(7600.0)
        val pts = DoubleArray(BANDS + 2) { mel2hz(lo + (hi - lo) * it / (BANDS + 1)) * N / RATE }
        return Array(BANDS) { b ->
            FloatArray(bins) { k ->
                val l = pts[b]; val c = pts[b + 1]; val r = pts[b + 2]
                when {
                    k < l || k > r -> 0f
                    k <= c -> ((k - l) / (c - l)).toFloat()
                    else -> ((r - k) / (r - c)).toFloat()
                }
            }
        }
    }

    private fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang).toFloat(); val wi = kotlin.math.sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var cr = 1f; var ci = 0f
                for (k in 0 until len / 2) {
                    val a = i + k; val b = a + len / 2
                    val xr = re[b] * cr - im[b] * ci
                    val xi = re[b] * ci + im[b] * cr
                    re[b] = re[a] - xr; im[b] = im[a] - xi
                    re[a] += xr; im[a] += xi
                    val ncr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr; cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
    }

    /**
     * Feature frames of [pcm]: 12 mean-normalised MFCCs plus their deltas ([DIMS] values a frame).
     * The deltas capture how the sound moves, which separates words that share the same vowels.
     * Silent edges are trimmed first.
     */
    fun mfcc(pcm: ShortArray): Array<FloatArray> {
        val base = cepstra(pcm)
        val n = base.size
        if (n == 0) return emptyArray()
        return Array(n) { f ->
            val o = FloatArray(DIMS)
            System.arraycopy(base[f], 0, o, 0, CEPS)
            for (c in 0 until CEPS) {
                // regression over +-2 frames
                var num = 0f
                for (k in 1..2) num += k * (base[min(n - 1, f + k)][c] - base[max(0, f - k)][c])
                o[CEPS + c] = num / 10f
            }
            o
        }
    }

    private fun cepstra(pcm: ShortArray): Array<FloatArray> {
        val trimmed = trim(pcm)
        if (trimmed.size < N) return emptyArray()
        val frames = 1 + (trimmed.size - N) / HOP
        val re = FloatArray(N); val im = FloatArray(N)
        val out = Array(frames) { FloatArray(CEPS) }
        val bins = N / 2 + 1
        val pow = FloatArray(bins)
        val e = FloatArray(BANDS)
        for (f in 0 until frames) {
            val off = f * HOP
            var prev = if (off > 0) trimmed[off - 1] / 32768f else 0f
            for (i in 0 until N) {
                val s = trimmed[off + i] / 32768f
                re[i] = (s - 0.97f * prev) * window[i]; im[i] = 0f
                prev = s
            }
            fft(re, im)
            for (k in 0 until bins) pow[k] = re[k] * re[k] + im[k] * im[k]
            for (b in 0 until BANDS) {
                var acc = 0f
                val w = mel[b]
                for (k in 0 until bins) if (w[k] != 0f) acc += w[k] * pow[k]
                e[b] = ln(max(acc, 1e-10f))
            }
            for (c in 0 until CEPS) {
                var acc = 0f
                val d = dct[c]
                for (b in 0 until BANDS) acc += d[b] * e[b]
                out[f][c] = acc
            }
        }
        // cepstral mean normalisation: removes the microphone / room colour
        for (c in 0 until CEPS) {
            var m = 0f
            for (f in 0 until frames) m += out[f][c]
            m /= frames
            for (f in 0 until frames) out[f][c] -= m
        }
        return out
    }

    private fun trim(pcm: ShortArray): ShortArray {
        val fr = 320
        val n = pcm.size / fr
        if (n < 3) return pcm
        val rms = FloatArray(n) { i -> var s = 0.0; for (k in 0 until fr) { val v = pcm[i * fr + k].toDouble(); s += v * v }; sqrt(s / fr).toFloat() }
        val peak = rms.maxOrNull() ?: 0f
        val th = max(peak * 0.08f, 120f)
        var a = 0; while (a < n && rms[a] < th) a++
        var b = n - 1; while (b > a && rms[b] < th) b--
        a = max(0, a - 3); b = min(n - 1, b + 3)
        return pcm.copyOfRange(a * fr, min(pcm.size, (b + 1) * fr))
    }

    /** Length-normalised DTW distance between two feature sequences (smaller = more alike). */
    fun dtw(a: Array<FloatArray>, b: Array<FloatArray>): Float {
        if (a.isEmpty() || b.isEmpty()) return Float.MAX_VALUE
        val n = a.size; val m = b.size
        if (a[0].size != b[0].size) return Float.MAX_VALUE // made by an older voice engine
        if (max(n, m) > 3 * min(n, m)) return Float.MAX_VALUE
        val band = max(abs(n - m), max(n, m) / 3) + 2
        val inf = Float.MAX_VALUE / 4
        var prev = FloatArray(m + 1) { inf }; var cur = FloatArray(m + 1) { inf }
        prev[0] = 0f
        for (i in 1..n) {
            cur.fill(inf)
            val center = i.toLong() * m / n
            val lo = max(1, (center - band).toInt()); val hi = min(m, (center + band).toInt())
            for (j in lo..hi) {
                var d = 0f
                val x = a[i - 1]; val y = b[j - 1]
                for (k in x.indices) { val t = x[k] - y[k]; d += t * t }
                d = sqrt(d)
                cur[j] = d + min(prev[j - 1], min(prev[j], cur[j - 1]))
            }
            val t = prev; prev = cur; cur = t
        }
        val r = prev[m]
        return if (r >= inf) Float.MAX_VALUE else r / (n + m)
    }

    private fun abs(x: Int) = if (x < 0) -x else x

    fun encode(f: Array<FloatArray>): String {
        val d = f.firstOrNull()?.size ?: DIMS
        val bb = java.nio.ByteBuffer.allocate(8 + f.size * d * 4)
        bb.putInt(f.size); bb.putInt(d)
        for (r in f) for (v in r) bb.putFloat(v)
        return android.util.Base64.encodeToString(bb.array(), android.util.Base64.NO_WRAP)
    }

    fun decode(s: String): Array<FloatArray> = try {
        val bb = java.nio.ByteBuffer.wrap(android.util.Base64.decode(s, android.util.Base64.NO_WRAP))
        val n = bb.int; val d = bb.int
        Array(n) { FloatArray(d) { bb.float } }
    } catch (_: Throwable) { emptyArray() }
}

/**
 * Microphone capture with an adaptive energy voice-activity detector. Calls [onUtterance] with
 * each spoken phrase (0.3 s .. 4 s) and [onLevel] (0..1) about 50 times a second.
 */
class MicListener(
    private val onUtterance: (ShortArray) -> Unit,
    private val onLevel: (Float) -> Unit = {},
    private val once: Boolean = false
) {
    @Volatile private var running = false
    @Volatile var paused = false
    private var thread: Thread? = null

    val isRunning: Boolean get() = running

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (running) return true
        val minBuf = AudioRecord.getMinBufferSize(VoiceFeatures.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, VoiceFeatures.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(minBuf, 6400))
        } catch (_: Throwable) { return false }
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return false }
        running = true
        thread = Thread({ loop(rec) }, "uni-voice").also { it.isDaemon = true; it.start() }
        return true
    }

    fun stop() { running = false }

    private fun loop(rec: AudioRecord) {
        val fr = 320 // 20 ms
        val buf = ShortArray(fr)
        val pre = ArrayDeque<ShortArray>()
        val speech = ArrayList<ShortArray>()
        var floor = -1f
        var calib = 0
        var inSpeech = false
        var quiet = 0
        try {
            rec.startRecording()
            while (running) {
                var got = 0
                while (got < fr && running) { val r = rec.read(buf, got, fr - got); if (r <= 0) break; got += r }
                if (got < fr) continue
                if (paused) { inSpeech = false; speech.clear(); pre.clear(); onLevel(0f); continue }
                var s = 0.0
                for (v in buf) s += v.toDouble() * v
                val rms = sqrt(s / fr).toFloat()
                onLevel((rms / 4000f).coerceIn(0f, 1f))
                if (floor < 0) floor = rms
                if (calib < 10) { floor = (floor * calib + rms) / (calib + 1); calib++; continue }
                val frame = buf.copyOf()
                if (!inSpeech) {
                    floor = floor * 0.96f + rms * 0.04f
                    pre.addLast(frame); if (pre.size > 10) pre.removeFirst()
                    if (rms > max(floor * 2.8f, 380f)) { inSpeech = true; quiet = 0; speech.clear(); speech.addAll(pre); pre.clear() }
                } else {
                    speech.add(frame)
                    if (rms < max(floor * 1.8f, 240f)) quiet++ else quiet = 0
                    if (quiet >= 22 || speech.size >= 200) {
                        inSpeech = false
                        val voiced = speech.size - quiet
                        if (voiced >= 15) {
                            val all = ShortArray(speech.size * fr)
                            for (i in speech.indices) System.arraycopy(speech[i], 0, all, i * fr, fr)
                            onUtterance(all)
                            if (once) running = false
                        }
                        speech.clear()
                    }
                }
            }
        } catch (_: Throwable) {
        } finally {
            running = false
            try { rec.stop() } catch (_: Throwable) {}
            rec.release()
        }
    }
}
