package com.unicosystem.app.feature.voice

import android.content.Context
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.net.Pairing
import com.unicosystem.app.feature.shortcuts.Shortcuts
import com.unicosystem.app.ui.kit.Icon
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** "Hey Uni, ring my tablet": a phrase that runs something on another device. */
class RemoteVoiceCommand(
    val id: String,
    var phrase: String,
    /** Run one of your shortcuts (which can do several things on several devices)… */
    var shortcutId: String = "",
    /** …or a single action on one device. */
    var step: Shortcuts.Step? = null,
    var enabled: Boolean = true,
) {
    fun describe(): String = when {
        shortcutId.isNotEmpty() -> Shortcuts.byId(shortcutId)?.let { "Shortcut: ${it.name}" } ?: "A shortcut that was deleted"
        step != null -> Shortcuts.describe(step!!)
        else -> "Nothing yet"
    }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("phrase", phrase).put("sc", shortcutId).put("on", enabled)
        .also { o -> step?.let { o.put("step", it.toJson()) } }

    companion object {
        fun of(o: JSONObject) = RemoteVoiceCommand(o.optString("id"), o.optString("phrase"), o.optString("sc"),
            o.optJSONObject("step")?.let { Shortcuts.Step.of(it) }, o.optBoolean("on", true))
    }
}

/**
 * Voice commands for your other devices. They use the same wake phrase as voice gestures and the
 * phone's speech recogniser (typed phrases), then run like a shortcut: over UniCosystem's encrypted
 * link, with the other device's own "Allow?" rules.
 */
object RemoteVoice {
    private fun file(ctx: Context) = File(ctx.filesDir, "voice/remote_commands.json")
    private var cache: MutableList<RemoteVoiceCommand>? = null

    @Synchronized
    fun all(ctx: Context): MutableList<RemoteVoiceCommand> {
        cache?.let { return it }
        val list = try {
            val f = file(ctx)
            if (!f.isFile) ArrayList() else JSONArray(f.readText()).let { a -> (0 until a.length()).mapNotNull { runCatching { RemoteVoiceCommand.of(a.getJSONObject(it)) }.getOrNull() }.toMutableList() }
        } catch (t: Throwable) { Diag.err("voice", "remote commands", t); ArrayList() }
        cache = list
        return list
    }

    fun any(ctx: Context): Boolean = all(ctx).any { it.enabled && it.phrase.isNotBlank() && (it.shortcutId.isNotEmpty() || it.step != null) }

    @Synchronized
    fun save(ctx: Context, cmd: RemoteVoiceCommand) {
        val l = all(ctx)
        val i = l.indexOfFirst { it.id == cmd.id }
        if (i >= 0) l[i] = cmd else l.add(cmd)
        persist(ctx)
    }

    @Synchronized
    fun delete(ctx: Context, id: String) { all(ctx).removeAll { it.id == id }; persist(ctx) }

    @Synchronized
    private fun persist(ctx: Context) {
        val a = JSONArray()
        for (c in all(ctx)) a.put(c.toJson())
        val f = file(ctx)
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, "remote_commands.tmp")
        tmp.writeText(a.toString()); tmp.renameTo(f)
    }

    /** Forget the cached list (after a backup is restored). */
    @Synchronized
    fun reload() { cache = null }

    fun newId() = "rv" + java.lang.Long.toString(System.currentTimeMillis(), 36)

    /** Why [phrase] can't be used, or null. */
    fun phraseProblem(ctx: Context, phrase: String, exceptId: String): String? {
        val p = VoiceGestures.normalize(phrase)
        if (p.length < 3) return "Say at least one word (3+ letters)."
        if (p.split(' ').size > 10) return "Keep it short: 10 words at most."
        val wake = VoiceGestures.normalize(VoiceWake.phrase(ctx))
        if (wake.isNotEmpty() && (p == wake || p.startsWith("$wake "))) return "Leave out the wake phrase: you say it first anyway."
        all(ctx).firstOrNull { it.id != exceptId && VoiceGestures.textScore(it.phrase, phrase) > 0.9f }
            ?.let { return "Too close to “${it.phrase}”." }
        VoiceGestures.all(ctx).firstOrNull { it.phrase.isNotBlank() && VoiceGestures.textScore(it.phrase, phrase) > 0.9f }
            ?.let { return "Too close to the voice gesture “${it.phrase}”." }
        return null
    }

    class Match(val cmd: RemoteVoiceCommand, val score: Float)

    fun match(ctx: Context, heard: List<String>): Match? {
        var best: Match? = null
        for (c in all(ctx)) {
            if (!c.enabled || c.phrase.isBlank() || (c.shortcutId.isEmpty() && c.step == null)) continue
            for (h in heard) {
                val s = VoiceGestures.textScore(h, c.phrase)
                if (s >= 0.78f - (VoiceGestures.sensitivity - 1f) * 0.15f && (best == null || s > best.score)) best = Match(c, s)
            }
        }
        return best
    }

    /** Runs the command; [say] gets a short result (shown on the island / as a toast). */
    fun run(ctx: Context, cmd: RemoteVoiceCommand, say: (String) -> Unit) {
        val s = if (cmd.shortcutId.isNotEmpty()) Shortcuts.byId(cmd.shortcutId)
        else cmd.step?.let { Shortcuts.Shortcut("s:${it.action}@${it.target}", cmd.phrase, Icon.MIC, mutableListOf(it)) }
        if (s == null) { say("That command's shortcut was deleted"); return }
        Diag.log("voice", "remote command: ${cmd.phrase}")
        Shortcuts.run(ctx, s) { say(it) }
    }

    /** One-tap ideas made from your paired devices. */
    fun suggestions(ctx: Context): List<RemoteVoiceCommand> {
        val out = ArrayList<RemoteVoiceCommand>()
        for (d in Pairing.list().take(4)) {
            val n = d.name.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim().ifEmpty { "device" }
            out.add(RemoteVoiceCommand(newId() + "a" + out.size, "ring my $n", step = Shortcuts.Step("ring", d.id)))
            out.add(RemoteVoiceCommand(newId() + "b" + out.size, "lock my $n", step = Shortcuts.Step("lock", d.id)))
            out.add(RemoteVoiceCommand(newId() + "c" + out.size, "pause my $n", step = Shortcuts.Step("play_pause", d.id)))
            out.add(RemoteVoiceCommand(newId() + "d" + out.size, "screenshot my $n", step = Shortcuts.Step("screenshot", d.id)))
        }
        return out.filter { s -> all(ctx).none { VoiceGestures.textScore(it.phrase, s.phrase) > 0.9f } }
    }
}
