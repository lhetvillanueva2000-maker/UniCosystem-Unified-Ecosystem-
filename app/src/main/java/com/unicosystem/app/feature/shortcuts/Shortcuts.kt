package com.unicosystem.app.feature.shortcuts

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.media.AudioManager
import android.widget.Toast
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.Pairing
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.feature.island.IslandController
import com.unicosystem.app.feature.remote.Remote
import com.unicosystem.app.service.EcosystemService
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.Icons
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Shortcuts: one tap that does something on one or more of your devices.
 *
 * A shortcut is a list of steps ("ring the tablet", "wait 5 s", "pause music everywhere"…), run in
 * order, optionally several times. A few are built in (one "Ring" per paired device, send the
 * clipboard, lock the others, play/pause everywhere); you can make as many of your own as you like.
 * Every shortcut can be put on a quick-panel tile, in Device controls, on a home-screen widget or
 * as a home-screen icon.
 */
object Shortcuts {
    const val HERE = "here"
    const val ALL = "all"

    /** What an action needs besides a device. */
    enum class Arg { NONE, TEXT, URL, APP, SECONDS, PERCENT, RINGER }

    /**
     * One thing a step can do. [feature]/[action] go over the command bus (on another device, or on
     * this one through [Remote.runLocal]); [args] builds its arguments from the step's value.
     */
    class Action(
        val id: String, val title: String, val icon: Icon, val group: String,
        val feature: String, val action: String,
        val arg: Arg = Arg.NONE, val argHint: String = "",
        val onlyRemote: Boolean = false, val noTarget: Boolean = false,
        val args: (String) -> JSONObject = { JSONObject() }
    )

    val ACTIONS: List<Action> = listOf(
        Action("ring", "Ring loudly", Icon.SPEAKER, "Find", "find", "ring", args = { JSONObject().put("flash", true) }),
        Action("ring_stop", "Stop ringing", Icon.CLOSE, "Find", "find", "stop"),
        Action("lock", "Lock the screen", Icon.LOCK, "Screen", "lock", "lock"),
        Action("wake", "Turn the screen on", Icon.BRIGHTNESS, "Screen", "wake", "wake"),
        Action("brightness", "Set brightness", Icon.BRIGHTNESS, "Screen", "toggles", "brightness", Arg.PERCENT, "Brightness",
            args = { v -> JSONObject().put("value", (v.toIntOrNull() ?: 50).coerceIn(1, 100) / 100.0) }),
        Action("screenshot", "Take a screenshot (sent here)", Icon.SCREENSHOT, "Screen", "remote_screenshot", "shot", onlyRemote = true),
        Action("play_pause", "Play / pause", Icon.PLAY, "Media", "media_remote", "play_pause"),
        Action("next", "Next track", Icon.NEXT, "Media", "media_remote", "next"),
        Action("prev", "Previous track", Icon.PREV, "Media", "media_remote", "prev"),
        Action("vol_up", "Volume up", Icon.VOLUME, "Media", "media_remote", "vol_up"),
        Action("vol_down", "Volume down", Icon.VOLUME, "Media", "media_remote", "vol_down"),
        Action("volume", "Set media volume", Icon.VOLUME, "Media", "toggles", "volume", Arg.PERCENT, "Volume",
            args = { v -> JSONObject().put("stream", "music").put("value", ((v.toIntOrNull() ?: 50).coerceIn(0, 100) * 15 / 100)) }),
        Action("torch_on", "Flashlight on", Icon.FLASHLIGHT, "Switches", "toggles", "torch", args = { JSONObject().put("on", true) }),
        Action("torch_off", "Flashlight off", Icon.FLASHLIGHT, "Switches", "toggles", "torch", args = { JSONObject().put("on", false) }),
        Action("dnd_on", "Do not disturb on", Icon.MOON, "Switches", "toggles", "dnd", args = { JSONObject().put("on", true) }),
        Action("dnd_off", "Do not disturb off", Icon.MOON, "Switches", "toggles", "dnd", args = { JSONObject().put("on", false) }),
        Action("ringer", "Sound mode", Icon.BELL, "Switches", "toggles", "ringer", Arg.RINGER, "Sound mode",
            args = { v -> JSONObject().put("mode", when (v) { "silent" -> AudioManager.RINGER_MODE_SILENT; "vibrate" -> AudioManager.RINGER_MODE_VIBRATE; else -> AudioManager.RINGER_MODE_NORMAL }) }),
        Action("wifi_on", "Wi-Fi on (Shizuku)", Icon.WIFI, "Switches", "toggles", "wifi", args = { JSONObject().put("on", true) }),
        Action("wifi_off", "Wi-Fi off (Shizuku)", Icon.WIFI, "Switches", "toggles", "wifi", args = { JSONObject().put("on", false) }),
        Action("bt_on", "Bluetooth on (Shizuku)", Icon.BLUETOOTH, "Switches", "toggles", "bt", args = { JSONObject().put("on", true) }),
        Action("bt_off", "Bluetooth off (Shizuku)", Icon.BLUETOOTH, "Switches", "toggles", "bt", args = { JSONObject().put("on", false) }),
        Action("open_link", "Open a link", Icon.LINK, "Open", "open_link", "open", Arg.URL, "https://…",
            args = { v -> JSONObject().put("url", normalizeUrl(v)) }),
        Action("open_app", "Open an app", Icon.APPS, "Open", "apps", "launch", Arg.APP, "App",
            args = { v -> JSONObject().put("pkg", v.substringBefore('|')) }),
        Action("type", "Type text", Icon.KEYBOARD, "Open", "remote_keyboard", "type", Arg.TEXT, "Text to type",
            args = { v -> JSONObject().put("text", v) }),
        Action("timer", "Start a timer", Icon.TIMER, "Open", "timer", "start", Arg.SECONDS, "Minutes",
            args = { v -> JSONObject().put("seconds", ((v.toIntOrNull() ?: 5).coerceIn(1, 600)) * 60L).put("label", "Timer") }),
        Action("clip_send", "Send this clipboard", Icon.CLIPBOARD, "Clipboard", "clip_history", "put", onlyRemote = true),
        Action("wait", "Wait", Icon.HISTORY, "Timing", "", "", Arg.SECONDS, "Seconds", noTarget = true)
    )

    fun action(id: String): Action? = ACTIONS.firstOrNull { it.id == id }

    fun normalizeUrl(v: String): String {
        val t = v.trim()
        return if (t.startsWith("http://", true) || t.startsWith("https://", true)) t else "https://$t"
    }

    class Step(val action: String, val target: String, val value: String = "") {
        fun toJson(): JSONObject = JSONObject().put("a", action).put("t", target).put("v", value)
        companion object { fun of(o: JSONObject) = Step(o.optString("a"), o.optString("t", HERE), o.optString("v")) }
    }

    class Shortcut(
        val id: String,
        var name: String,
        var icon: Icon,
        val steps: MutableList<Step>,
        var repeat: Int = 1,
        var gapSec: Int = 0,
        val builtIn: Boolean = false
    ) {
        fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("icon", icon.name).put("repeat", repeat).put("gap", gapSec)
            .put("steps", JSONArray().apply { for (s in steps) put(s.toJson()) })

        /** "Ring loudly on Tablet, then …" */
        fun summary(): String {
            if (steps.isEmpty()) return "No steps yet"
            val parts = steps.take(3).map { describe(it) }
            val more = if (steps.size > 3) " + ${steps.size - 3} more" else ""
            val rep = if (repeat > 1) " · ×$repeat" else ""
            return parts.joinToString(", then ") + more + rep
        }

        companion object {
            fun of(o: JSONObject): Shortcut {
                val icon = try { Icon.valueOf(o.optString("icon", "BOLT")) } catch (_: Throwable) { Icon.BOLT }
                val arr = o.optJSONArray("steps") ?: JSONArray()
                val steps = (0 until arr.length()).map { Step.of(arr.getJSONObject(it)) }.toMutableList()
                return Shortcut(o.optString("id"), o.optString("name", "Shortcut"), icon, steps, o.optInt("repeat", 1).coerceIn(1, 50), o.optInt("gap", 0).coerceIn(0, 600))
            }
        }
    }

    val listeners = CopyOnWriteArrayList<() -> Unit>()
    private fun changed() { for (l in listeners) try { l() } catch (_: Throwable) {} }

    fun targetName(t: String): String = when (t) {
        HERE -> "this device"
        ALL -> "all linked devices"
        else -> Hub.link(t)?.peerName ?: Pairing.list().firstOrNull { it.id == t }?.name ?: "a removed device"
    }

    fun describe(s: Step): String {
        val a = action(s.action) ?: return "Unknown step"
        val what = when (a.arg) {
            Arg.NONE -> a.title
            Arg.SECONDS -> if (a.id == "wait") "Wait ${s.value.ifEmpty { "1" }} s" else "${a.title} (${s.value.ifEmpty { "5" }} min)"
            Arg.PERCENT -> "${a.title} to ${s.value.ifEmpty { "50" }}%"
            Arg.RINGER -> "${a.title}: ${s.value.ifEmpty { "normal" }}"
            Arg.APP -> "Open ${s.value.substringAfter('|', s.value).ifEmpty { "an app" }}"
            Arg.URL -> "Open ${s.value.removePrefix("https://").take(30)}"
            Arg.TEXT -> "Type \"${s.value.take(20)}\""
        }
        return if (a.noTarget) what else "$what on ${targetName(s.target)}"
    }

    // ---- storage ------------------------------------------------------------------------------

    fun custom(): List<Shortcut> = try {
        val arr = JSONArray(Prefs.str("shortcuts_json", "[]"))
        (0 until arr.length()).map { Shortcut.of(arr.getJSONObject(it)) }
    } catch (_: Throwable) { emptyList() }

    /** Built-in shortcuts, made from your paired devices. */
    fun builtIns(): List<Shortcut> {
        val out = ArrayList<Shortcut>()
        for (d in Pairing.list().sortedBy { it.name.lowercase() }) out.add(Shortcut("b:ring:${d.id}", "Ring ${d.name}", Icon.SPEAKER, mutableListOf(Step("ring", d.id)), builtIn = true))
        out.add(Shortcut("b:clip", "Send clipboard", Icon.CLIPBOARD, mutableListOf(Step("clip_send", ALL)), builtIn = true))
        out.add(Shortcut("b:lock", "Lock my other devices", Icon.LOCK, mutableListOf(Step("lock", ALL)), builtIn = true))
        out.add(Shortcut("b:pp", "Play / pause everywhere", Icon.PLAY, mutableListOf(Step("play_pause", HERE), Step("play_pause", ALL)), builtIn = true))
        out.add(Shortcut("b:quiet", "Quiet everything", Icon.MOON, mutableListOf(Step("dnd_on", HERE), Step("dnd_on", ALL)), builtIn = true))
        return out
    }

    fun all(): List<Shortcut> = custom() + builtIns()

    fun byId(id: String): Shortcut? = all().firstOrNull { it.id == id }

    fun save(s: Shortcut) {
        val list = custom().toMutableList()
        val i = list.indexOfFirst { it.id == s.id }
        if (i >= 0) list[i] = s else list.add(s)
        store(list)
    }

    fun delete(id: String) { store(custom().filter { it.id != id }) }

    fun move(id: String, by: Int) {
        val list = custom().toMutableList()
        val i = list.indexOfFirst { it.id == id }
        val j = i + by
        if (i < 0 || j !in list.indices) return
        val t = list[i]; list[i] = list[j]; list[j] = t
        store(list)
    }

    private fun store(list: List<Shortcut>) {
        Prefs.set("shortcuts_json", JSONArray().apply { for (s in list) put(s.toJson()) }.toString())
        changed()
    }

    fun newId(): String = "c:" + java.lang.Long.toString(System.currentTimeMillis(), 36) + (100..999).random()

    // ---- running ------------------------------------------------------------------------------

    @Volatile var runningId: String? = null
        private set

    /**
     * Runs [s]. [done] gets one line for a toast (null = show it on the island / as a toast here).
     * Starts UniCosystem's connection first when it isn't running (from a tile or a widget) and
     * waits a few seconds for your devices to link.
     */
    fun run(ctx: Context, s: Shortcut, done: ((String) -> Unit)? = null) {
        val c = ctx.applicationContext
        val report: (String) -> Unit = done ?: { m ->
            if (IslandController.isStarted) IslandController.eco(s.name, m)
            else Toast.makeText(c, "${s.name}: $m", Toast.LENGTH_SHORT).show()
        }
        if (s.steps.isEmpty()) { report("Add a step first"); return }
        WidgetItems.bump(s.id)
        val needsPeers = s.steps.any { it.target != HERE && action(it.action)?.noTarget != true }
        if (!EcosystemService.running) try { EcosystemService.start(c) } catch (_: Throwable) {}
        runningId = s.id
        changed()
        val until = System.currentTimeMillis() + 8000
        fun begin() {
            if (!Remote.ready() || (needsPeers && !targetsLinked(s) && System.currentTimeMillis() < until)) {
                if (System.currentTimeMillis() < until) { Ui.postDelayed(400) { begin() }; return }
                if (!Remote.ready()) { finish(s, report, "UniCosystem isn't running. Open it once"); return }
            }
            val errors = ArrayList<String>()
            var ok = 0
            val total = s.steps.size * s.repeat.coerceAtLeast(1)
            fun step(n: Int) {
                if (n >= total) {
                    finish(s, report, when {
                        errors.isEmpty() -> if (s.repeat > 1) "Done ×${s.repeat}" else "Done"
                        ok == 0 -> errors.first()
                        else -> "Done, but: ${errors.first()}"
                    })
                    return
                }
                val st = s.steps[n % s.steps.size]
                val gap = if (n > 0 && n % s.steps.size == 0) s.gapSec * 1000L else 0L
                Ui.postDelayed(gap) {
                    runStep(c, st) { errs ->
                        if (errs.isEmpty()) ok++ else errors.addAll(errs)
                        step(n + 1)
                    }
                }
            }
            step(0)
        }
        begin()
    }

    private fun finish(s: Shortcut, report: (String) -> Unit, msg: String) {
        if (runningId == s.id) runningId = null
        changed()
        report(msg)
        Widgets.flash(s.id, msg)
    }

    fun run(ctx: Context, id: String, done: ((String) -> Unit)? = null) {
        val s = byId(id)
        if (s == null) { (done ?: { m -> Toast.makeText(ctx.applicationContext, m, Toast.LENGTH_SHORT).show() })("That shortcut was deleted"); return }
        run(ctx, s, done)
    }

    private fun targetsLinked(s: Shortcut): Boolean = s.steps.all { st ->
        val a = action(st.action)
        a == null || a.noTarget || st.target == HERE || (st.target == ALL && Hub.peers().isNotEmpty()) || Hub.link(st.target) != null
    }

    /** Runs one step; [done] gets the problems (empty = it worked everywhere). */
    private fun runStep(c: Context, st: Step, done: (List<String>) -> Unit) {
        val a = action(st.action) ?: run { done(listOf("A step is no longer available")); return }
        if (a.id == "wait") { Ui.postDelayed(((st.value.toIntOrNull() ?: 1).coerceIn(0, 600)) * 1000L) { done(emptyList()) }; return }
        val args = a.args(st.value)
        if (a.id == "clip_send") {
            val text = currentClip(c)
            if (text.isNullOrEmpty()) { done(listOf("The clipboard is empty (or Android hid it from UniCosystem)")); return }
            args.put("text", text)
        }
        val targets: List<PeerLink?> = when (st.target) {
            HERE -> listOf(null)
            ALL -> Hub.peers()
            else -> listOf(Hub.link(st.target) ?: run { done(listOf("${targetName(st.target)} isn't linked right now")); return })
        }
        if (targets.isEmpty()) { done(listOf("No device is linked right now")); return }
        val errors = ArrayList<String>()
        var left = targets.size
        val one: (Remote.Result, String) -> Unit = { r, who ->
            if (!r.ok) errors.add(r.message.ifEmpty { "$who couldn't do it" })
            left--
            if (left == 0) done(errors)
        }
        for (t in targets) {
            if (t == null) {
                if (a.onlyRemote) { one(Remote.Result(Remote.UNAVAILABLE, "${a.title} only works on another device"), "This device"); continue }
                Remote.runLocal(a.feature, a.action, args) { r -> one(r, "This device") }
            } else Remote.request(t, a.feature, a.action, args, 20_000) { r -> one(r, t.peerName) }
        }
    }

    private fun currentClip(c: Context): String? = try {
        val cm = c.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(c)?.toString()
    } catch (_: Throwable) { null } ?: com.unicosystem.app.feature.clipboard.ClipHistory.all().maxByOrNull { it.time }?.text

    // ---- pictures for tiles, controls and widgets ---------------------------------------------

    /** [icon] drawn as a bitmap (white strokes on transparent), [px] square. */
    fun bitmap(icon: Icon, px: Int, color: Int = 0xFFFFFFFF.toInt()): Bitmap {
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val p: Paint = Icons.paint(color, px / 13f)
        Icons.draw(Canvas(b), icon, px / 2f, px / 2f, px * 0.78f, p)
        return b
    }
}
