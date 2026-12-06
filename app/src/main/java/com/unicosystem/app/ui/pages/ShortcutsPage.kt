package com.unicosystem.app.ui.pages

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.InputType
import android.view.View
import android.widget.FrameLayout
import android.widget.ScrollView
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.Pairing
import com.unicosystem.app.feature.remote.Remote
import com.unicosystem.app.feature.shortcuts.ShortcutRunActivity
import com.unicosystem.app.feature.shortcuts.Shortcuts
import com.unicosystem.app.feature.shortcuts.Tiles
import com.unicosystem.app.feature.shortcuts.Widgets
import com.unicosystem.app.ui.kit.ChipRow
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassField
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.SheetLayer
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.hbox

/**
 * Shortcuts: the built-in ones and your own. Each can go on a quick-panel tile, in Device
 * controls, on a home-screen widget or be a home-screen icon.
 */
class ShortcutsPage(ctx: Context) : Page(ctx) {
    private val scaffold = Scaffold(ctx, "Shortcuts", "One tap that does things on your devices: from the quick panel, Device controls, a widget or your home screen.", back = { host.pop() })
    override val view: View get() = scaffold
    private val mine = vbox()
    private val built = vbox()
    private val slots = vbox()
    private var shown = false
    private val listener: () -> Unit = { Ui.post { if (shown) render() } }

    init {
        val c = scaffold.content
        c.add(GlassButton(ctx, "New shortcut", primary = true) { host.push(ShortcutEditPage(ctx, null)) }, bottom = 16)
        c.add(sectionLabel("Your shortcuts"), bottom = 10)
        c.add(mine)
        c.add(sectionLabel("Ready-made"), top = 14, bottom = 10)
        c.add(built)
        c.add(sectionLabel("Quick panel tiles"), top = 14, bottom = 10)
        c.add(slots)
        c.add(sectionLabel("Where else they show up"), top = 14, bottom = 10)
        c.add(info())
    }

    override fun onShow() { shown = true; Shortcuts.listeners.add(listener); render() }
    override fun onHide() { shown = false; Shortcuts.listeners.remove(listener) }

    private fun render() {
        mine.removeAllViews(); built.removeAllViews(); slots.removeAllViews()
        val custom = Shortcuts.custom()
        if (custom.isEmpty()) mine.add(caption("None yet. \"New shortcut\" makes one: pick what it does and on which device, add as many steps as you like, and how many times to run it."), bottom = 4)
        for (s in custom) mine.add(row(s), bottom = 8)
        for (s in Shortcuts.builtIns()) built.add(row(s), bottom = 8)
        for (slot in 1..Tiles.SLOTS) {
            val s = Shortcuts.byId(Tiles.get(slot))
            val r = GlassRow(ctx, Icon.SLIDERS, "Shortcut $slot", s?.name ?: "Empty · tap to pick")
            r.pressable = true
            r.setOnClickListener { pickForSlot(slot) }
            slots.add(r, bottom = 8)
        }
        slots.add(caption("Open the quick panel, tap ✎ (edit) and drag \"Shortcut 1\"… in. On Android 13 and newer, a shortcut's \"Quick panel\" button adds it for you."), bottom = 4)
    }

    private fun row(s: Shortcuts.Shortcut): View {
        val run = GlassButton(ctx, if (Shortcuts.runningId == s.id) "…" else "Run", primary = true) { runNow(s) }
        val r = GlassRow(ctx, s.icon, s.name, s.summary(), run)
        r.subtitleView.maxLines = 2
        r.pressable = true
        r.setOnClickListener { if (s.builtIn) builtInSheet(s) else host.push(ShortcutEditPage(ctx, s.id)) }
        return r
    }

    private fun runNow(s: Shortcuts.Shortcut) {
        host.toast("Running ${s.name}…")
        Shortcuts.run(ctx, s) { m -> host.toast("${s.name}: $m") }
    }

    private fun builtInSheet(s: Shortcuts.Shortcut) {
        val b = SheetLayer.body(ctx)
        b.add(heading(s.name), bottom = 4)
        b.add(caption(s.summary()), bottom = 14)
        b.add(GlassButton(ctx, "Run now", primary = true) { host.sheets.dismiss(); runNow(s) }, bottom = 8)
        placeButtons(b, s)
        b.add(GlassButton(ctx, "Copy and change it") {
            host.sheets.dismiss()
            val copy = Shortcuts.Shortcut(Shortcuts.newId(), s.name, s.icon, s.steps.map { Shortcuts.Step(it.action, it.target, it.value) }.toMutableList())
            Shortcuts.save(copy)
            host.push(ShortcutEditPage(ctx, copy.id))
        }, bottom = 8)
        b.add(GlassButton(ctx, "Close") { host.sheets.dismiss() })
        host.sheets.show(b)
    }

    /** "Quick panel", "Widget", "Home screen icon" buttons (shared with the editor). */
    fun placeButtons(b: android.widget.LinearLayout, s: Shortcuts.Shortcut) = Companion.placeButtons(ctx, { host }, b, s)

    private fun pickForSlot(slot: Int) {
        val b = SheetLayer.body(ctx)
        b.add(heading("Shortcut $slot tile runs…"), bottom = 12)
        val list = vbox()
        for (s in Shortcuts.all()) {
            val r = GlassRow(ctx, s.icon, s.name, if (Tiles.get(slot) == s.id) "In this tile now" else null)
            r.pressable = true
            r.setOnClickListener { host.sheets.dismiss(); Tiles.add(ctx, slot, s.id) { m -> host.toast(m) }; render() }
            list.add(r, bottom = 6)
        }
        val sv = ScrollView(ctx); sv.addView(list)
        b.add(sv, h = (ctx.resources.displayMetrics.heightPixels * 0.5f).toInt(), bottom = 8)
        if (Tiles.get(slot).isNotEmpty()) b.add(GlassButton(ctx, "Empty this tile") { host.sheets.dismiss(); Tiles.set(ctx, slot, ""); render() }, bottom = 8)
        b.add(GlassButton(ctx, "Cancel") { host.sheets.dismiss() })
        host.sheets.show(b)
    }

    private fun info(): View {
        val p = GlassPanel(ctx).apply { cornerDp = 22f }
        val col = vbox(); col.setPadding(16.dpi, 14.dpi, 16.dpi, 14.dpi)
        col.add(label("Device controls", 14f, Theme.TEXT, Theme.medium), bottom = 2)
        col.add(caption("Every shortcut, and a \"Ring\" button with the battery of each device, are in Android's Device controls (Samsung: quick panel → Device control, or Settings → Advanced features). Pick UniCosystem there and choose which to show."), bottom = 12)
        col.add(label("Widgets", 14f, Theme.TEXT, Theme.medium), bottom = 2)
        col.add(caption("Hold an empty spot on your home screen → Widgets → UniCosystem: \"Shortcut\" (one), \"Shortcuts\" (up to 8; make it 2 rows tall) and \"My devices\" (who is linked, and battery)."), bottom = 10)
        val row = hbox()
        row.add(GlassButton(ctx, "Add My devices widget") { if (!Widgets.pin(ctx, null)) host.toast("Your launcher can't add it from here. Use Widgets on the home screen") }, w = 0, weight = 1f)
        col.add(row)
        p.addView(col, FrameLayout.LayoutParams(-1, -2))
        return p
    }

    companion object {
        /** [prepare] runs first (the editor saves there); false stops. */
        fun placeButtons(ctx: Context, hostOf: () -> com.unicosystem.app.ui.AppHost, b: android.widget.LinearLayout, s: Shortcuts.Shortcut, prepare: () -> Boolean = { true }) {
            val row = ctx.hbox()
            row.add(GlassButton(ctx, "Quick panel") {
                if (!prepare()) return@GlassButton
                val host = hostOf()
                host.sheets.dismiss()
                val slot = Tiles.slotOf(s.id).takeIf { it > 0 } ?: (1..Tiles.SLOTS).firstOrNull { Shortcuts.byId(Tiles.get(it)) == null } ?: 1
                Tiles.add(ctx, slot, s.id) { m -> host.toast(m) }
            }, w = 0, weight = 1f, right = 6)
            row.add(GlassButton(ctx, "Widget") {
                if (!prepare()) return@GlassButton
                val host = hostOf()
                host.sheets.dismiss()
                if (!Widgets.pin(ctx, s.id)) host.toast("Your launcher can't add it from here. Hold the home screen → Widgets → UniCosystem → Shortcut")
            }, w = 0, weight = 1f, right = 6)
            row.add(GlassButton(ctx, "Home icon") {
                if (!prepare()) return@GlassButton
                val host = hostOf()
                host.sheets.dismiss(); host.toast(pinIcon(ctx, s))
            }, w = 0, weight = 1f)
            b.add(row, bottom = 8)
        }

        /** Asks the launcher for a home-screen icon that runs [s]. */
        fun pinIcon(ctx: Context, s: Shortcuts.Shortcut): String {
            val sm = ctx.getSystemService(ShortcutManager::class.java) ?: return "Your launcher doesn't support this"
            if (!sm.isRequestPinShortcutSupported) return "Your launcher doesn't support home-screen shortcuts"
            val px = 216
            val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            val cv = Canvas(bmp)
            cv.drawColor(Theme.accent)
            val ic = Shortcuts.bitmap(s.icon, (px * 0.42f).toInt())
            cv.drawBitmap(ic, (px - ic.width) / 2f, (px - ic.height) / 2f, null)
            val info = ShortcutInfo.Builder(ctx, "sc_" + s.id.replace(':', '_'))
                .setShortLabel(s.name.take(24)).setLongLabel(s.name)
                .setIcon(android.graphics.drawable.Icon.createWithAdaptiveBitmap(bmp))
                .setIntent(Intent(ctx, ShortcutRunActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra("id", s.id))
                .build()
            return try { if (sm.requestPinShortcut(info, null)) "Confirm on the prompt to add it" else "Couldn't add it" } catch (_: Throwable) { "Couldn't add it" }
        }
    }
}

/** Makes or changes one shortcut: its name, icon, steps and how often it runs. */
class ShortcutEditPage(ctx: Context, private val editId: String?) : Page(ctx) {
    private val sc: Shortcuts.Shortcut = editId?.let { Shortcuts.byId(it) }?.takeIf { !it.builtIn }
        ?: Shortcuts.Shortcut(Shortcuts.newId(), "My shortcut", Icon.BOLT, mutableListOf())
    private val isNew = editId == null || Shortcuts.custom().none { it.id == editId }
    private val scaffold = Scaffold(ctx, if (isNew) "New shortcut" else "Edit shortcut", null, back = { saveAndPop() })
    override val view: View get() = scaffold
    private val name = GlassField(ctx, "Name", sc.name)
    private val iconRow = hbox()
    private val steps = vbox()
    private val repeatLabel = label("", 14f)
    private val gapLabel = label("", 14f)

    private val ICONS = listOf(Icon.BOLT, Icon.SPARK, Icon.SPEAKER, Icon.LOCK, Icon.PLAY, Icon.MUSIC, Icon.MOON, Icon.BELL, Icon.FLASHLIGHT,
        Icon.LINK, Icon.APPS, Icon.TIMER, Icon.CLIPBOARD, Icon.WIFI, Icon.BLUETOOTH, Icon.PHONE, Icon.TABLET, Icon.HOME, Icon.CAMERA, Icon.KEYBOARD)

    init {
        val c = scaffold.content
        c.add(name, h = 50.dpi, bottom = 12)
        c.add(sectionLabel("Icon"), bottom = 8)
        val hs = android.widget.HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false }
        hs.addView(iconRow)
        c.add(hs, bottom = 16)
        c.add(sectionLabel("Steps, in order"), bottom = 10)
        c.add(steps)
        c.add(GlassButton(ctx, "Add a step") { addStep() }, top = 4, bottom = 16)
        c.add(sectionLabel("How often"), bottom = 10)
        c.add(stepper(repeatLabel, { sc.repeat = (sc.repeat - 1).coerceAtLeast(1) }, { sc.repeat = (sc.repeat + 1).coerceAtMost(50) }), bottom = 8)
        c.add(stepper(gapLabel, { sc.gapSec = (sc.gapSec - if (sc.gapSec > 10) 5 else 1).coerceAtLeast(0) }, { sc.gapSec = (sc.gapSec + if (sc.gapSec >= 10) 5 else 1).coerceAtMost(600) }), bottom = 16)
        c.add(GlassButton(ctx, "Run now", primary = true) { collect(); Shortcuts.run(ctx, sc) { m -> host.toast("${sc.name}: $m") } }, bottom = 8)
        c.add(GlassButton(ctx, "Save") { saveAndPop() }, bottom = 8)
        c.add(sectionLabel("Put it on"), top = 8, bottom = 10)
        val place = vbox()
        c.add(place)
        ShortcutsPage.placeButtons(ctx, { host }, place, sc) {
            collect()
            if (sc.steps.isEmpty()) { host.toast("Add a step first"); false } else { Shortcuts.save(sc); true }
        }
        if (!isNew) c.add(GlassButton(ctx, "Delete this shortcut") {
            deleted = true
            Shortcuts.delete(sc.id)
            for (s in 1..Tiles.SLOTS) if (Tiles.get(s) == sc.id) Tiles.set(ctx, s, "")
            Widgets.refreshAll(ctx)
            host.pop()
        }, top = 8, bottom = 24)
        drawIcons(); drawSteps(); drawCounts()
    }

    private fun collect() {
        sc.name = name.text.trim().ifEmpty { "My shortcut" }
    }

    private var deleted = false

    private fun saveAndPop() { host.pop() }

    /** Leaving the page (its back button or Android's) keeps the changes. */
    override fun onHide() {
        if (deleted) return
        collect()
        if (sc.steps.isNotEmpty() || !isNew) {
            Shortcuts.save(sc)
            Widgets.refreshAll(ctx)
            Tiles.refreshAll(ctx)
        }
    }

    private fun stepper(l: android.widget.TextView, minus: () -> Unit, plus: () -> Unit): View {
        val p = GlassPanel(ctx).apply { cornerDp = 20f }
        val row = hbox(); row.setPadding(16.dpi, 6.dpi, 8.dpi, 6.dpi)
        row.add(l, w = 0, weight = 1f)
        row.add(GlassButton(ctx, "−") { minus(); drawCounts() }, w = 52.dpi, right = 6)
        row.add(GlassButton(ctx, "+") { plus(); drawCounts() }, w = 52.dpi)
        p.addView(row, FrameLayout.LayoutParams(-1, -2))
        return p
    }

    private fun drawCounts() {
        repeatLabel.text = if (sc.repeat == 1) "Run once" else "Run ${sc.repeat} times"
        gapLabel.text = if (sc.gapSec == 0) "No wait between runs" else "Wait ${sc.gapSec} s between runs"
    }

    private fun drawIcons() {
        iconRow.removeAllViews()
        for (ic in ICONS) {
            val p = GlassPanel(ctx).apply { cornerDp = 16f; pressable = true; if (ic == sc.icon) tint = Theme.accent }
            p.addView(IconView(ctx, ic, Theme.TEXT, 20f), FrameLayout.LayoutParams(44.dpi, 44.dpi, android.view.Gravity.CENTER))
            p.setOnClickListener { sc.icon = ic; drawIcons() }
            iconRow.add(p, w = 48.dpi, h = 48.dpi, right = 6)
        }
    }

    private fun drawSteps() {
        steps.removeAllViews()
        if (sc.steps.isEmpty()) steps.add(caption("No steps yet. \"Add a step\": for example Ring on Tablet, Wait 3 s, Flashlight on on Phone."), bottom = 8)
        sc.steps.forEachIndexed { i, st ->
            val a = Shortcuts.action(st.action)
            val row = hbox()
            val up = GlassButton(ctx, "↑") { if (i > 0) { val t = sc.steps[i - 1]; sc.steps[i - 1] = st; sc.steps[i] = t; drawSteps() } }
            val del = GlassButton(ctx, "✕") { sc.steps.removeAt(i); drawSteps() }
            val r = GlassRow(ctx, a?.icon ?: Icon.INFO, "${i + 1}. ${Shortcuts.describe(st)}", null)
            r.titleView.maxLines = 2
            row.add(r, w = 0, weight = 1f, right = 6)
            if (i > 0) row.add(up, w = 46.dpi, right = 6)
            row.add(del, w = 46.dpi)
            steps.add(row, bottom = 8)
        }
    }

    // ---- adding a step: what → on which device → its value ------------------------------------

    private fun addStep() {
        val b = SheetLayer.body(ctx)
        b.add(heading("What should it do?"), bottom = 12)
        val list = vbox()
        var group = ""
        for (a in Shortcuts.ACTIONS) {
            if (a.group != group) { group = a.group; list.add(sectionLabel(group), top = 6, bottom = 6) }
            val r = GlassRow(ctx, a.icon, a.title)
            r.pressable = true
            r.setOnClickListener { host.sheets.dismiss(); Ui.post { if (a.noTarget) askValue(a, Shortcuts.HERE) else pickTarget(a) } }
            list.add(r, bottom = 6)
        }
        val sv = ScrollView(ctx); sv.addView(list)
        b.add(sv, h = (ctx.resources.displayMetrics.heightPixels * 0.6f).toInt())
        host.sheets.show(b)
    }

    private fun pickTarget(a: Shortcuts.Action) {
        val b = SheetLayer.body(ctx)
        b.add(heading("${a.title} on…"), bottom = 12)
        fun opt(icon: Icon, t: String, sub: String?, target: String) {
            val r = GlassRow(ctx, icon, t, sub)
            r.pressable = true
            r.setOnClickListener { host.sheets.dismiss(); Ui.post { askValue(a, target) } }
            b.add(r, bottom = 6)
        }
        if (!a.onlyRemote) opt(Icon.PHONE, "This device", null, Shortcuts.HERE)
        for (d in Pairing.list()) opt(Icon.DEVICES, d.name, if (Hub.link(d.id) != null) "Linked now" else "Runs when it is linked", d.id)
        opt(Icon.GRID, "All linked devices", "Every device that is linked when it runs", Shortcuts.ALL)
        b.add(GlassButton(ctx, "Cancel") { host.sheets.dismiss() }, top = 6)
        host.sheets.show(b)
    }

    private fun askValue(a: Shortcuts.Action, target: String) {
        fun add(v: String) { sc.steps.add(Shortcuts.Step(a.id, target, v)); drawSteps() }
        when (a.arg) {
            Shortcuts.Arg.NONE -> add("")
            Shortcuts.Arg.RINGER -> {
                val b = SheetLayer.body(ctx)
                b.add(heading("Sound mode"), bottom = 12)
                for ((k, t) in listOf("normal" to "Sound on", "vibrate" to "Vibrate", "silent" to "Silent")) {
                    b.add(GlassButton(ctx, t, primary = k == "normal") { host.sheets.dismiss(); add(k) }, bottom = 8)
                }
                host.sheets.show(b)
            }
            Shortcuts.Arg.PERCENT -> {
                val b = SheetLayer.body(ctx)
                b.add(heading(a.argHint), bottom = 12)
                var v = 50f
                b.add(ctx.sliderRow(a.argHint, 0f, 100f, v, 5f, { "${it.toInt()}%" }) { v = it }, bottom = 12)
                b.add(GlassButton(ctx, "Add", primary = true) { host.sheets.dismiss(); add(v.toInt().toString()) })
                host.sheets.show(b)
            }
            Shortcuts.Arg.SECONDS -> {
                val wait = a.id == "wait"
                val b = SheetLayer.body(ctx)
                b.add(heading(if (wait) "Wait how long?" else "How many minutes?"), bottom = 12)
                var v = if (wait) 3f else 5f
                b.add(ctx.sliderRow(if (wait) "Seconds" else "Minutes", 1f, if (wait) 120f else 180f, v, 1f, { "${it.toInt()} ${if (wait) "s" else "min"}" }) { v = it }, bottom = 12)
                b.add(GlassButton(ctx, "Add", primary = true) { host.sheets.dismiss(); add(v.toInt().toString()) })
                host.sheets.show(b)
            }
            Shortcuts.Arg.TEXT, Shortcuts.Arg.URL -> {
                val b = SheetLayer.body(ctx)
                b.add(heading(if (a.arg == Shortcuts.Arg.URL) "Which link?" else "What should it type?"), bottom = 12)
                val f = GlassField(ctx, a.argHint, "", if (a.arg == Shortcuts.Arg.URL) InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_CLASS_TEXT else InputType.TYPE_CLASS_TEXT)
                b.add(f, h = 50.dpi, bottom = 12)
                b.add(GlassButton(ctx, "Add", primary = true) {
                    val t = f.text.trim()
                    if (t.isEmpty()) { host.toast("Type something first"); return@GlassButton }
                    host.sheets.dismiss(); add(t)
                })
                host.sheets.show(b)
            }
            Shortcuts.Arg.APP -> pickApp(target) { pkg, label -> add("$pkg|$label") }
        }
    }

    /** Apps on the step's device (this one, or the other device's list). */
    private fun pickApp(target: String, done: (String, String) -> Unit) {
        val b = SheetLayer.body(ctx)
        b.add(heading("Which app?"), bottom = 12)
        val list = vbox()
        list.add(caption("Loading…"))
        val sv = ScrollView(ctx); sv.addView(list)
        b.add(sv, h = (ctx.resources.displayMetrics.heightPixels * 0.55f).toInt())
        host.sheets.show(b)
        fun fill(apps: List<Pair<String, String>>) {
            list.removeAllViews()
            if (apps.isEmpty()) { list.add(body("No apps found")); return }
            for ((pkg, label) in apps) {
                val r = GlassRow(ctx, null, label, null)
                r.pressable = true
                r.setOnClickListener { host.sheets.dismiss(); done(pkg, label) }
                list.add(r, bottom = 6)
            }
        }
        val link = if (target == Shortcuts.HERE || target == Shortcuts.ALL) null else Hub.link(target)
        if (link == null) {
            if (target != Shortcuts.HERE && target != Shortcuts.ALL) host.toast("That device isn't linked: showing this device's apps")
            Thread {
                val pm = ctx.packageManager
                val apps = try {
                    pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                        .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }.distinctBy { it.first }.sortedBy { it.second.lowercase() }
                } catch (_: Throwable) { emptyList() }
                Ui.post { fill(apps) }
            }.start()
        } else Remote.request(link, "apps", "list", timeoutMs = 45_000) { r ->
            val arr = r.data.optJSONArray("apps")
            if (!r.ok || arr == null) { list.removeAllViews(); list.add(body(r.message.ifEmpty { "Couldn't get the apps" })); return@request }
            fill((0 until arr.length()).map { arr.getJSONObject(it).let { o -> o.optString("p") to o.optString("l") } })
        }
    }
}
