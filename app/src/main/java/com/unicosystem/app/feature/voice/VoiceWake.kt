package com.unicosystem.app.feature.voice

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.VibrationEffect
import android.os.Vibrator
import com.unicosystem.app.core.Diag
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The wake phrase ("hey uni", "okay phone"...). Voice gestures only run after it: say the wake
 * phrase, hear a short chime, then say the command. With a speech recogniser both can be said in
 * one go ("hey uni scroll down"). This stops the microphone from firing on words you didn't say.
 *
 * It also keeps "words to ignore": recordings of other talk or the TV that should never count as
 * the wake phrase or a command.
 */
object VoiceWake {
    const val MIN_SAMPLES = 3
    const val MAX_SAMPLES = 5
    const val MAX_NEGATIVES = 4
    /** How long after the chime a command is listened for. */
    const val COMMAND_WINDOW_MS = 5000L

    private var wake: VoiceCommand? = null
    private var neg: MutableList<Array<FloatArray>>? = null

    private fun file(ctx: Context) = File(ctx.filesDir, "voice/wake.json")

    @Synchronized
    private fun load(ctx: Context) {
        if (wake != null) return
        var w = VoiceCommand(id = "wake")
        val n = ArrayList<Array<FloatArray>>()
        try {
            val f = file(ctx)
            if (f.exists()) {
                val o = JSONObject(f.readText())
                w = VoiceCommand.fromJson(o.getJSONObject("wake"))
                val a = o.optJSONArray("ignore") ?: JSONArray()
                for (i in 0 until a.length()) VoiceFeatures.decode(a.optString(i)).let { if (it.isNotEmpty() && it[0].size == VoiceFeatures.DIMS) n.add(it) }
            }
        } catch (t: Throwable) { Diag.log("voice", "wake load failed ${t.message}") }
        wake = w; neg = n
    }

    /** A copy of the wake phrase to edit. */
    fun get(ctx: Context): VoiceCommand { load(ctx); return VoiceCommand.fromJson(wake!!.toJson()).also { it.retrain = wake!!.retrain } }

    fun negatives(ctx: Context): List<Array<FloatArray>> { load(ctx); return neg!!.toList() }

    @Synchronized
    fun save(ctx: Context, w: VoiceCommand, negatives: List<Array<FloatArray>>) {
        w.calibrate()
        wake = w; neg = negatives.toMutableList()
        try {
            val o = JSONObject().put("wake", w.toJson())
                .put("ignore", JSONArray().also { a -> negatives.forEach { a.put(VoiceFeatures.encode(it)) } })
            val f = file(ctx); f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, "wake.tmp"); tmp.writeText(o.toString()); tmp.renameTo(f)
        } catch (t: Throwable) { Diag.log("voice", "wake save failed ${t.message}") }
    }

    /** Enough samples to spot it from the microphone (needed for "Keep listening"). */
    fun readyForListening(ctx: Context): Boolean { load(ctx); return wake!!.samples.size >= MIN_SAMPLES && wake!!.threshold > 0f }

    /** It can be recognised one way or another (samples, or its text with the speech recogniser). */
    fun ready(ctx: Context): Boolean {
        load(ctx)
        return readyForListening(ctx) || (wake!!.phrase.isNotBlank() && VoiceGestures.recognizerAvailable(ctx))
    }

    fun phrase(ctx: Context): String { load(ctx); return wake!!.phrase }

    /** True when [feats] (one utterance) is the wake phrase. Uses its own, slightly stricter, limit. */
    fun matches(ctx: Context, feats: Array<FloatArray>): Boolean {
        load(ctx)
        val w = wake!!
        if (w.samples.size < MIN_SAMPLES) return false
        return w.accept(feats, VoiceGestures.sensitivity * 0.95f, neg!!) != null
    }

    /**
     * Looks for the wake phrase in recognised sentences. Returns whether it was found and, for each
     * sentence that has it, the words said after it (the command; may be empty).
     */
    fun splitText(heard: List<String>, wakePhrase: String): Pair<Boolean, List<String>> {
        val p = VoiceGestures.normalize(wakePhrase)
        if (p.isEmpty()) return false to emptyList()
        val pw = p.split(' ').size
        var found = false
        val rest = ArrayList<String>()
        for (h0 in heard) {
            val w = VoiceGestures.normalize(h0).split(' ').filter { it.isNotEmpty() }
            var bestI = -1; var bestS = 0f
            for (i in 0..(w.size - pw).coerceAtLeast(-1)) {
                if (i < 0) break
                val s = VoiceGestures.textScore(w.subList(i, i + pw).joinToString(" "), p)
                if (s > bestS) { bestS = s; bestI = i }
                if (i > 2) break // the wake phrase comes first (allow a word or two before it)
            }
            if (bestI >= 0 && bestS >= 0.75f) {
                found = true
                rest.add(w.drop(bestI + pw).joinToString(" "))
            }
        }
        return found to rest
    }

    /** The short "I'm listening" chime and buzz after the wake phrase. */
    fun chime(ctx: Context) {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_SYSTEM, 70)
            tg.startTone(ToneGenerator.TONE_PROP_ACK, 140)
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ try { tg.release() } catch (_: Throwable) {} }, 400)
        } catch (_: Throwable) {}
        try {
            val v = ctx.getSystemService(Vibrator::class.java)
            v?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
        } catch (_: Throwable) {}
    }
}
