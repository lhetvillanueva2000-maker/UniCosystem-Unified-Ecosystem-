package com.unicosystem.app.feature.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.MotionEvent
import android.widget.Toast
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.shizuku.Priv
import com.unicosystem.app.service.UniAccessibilityService
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * One voice gesture: a trigger phrase (text and/or recorded samples) and a touch movement
 * that was drawn in the editor. [path] holds x, y (0..1 of the screen) and t (ms) triples.
 */
class VoiceCommand(
    var id: String = "v" + System.currentTimeMillis().toString(36),
    var phrase: String = "",
    var enabled: Boolean = true,
    var speed: Float = 1f,
    var path: FloatArray = FloatArray(0),
    val samples: MutableList<Array<FloatArray>> = ArrayList(),
    var threshold: Float = 0f
) {
    /** Samples recorded by the older voice engine were dropped: record them again. */
    var retrain = false

    val durationMs: Long get() = if (path.size >= 3) path[path.size - 1].toLong() else 0L
    val isTap: Boolean get() = path.size == 3 || (path.size >= 3 && spanOf() < 0.015f)

    private fun spanOf(): Float {
        var minX = 1f; var maxX = 0f; var minY = 1f; var maxY = 0f
        var i = 0
        while (i + 2 < path.size) { minX = min(minX, path[i]); maxX = max(maxX, path[i]); minY = min(minY, path[i + 1]); maxY = max(maxY, path[i + 1]); i += 3 }
        return max(maxX - minX, maxY - minY)
    }

    /**
     * Re-computes how far a new utterance may be from the samples and still count. Each sample is
     * compared with its nearest other sample (that is how a new utterance is judged too), and the
     * limit sits just above those genuine distances, so it is much stricter than v2's.
     */
    fun calibrate() {
        if (samples.size < 2) { threshold = 0f; return }
        val nn = ArrayList<Float>()
        for (i in samples.indices) {
            var best = Float.MAX_VALUE
            for (j in samples.indices) if (j != i) best = min(best, VoiceFeatures.dtw(samples[i], samples[j]))
            if (best < Float.MAX_VALUE) nn.add(best)
        }
        threshold = if (nn.isEmpty()) 0f else max(nn.average().toFloat() * 1.3f, nn.max() * 1.05f)
    }

    /** Typical length of the samples in frames. */
    fun medianFrames(): Int = if (samples.isEmpty()) 0 else samples.map { it.size }.sorted()[samples.size / 2]

    /**
     * The distance of [feats] to the closest sample if it counts as this phrase, else null. It must
     * be about as long as the samples, within the limit of the closest sample and (with 3+ samples)
     * close to a second one too, and closer to these samples than to any of the [negatives]
     * ("words to ignore").
     */
    fun accept(feats: Array<FloatArray>, sens: Float, negatives: List<Array<FloatArray>> = emptyList()): Float? {
        if (feats.isEmpty() || samples.size < 2 || threshold <= 0f) return null
        val med = medianFrames()
        if (med > 0) {
            val ratio = feats.size.toFloat() / med
            if (ratio < 0.6f || ratio > 1.7f) return null
        }
        val ds = samples.map { VoiceFeatures.dtw(feats, it) }.sorted()
        val limit = threshold * sens
        if (ds[0] > limit) return null
        if (samples.size >= 3 && ds[1] > limit * 1.25f) return null
        for (n in negatives) if (VoiceFeatures.dtw(feats, n) < ds[0]) return null
        return ds[0]
    }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("phrase", phrase).put("on", enabled).put("speed", speed.toDouble()).put("thr", threshold.toDouble())
        .put("path", JSONArray().also { a -> path.forEach { a.put(it.toDouble()) } })
        .put("samples", JSONArray().also { a -> samples.forEach { a.put(VoiceFeatures.encode(it)) } })

    companion object {
        fun fromJson(o: JSONObject): VoiceCommand {
            val p = o.optJSONArray("path") ?: JSONArray()
            val s = o.optJSONArray("samples") ?: JSONArray()
            val c = VoiceCommand(o.optString("id"), o.optString("phrase"), o.optBoolean("on", true), o.optDouble("speed", 1.0).toFloat(),
                FloatArray(p.length()) { p.optDouble(it).toFloat() }, ArrayList(), o.optDouble("thr", 0.0).toFloat())
            for (i in 0 until s.length()) {
                val f = VoiceFeatures.decode(s.optString(i))
                if (f.isEmpty()) continue
                if (f[0].size == VoiceFeatures.DIMS) c.samples.add(f) else c.retrain = true
            }
            if (c.retrain) c.calibrate()
            return c
        }
    }
}

object VoiceGestures {
    class Match(val cmd: VoiceCommand, val score: Float, val how: String)

    private var cache: MutableList<VoiceCommand>? = null

    private fun file(ctx: Context) = File(ctx.filesDir, "voice/commands.json")

    @Synchronized
    fun all(ctx: Context): MutableList<VoiceCommand> {
        cache?.let { return it }
        val out = ArrayList<VoiceCommand>()
        try {
            val f = file(ctx)
            if (f.exists()) { val a = JSONArray(f.readText()); for (i in 0 until a.length()) out.add(VoiceCommand.fromJson(a.getJSONObject(i))) }
        } catch (t: Throwable) { Diag.log("voice", "load failed ${t.message}") }
        cache = out
        return out
    }

    @Synchronized
    fun save(ctx: Context, cmd: VoiceCommand) {
        val list = all(ctx)
        val i = list.indexOfFirst { it.id == cmd.id }
        if (i >= 0) list[i] = cmd else list.add(cmd)
        persist(ctx)
    }

    @Synchronized
    fun delete(ctx: Context, id: String) { all(ctx).removeAll { it.id == id }; persist(ctx) }

    @Synchronized
    fun persist(ctx: Context) {
        try {
            val a = JSONArray(); all(ctx).forEach { a.put(it.toJson()) }
            val f = file(ctx); f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, "commands.tmp"); tmp.writeText(a.toString()); tmp.renameTo(f)
        } catch (t: Throwable) { Diag.log("voice", "save failed ${t.message}") }
    }

    /** 0.7 (strict) .. 1.4 (lenient). */
    var sensitivity: Float
        get() = Prefs.float("voice_sens", 1f)
        set(v) = Prefs.set("voice_sens", v)

    fun recognizerAvailable(ctx: Context): Boolean = try { SpeechRecognizer.isRecognitionAvailable(ctx) } catch (_: Throwable) { false }

    fun onDeviceAvailable(ctx: Context): Boolean =
        Build.VERSION.SDK_INT >= 31 && try { SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx) } catch (_: Throwable) { false }

    // ---- matching --------------------------------------------------------------------------

    fun normalize(s: String): String = s.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim()

    private fun lev(a: String, b: String): Int {
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]; d[0] = i
            for (j in 1..b.length) {
                val t = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = t
            }
        }
        return d[b.length]
    }

    /** 0..1 similarity of a recognised sentence to a trigger phrase. */
    fun textScore(heard: String, phrase: String): Float {
        val h = normalize(heard); val p = normalize(phrase)
        if (h.isEmpty() || p.isEmpty()) return 0f
        if (h == p || " $h ".contains(" $p ")) return 1f
        val whole = 1f - lev(h, p).toFloat() / max(h.length, p.length)
        // best window of the same number of words (the phrase said inside a longer sentence)
        val hw = h.split(' '); val pw = p.split(' ').size
        var best = whole
        if (hw.size > pw) for (i in 0..hw.size - pw) {
            val w = hw.subList(i, i + pw).joinToString(" ")
            best = max(best, 1f - lev(w, p).toFloat() / max(w.length, p.length))
        }
        return best
    }

    fun matchText(ctx: Context, heard: List<String>): Match? {
        var best: Match? = null
        for (c in all(ctx)) {
            if (!c.enabled || c.phrase.isBlank() || c.path.isEmpty()) continue
            for (h in heard) {
                val s = textScore(h, c.phrase)
                if (s >= 0.78f - (sensitivity - 1f) * 0.15f && (best == null || s > best.score)) best = Match(c, s, "heard \"$h\"")
            }
        }
        return best
    }

    fun matchAudio(ctx: Context, feats: Array<FloatArray>): Match? =
        matchAudio(all(ctx), feats, sensitivity, VoiceWake.negatives(ctx))

    /** Picks the voice gesture [feats] sounds like, or null when none (or two at once) fits. */
    fun matchAudio(cmds: List<VoiceCommand>, feats: Array<FloatArray>, sens: Float, negatives: List<Array<FloatArray>>): Match? {
        if (feats.isEmpty()) return null
        val scored = ArrayList<Pair<VoiceCommand, Float>>()
        for (c in cmds) {
            if (!c.enabled || c.samples.size < 2 || c.threshold <= 0f || c.path.isEmpty()) continue
            var d = Float.MAX_VALUE
            for (s in c.samples) d = min(d, VoiceFeatures.dtw(feats, s))
            scored.add(c to d)
        }
        if (scored.isEmpty()) return null
        scored.sortBy { it.second }
        val c = scored[0].first
        val d = c.accept(feats, sens, negatives) ?: return null
        if (scored.size > 1 && scored[1].second < d * 1.1f) return null // too close to call
        val limit = c.threshold * sens
        return Match(c, (1f - d / (limit * 1.6f)).coerceIn(0f, 1f), "sounded like your samples")
    }

    // ---- playing a movement -------------------------------------------------------------

    fun canPlay(): Boolean = UniAccessibilityService.available || Priv.isReady

    /** Plays [cmd]'s movement on the real screen. Returns false if no way to touch is on. */
    fun play(ctx: Context, cmd: VoiceCommand): Boolean {
        val p = cmd.path
        if (p.size < 3) return false
        val a11y = UniAccessibilityService.instance
        val size = a11y?.screenSize() ?: run {
            val wm = ctx.getSystemService(android.view.WindowManager::class.java)
            val b = wm.maximumWindowMetrics.bounds; intArrayOf(b.width(), b.height())
        }
        val w = size[0].toFloat(); val h = size[1].toFloat()
        val dur = (max(cmd.durationMs, 60L) / cmd.speed.coerceIn(0.25f, 4f)).toLong().coerceIn(40L, 10_000L)
        val pts = ArrayList<FloatArray>()
        var i = 0
        while (i + 2 < p.size) { pts.add(floatArrayOf(p[i] * w, p[i + 1] * h, p[i + 2])); i += 3 }
        if (a11y != null) {
            val ok = a11y.stroke(pts.map { floatArrayOf(it[0], it[1]) }, if (cmd.isTap) 50L else dur, maxMs = 10_000L)
            if (ok) return true
        }
        if (!Priv.isReady) return false
        // Shizuku: replay with the real timing
        Thread {
            val down = SystemClock.uptimeMillis()
            val scale = dur.toFloat() / max(1f, pts.last()[2])
            val ids = intArrayOf(0)
            Priv.touch(MotionEvent.ACTION_DOWN, ids, floatArrayOf(pts[0][0]), floatArrayOf(pts[0][1]), down)
            for (k in 1 until pts.size) {
                val due = down + (pts[k][2] * scale).toLong()
                val wait = due - SystemClock.uptimeMillis()
                if (wait > 0) Thread.sleep(wait)
                Priv.touch(MotionEvent.ACTION_MOVE, ids, floatArrayOf(pts[k][0]), floatArrayOf(pts[k][1]), down)
            }
            if (cmd.isTap) Thread.sleep(40)
            val l = pts.last()
            Priv.touch(MotionEvent.ACTION_UP, ids, floatArrayOf(l[0]), floatArrayOf(l[1]), down)
        }.start()
        return true
    }

    // ---- listening -----------------------------------------------------------------------

    /** Listen for one phrase (from an air gesture, the notification or a button) and play it. */
    fun listenOnce(ctx: Context) {
        com.unicosystem.app.feature.shortcuts.WidgetItems.bump("a:voice")
        if (all(ctx).none { it.enabled } && !RemoteVoice.any(ctx)) { toast(ctx, "No voice commands yet: make one in Tools → Voice gestures or Settings → Voice commands"); return }
        if (!VoiceWake.ready(ctx)) { toast(ctx, "Set up your wake phrase first: Tools → Voice gestures"); return }
        VoiceService.once(ctx)
    }

    fun toast(ctx: Context, s: String) = Ui.post { Toast.makeText(ctx.applicationContext, s, Toast.LENGTH_SHORT).show() }

    /**
     * Runs the phone's speech recogniser once (on-device when the phone has it). [done] gets the
     * candidate sentences, or an empty list and a reason. Must be called on the main thread.
     */
    fun recognize(ctx: Context, onReady: () -> Unit = {}, onLevel: (Float) -> Unit = {}, done: (List<String>, String?) -> Unit): SpeechRecognizer? {
        if (!recognizerAvailable(ctx)) { done(emptyList(), "No speech recogniser on this device"); return null }
        val sr = try {
            if (onDeviceAvailable(ctx)) SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx) else SpeechRecognizer.createSpeechRecognizer(ctx)
        } catch (t: Throwable) { done(emptyList(), "Recogniser failed to start"); return null }
        var finished = false
        fun finish(list: List<String>, why: String?) {
            if (finished) return
            finished = true
            Ui.post { try { sr.destroy() } catch (_: Throwable) {} }
            done(list, why)
        }
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { onReady() }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) { onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f)) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) {
                finish(emptyList(), when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Didn't catch that"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "The recogniser needs the internet on this phone"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Allow the microphone"
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "The recogniser is busy"
                    else -> "Recogniser error $error"
                })
            }
            override fun onResults(results: Bundle?) {
                val l = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: arrayListOf()
                finish(l, if (l.isEmpty()) "Didn't catch that" else null)
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
        try { sr.startListening(i) } catch (t: Throwable) { finish(emptyList(), "Recogniser failed to start") }
        Ui.main.postDelayed({ if (!finished) { try { sr.stopListening() } catch (_: Throwable) {} } }, 7000)
        Ui.main.postDelayed({ finish(emptyList(), "Didn't catch that") }, 10_000)
        return sr
    }
}
