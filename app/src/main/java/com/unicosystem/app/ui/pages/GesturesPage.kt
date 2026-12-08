package com.unicosystem.app.ui.pages

import android.content.Context
import android.content.Intent
import android.view.View
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.feature.gestures.GestureActions
import com.unicosystem.app.feature.gestures.GestureService
import com.unicosystem.app.service.EcosystemService
import com.unicosystem.app.ui.kit.ChipRow
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.SheetLayer
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.heading

/** Air gestures: what each gesture does, offscreen mode, speed, and the experimental lab. */
class GesturesPage(ctx: Context) : Page(ctx) {
    private val scaffold = Scaffold(ctx, "Air gestures", "Control things with your hand in front of the camera", back = { host.pop() })
    override val view: View get() = scaffold
    private val mapHolder = vbox()

    init {
        val c = scaffold.content
        GestureActions.migrate()
        c.add(GlassButton(ctx, "Open the Hand Tracking Lab", primary = true) {
            ctx.startActivity(Intent(ctx, com.handsight.engine.playground.HandSightPlaygroundActivity::class.java))
        }, bottom = 6)
        c.add(caption("Powered by the HandSight engine: see your hand's skeleton, try every shape and movement live and tune the camera. Runs fully on this device, offline; no picture ever leaves it."), bottom = 18)

        c.add(sectionLabel("Modes"), bottom = 10)
        c.add(ctx.switchRow(Icon.HAND, "Hand gesture when sharing files", "Open hand, then close it to send", Prefs.moduleOn(Prefs.Module.AIR, false)) {
            Prefs.setModule(Prefs.Module.AIR, it)
            if (it && !Perms.camera(ctx)) host.toast("Camera permission is needed — see Setup")
        }, bottom = 10)
        c.add(ctx.switchRow(Icon.CAMERA, "Offscreen gestures", "Watches in the background while the screen is on. Uses some battery.", Prefs.moduleOn(Prefs.Module.OFFSCREEN, false)) {
            Prefs.setModule(Prefs.Module.OFFSCREEN, it)
            if (it) { if (!Perms.camera(ctx)) host.toast("Needs the camera permission — see Setup") else GestureService.start(ctx) }
            else GestureService.stop(ctx)
            EcosystemService.syncModules(ctx)
        }, bottom = 10)
        c.add(ctx.switchRow(Icon.SHIELD, "Open palm to arm", "Show an open palm first, then you have 6 s to gesture. Prevents accidents.", Prefs.bool("air_arm", true)) { Prefs.set("air_arm", it) }, bottom = 10)
        c.add(ctx.switchRow(Icon.MOON, "Keep watching with the screen off", "Off saves the most battery: the camera stops whenever the screen turns off.", Prefs.bool("air_screen_off", false)) {
            Prefs.set("air_screen_off", it); restartOffscreen()
        }, bottom = 10)
        c.add(ctx.switchRow(Icon.BATTERY, "Keep watching in battery saver", "Off: offscreen gestures pause while battery saver is on.", Prefs.bool("air_in_saver", false)) {
            Prefs.set("air_in_saver", it); restartOffscreen()
        }, bottom = 10)
        c.add(ctx.switchRow(Icon.CHIP, "Run the hand AI on the processor", "For phones whose graphics chip misbehaves. Slower, and uses more battery.", Prefs.bool("air_cpu_only", false)) {
            Prefs.set("air_cpu_only", it); restartOffscreen()
        }, bottom = 18)

        c.add(sectionLabel("Speed"), bottom = 10)
        c.add(ChipRow(ctx, listOf("Balanced", "Fastest", "Battery saver"), Prefs.int("air_latency", 0)) { Prefs.set("air_latency", it); restartOffscreen() }, bottom = 6)
        c.add(caption("In the background the camera runs at 24 frames a second on Balanced, 30 on Fastest and 15 on Battery saver, with one hand and a small picture."), bottom = 18)

        c.add(sectionLabel("What each gesture does"), bottom = 10)
        c.add(mapHolder)
        buildMap()
    }

    private fun restartOffscreen() {
        if (!GestureService.running) return
        GestureService.stop(ctx)
        com.unicosystem.app.core.Ui.postDelayed(400) { GestureService.start(ctx) }
    }

    private fun buildMap() {
        mapHolder.removeAllViews()
        for (e in GestureActions.events) {
            val r = GlassRow(ctx, Icon.HAND, e.title, "→ " + GestureActions.actionTitle(GestureActions.actionFor(e.id)))
            r.pressable = true
            r.setOnClickListener { chooseAction(e.id, e.title, e.hint) }
            mapHolder.add(r, bottom = 10)
        }
    }

    private fun chooseAction(eventId: String, title: String, hint: String) {
        val s = SheetLayer.body(ctx)
        s.add(heading(title), bottom = 2)
        s.add(caption(hint), bottom = 14)
        val scroll = android.widget.ScrollView(ctx)
        val col = vbox()
        scroll.addView(col)
        val cur = GestureActions.actionFor(eventId)
        for (a in GestureActions.actions) {
            val r = GlassRow(ctx, if (a.id == cur) Icon.CHECK else null, a.title, null)
            r.tint = if (a.id == cur) Theme.accent else 0
            r.pressable = true
            r.setOnClickListener { GestureActions.setAction(eventId, a.id); host.sheets.dismiss(); buildMap() }
            col.add(r, bottom = 8)
        }
        s.add(scroll, h = (ctx.resources.displayMetrics.heightPixels * 0.5f).toInt())
        host.sheets.show(s)
    }
}
