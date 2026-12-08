package com.unicosystem.app.ui.pages

import android.content.Context
import android.widget.LinearLayout
import android.widget.ScrollView
import com.unicosystem.app.core.net.Pairing
import com.unicosystem.app.feature.shortcuts.Shortcuts
import com.unicosystem.app.feature.voice.RemoteVoice
import com.unicosystem.app.feature.voice.RemoteVoiceCommand
import com.unicosystem.app.feature.voice.VoiceGestures
import com.unicosystem.app.feature.voice.VoiceWake
import com.unicosystem.app.ui.AppHost
import com.unicosystem.app.ui.kit.ChipRow
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassField
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.GlassSwitch
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.SheetLayer
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.caption
import com.unicosystem.app.ui.kit.heading
import com.unicosystem.app.ui.kit.sectionLabel
import com.unicosystem.app.ui.kit.vbox
import com.unicosystem.app.ui.kit.hbox

/** Settings → Voice commands: phrases that do something on your other devices. */
object VoiceCommandSettings {

    fun build(ctx: Context, host: AppHost, c: LinearLayout, refresh: () -> Unit) {
        c.add(ctx.sectionLabel("Voice commands for other devices"), bottom = 6)
        val wake = runCatching { VoiceWake.phrase(ctx) }.getOrDefault("")
        c.add(ctx.caption(
            "Say your wake phrase, then a command: “${wake.ifBlank { "your wake phrase" }}, ring my tablet”. " +
                "It runs on that device over UniCosystem's encrypted link, and that device's own “Allow?” rules still apply."
        ), bottom = 12)
        val ready = runCatching { VoiceWake.ready(ctx) }.getOrDefault(false)
        if (!ready) {
            val r = GlassRow(ctx, Icon.MIC, "Set up your wake phrase first", "Tools → Voice gestures", IconView(ctx, Icon.CHEVRON, Theme.TEXT3, 18f))
            r.pressable = true
            r.setOnClickListener { host.push(VoicePage(ctx)) }
            c.add(r, bottom = 10)
        }
        if (!VoiceGestures.recognizerAvailable(ctx)) {
            c.add(ctx.caption("This phone has no speech recognition, which voice commands need. Install or turn on Google's speech services (Speech Recognition & Synthesis)."), bottom = 10)
        }

        val list = RemoteVoice.all(ctx)
        if (list.isEmpty()) c.add(ctx.caption("No voice commands yet."), bottom = 10)
        for (cmd in list.toList()) {
            val sw = GlassSwitch(ctx)
            sw.set(cmd.enabled)
            sw.onChange = { on -> cmd.enabled = on; RemoteVoice.save(ctx, cmd) }
            val r = GlassRow(ctx, Icon.MIC, "“${cmd.phrase}”", cmd.describe(), sw)
            r.pressable = true
            r.setOnClickListener { edit(ctx, host, cmd, refresh) }
            r.setOnLongClickListener { confirmDelete(ctx, host, cmd, refresh); true }
            c.add(r, bottom = 8)
        }
        c.add(GlassButton(ctx, "Add a voice command", primary = true) { edit(ctx, host, null, refresh) }, w = -1, top = 6, bottom = 8)
        if (list.isNotEmpty() && ready) c.add(GlassButton(ctx, "Try one now") { VoiceGestures.listenOnce(ctx) }, w = -1, bottom = 14)

        val ideas = RemoteVoice.suggestions(ctx)
        if (ideas.isNotEmpty()) {
            c.add(ctx.sectionLabel("Ideas"), top = 6, bottom = 8)
            for (s in ideas.take(8)) {
                val r = GlassRow(ctx, Icon.PLUS, "“${s.phrase}”", s.describe())
                r.pressable = true
                r.setOnClickListener { RemoteVoice.save(ctx, s); host.toast("Added “${s.phrase}”"); refresh() }
                c.add(r, bottom = 8)
            }
        }
        c.add(ctx.caption("Tip: for more than one thing at once, or to open an app over there, make a shortcut (Tools → Shortcuts) and pick it here."), top = 6, bottom = 18)
    }

    private fun confirmDelete(ctx: Context, host: AppHost, cmd: RemoteVoiceCommand, refresh: () -> Unit) {
        val s = SheetLayer.body(ctx)
        s.add(ctx.heading("Delete “${cmd.phrase}”?"), bottom = 14)
        s.add(GlassButton(ctx, "Delete", primary = true) { RemoteVoice.delete(ctx, cmd.id); host.sheets.dismiss(); refresh() }, w = -1, bottom = 8)
        s.add(GlassButton(ctx, "Keep it") { host.sheets.dismiss() }, w = -1)
        host.sheets.show(s)
    }

    /** One action on one device: everything in Shortcuts except "wait" and app picking (use a shortcut for that). */
    private val actions get() = Shortcuts.ACTIONS.filter { !it.noTarget && it.arg != Shortcuts.Arg.APP }

    private fun edit(ctx: Context, host: AppHost, existing: RemoteVoiceCommand?, refresh: () -> Unit) {
        val cmd = existing ?: RemoteVoiceCommand(RemoteVoice.newId(), "")
        var useShortcut = cmd.shortcutId.isNotEmpty()
        var actionId = cmd.step?.action ?: "ring"
        val devices = Pairing.list()
        var target = cmd.step?.target ?: devices.firstOrNull()?.id ?: Shortcuts.ALL
        var shortcutId = cmd.shortcutId

        val outer = SheetLayer.body(ctx)
        val sv = ScrollView(ctx)
        val s = ctx.vbox()
        sv.addView(s)
        outer.add(sv, h = (ctx.resources.displayMetrics.heightPixels * 0.72f).toInt())

        s.add(ctx.heading(if (existing == null) "New voice command" else "Edit voice command"), bottom = 10)
        val phrase = GlassField(ctx, "What you say (after the wake phrase)", cmd.phrase)
        s.add(phrase, w = -1, bottom = 6)
        val note = ctx.caption("")
        s.add(note, bottom = 10)

        val body = ctx.vbox()
        fun render() {
            body.removeAllViews()
            if (useShortcut) {
                val all = Shortcuts.all()
                if (all.isEmpty()) body.add(ctx.caption("No shortcuts yet. Make one in Tools → Shortcuts."), bottom = 8)
                for (sc in all) {
                    val picked = sc.id == shortcutId
                    val r = GlassRow(ctx, sc.icon, sc.name, sc.summary(), if (picked) IconView(ctx, Icon.CHECK, Theme.accent, 18f) else null)
                    r.pressable = true
                    r.setOnClickListener { shortcutId = sc.id; render() }
                    body.add(r, bottom = 6)
                }
            } else {
                body.add(ctx.sectionLabel("On"), bottom = 6)
                val targets = devices.map { it.id to it.name } + (Shortcuts.ALL to "All linked devices")
                body.add(ChipRow(ctx, targets.map { it.second }, targets.indexOfFirst { it.first == target }.coerceAtLeast(0)) { i -> target = targets[i].first }, bottom = 10)
                body.add(ctx.sectionLabel("Do"), bottom = 6)
                for (a in actions) {
                    val picked = a.id == actionId
                    val r = GlassRow(ctx, a.icon, a.title, a.group, if (picked) IconView(ctx, Icon.CHECK, Theme.accent, 18f) else null)
                    r.pressable = true
                    r.setOnClickListener { actionId = a.id; render() }
                    body.add(r, bottom = 6)
                }
                val a = Shortcuts.action(actionId)
                if (a != null && a.arg != Shortcuts.Arg.NONE) {
                    val v = GlassField(ctx, a.argHint.ifEmpty { "Value" }, cmd.step?.value ?: "")
                    v.tag = "value"
                    body.add(v, w = -1, top = 6, bottom = 6)
                }
            }
        }
        s.add(ChipRow(ctx, listOf("One action", "One of my shortcuts"), if (useShortcut) 1 else 0) { i -> useShortcut = i == 1; render() }, bottom = 10)
        s.add(body)
        render()

        val row = ctx.hbox()
        row.add(GlassButton(ctx, "Cancel") { host.sheets.dismiss() }, w = 0, weight = 1f, right = 8)
        row.add(GlassButton(ctx, "Save", primary = true) {
            val p = phrase.text
            RemoteVoice.phraseProblem(ctx, p, cmd.id)?.let { note.text = it; note.setTextColor(Theme.BAD); return@GlassButton }
            if (devices.isEmpty() && !useShortcut) { note.text = "Pair a device first."; note.setTextColor(Theme.BAD); return@GlassButton }
            if (useShortcut && shortcutId.isEmpty()) { note.text = "Pick a shortcut."; note.setTextColor(Theme.BAD); return@GlassButton }
            val value = (body.findViewWithTag<GlassField>("value"))?.text ?: ""
            cmd.phrase = p
            if (useShortcut) { cmd.shortcutId = shortcutId; cmd.step = null }
            else { cmd.shortcutId = ""; cmd.step = Shortcuts.Step(actionId, target, value) }
            RemoteVoice.save(ctx, cmd)
            host.sheets.dismiss()
            refresh()
        }, w = 0, weight = 1f)
        outer.add(row, top = 10)
        host.sheets.show(outer, 0.92f)
    }
}
