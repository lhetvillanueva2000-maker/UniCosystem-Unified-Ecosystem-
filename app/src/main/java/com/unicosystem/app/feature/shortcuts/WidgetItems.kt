package com.unicosystem.app.feature.shortcuts

import android.content.Context
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.Pairing
import com.unicosystem.app.ui.kit.Icon

/**
 * Everything the shortcut widget can show: your shortcuts, UniCosystem's own actions ("a:…"), and
 * any single action on one device ("s:action@device"). Smart mode fills it with what you use most;
 * Manual mode shows the ones you picked (Settings → Widget).
 */
object WidgetItems {
    const val MAX = 8

    class Item(val id: String, val name: String, val icon: Icon, val sub: String, val group: String, val opensApp: String? = null)

    /** UniCosystem's own actions. [opensApp] = a page of the app opens instead of running in the background. */
    private val appActions = listOf(
        Item("a:grab", "Grab & send", Icon.HAND, "What's playing, or a screenshot", "UniCosystem"),
        Item("a:voice", "Voice command", Icon.MIC, "Listen once for a voice command", "UniCosystem"),
        Item("a:handoff", "Continue here", Icon.EXPAND, "Open what you were doing on another device", "UniCosystem"),
        Item("a:devices", "My devices", Icon.DEVICES, "Open the device list", "UniCosystem", opensApp = "devices"),
        Item("a:shortcuts", "Shortcuts", Icon.BOLT, "Open your shortcuts", "UniCosystem", opensApp = "shortcuts"),
    )

    private fun single(actionId: String, target: String): Item? {
        val a = Shortcuts.action(actionId) ?: return null
        if (a.noTarget || a.arg != Shortcuts.Arg.NONE) return null
        if (target != Shortcuts.ALL && target != Shortcuts.HERE && Pairing.list().none { it.id == target }) return null
        if (a.onlyRemote && target == Shortcuts.HERE) return null
        val where = Shortcuts.targetName(target)
        return Item("s:${a.id}@$target", "${a.title.substringBefore(" (")} · ${shortName(where)}", a.icon, "${a.title} on $where", where)
    }

    private fun shortName(n: String) = if (n == "all linked devices") "all" else n.split(' ').first().take(12)

    fun resolve(id: String): Item? = when {
        id.startsWith("a:") -> appActions.firstOrNull { it.id == id }
        id.startsWith("s:") -> single(id.substring(2).substringBefore('@'), id.substringAfter('@', ""))
        else -> Shortcuts.byId(id)?.let { Item(it.id, it.name, it.icon, it.summary(), if (it.builtIn) "Ready-made" else "My shortcuts") }
    }

    /** Every item, for the picker. */
    fun all(): List<Item> {
        val out = ArrayList<Item>()
        out.addAll(Shortcuts.all().map { Item(it.id, it.name, it.icon, it.summary(), if (it.builtIn) "Ready-made" else "My shortcuts") })
        out.addAll(appActions)
        val targets = Pairing.list().map { it.id } + Shortcuts.ALL
        for (t in targets) for (a in Shortcuts.ACTIONS) single(a.id, t)?.let { out.add(it) }
        return out
    }

    // ---- what the widget shows ----------------------------------------------------------------

    var smart: Boolean
        get() = Prefs.str("widget_mode", "smart") == "smart"
        set(v) = Prefs.set("widget_mode", if (v) "smart" else "manual")

    var manual: List<String>
        get() = Prefs.str("widget_manual", "").split(',').filter { it.isNotEmpty() }.take(MAX)
        set(v) = Prefs.set("widget_manual", v.distinct().take(MAX).joinToString(","))

    @Volatile private var usage: UsageScores? = null

    @Synchronized private fun usage(): UsageScores = usage ?: UsageScores.parse(Prefs.str("widget_usage", "")).also { usage = it }

    /** Something was used (from the widget, the app, a voice command…): Smart mode learns from it. */
    @Synchronized
    fun bump(id: String) {
        if (id.isEmpty() || id.startsWith("v:")) return
        val u = usage()
        u.bump(id, System.currentTimeMillis())
        Prefs.set("widget_usage", u.serialize())
    }

    /** Called for every command sent to a device: counts as "that action on that device". */
    fun bumpRemote(feature: String, action: String, peerId: String) {
        if (Shortcuts.runningId != null) return // the shortcut itself was counted
        val a = Shortcuts.ACTIONS.firstOrNull { it.feature == feature && it.action == action && it.arg == Shortcuts.Arg.NONE && !it.noTarget } ?: return
        bump("s:${a.id}@$peerId")
    }

    @Synchronized
    fun forget() { usage().clear(); Prefs.set("widget_usage", "") }

    fun smartScore(id: String): Double = usage().score(id, System.currentTimeMillis())

    /** Smart mode: the most used items, then sensible defaults to fill the rest. */
    fun smartList(): List<Item> {
        val top = usage().top(MAX, System.currentTimeMillis()) { resolve(it) != null }.mapNotNull { resolve(it) }.toMutableList()
        val defaults = listOf("a:grab", "b:clip", "b:pp", "a:handoff", "b:lock", "a:voice", "b:quiet", "a:devices") +
            Pairing.list().map { "b:ring:${it.id}" }
        for (d in defaults) {
            if (top.size >= MAX) break
            if (top.none { it.id == d }) resolve(d)?.let { top.add(it) }
        }
        return top.take(MAX)
    }

    fun current(): List<Item> = if (smart) smartList() else manual.mapNotNull { resolve(it) }

    /** Runs an item (widget tap). */
    fun run(ctx: Context, id: String) {
        // each feature counts its own use (so using it in the app teaches Smart mode too)
        when {
            id == "a:grab" -> com.unicosystem.app.feature.gestures.GrabShare.grab(ctx)
            id == "a:voice" -> com.unicosystem.app.feature.voice.VoiceGestures.listenOnce(ctx)
            id == "a:handoff" -> {
                val best = com.unicosystem.app.feature.handoff.Handoff.available().firstOrNull()
                val msg = if (best == null) "Nothing to continue right now"
                else com.unicosystem.app.feature.handoff.Handoff.continueHere(ctx, best.first.peerId, best.first.acts.indexOf(best.second).coerceAtLeast(0))
                com.unicosystem.app.feature.island.IslandController.eco("Continue here", msg)
            }
            id.startsWith("s:") -> {
                val it = resolve(id) ?: return
                val action = id.substring(2).substringBefore('@')
                val target = id.substringAfter('@')
                Shortcuts.run(ctx, Shortcuts.Shortcut(id, it.name, it.icon, mutableListOf(Shortcuts.Step(action, target)), builtIn = true))
            }
            else -> Shortcuts.run(ctx, id)
        }
    }

    fun linked(id: String): Boolean {
        if (!id.startsWith("s:")) return true
        val t = id.substringAfter('@')
        return t == Shortcuts.HERE || (t == Shortcuts.ALL && Hub.peers().isNotEmpty()) || Hub.link(t) != null
    }
}
