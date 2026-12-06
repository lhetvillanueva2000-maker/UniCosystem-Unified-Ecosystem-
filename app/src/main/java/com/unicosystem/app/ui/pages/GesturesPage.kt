package com.unicosystem.app.ui.pages

import android.content.Context
import android.content.Intent
import android.view.View
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.feature.gestures.AirLabActivity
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
        c.add(GlassButton(ctx, "Open the Experimental Lab", primary = true) {
            ctx.startActivity(Intent(ctx, AirLabActivity::class.java))
        }, bottom = 6)
        c.add(caption("The full AirGesture Studio: try every gesture live, see the skeleton, tune the feel. It runs fully offline."), bottom = 18)

        c.add(sectionLabel("Modes"), bottom = 10)
        c.add(ctx.switchRow(Icon.HAND, "Hand gesture when sharing files", "Open hand, then close it to send", Prefs.moduleOn(Prefs.Module.AIR, false)) {
            Prefs.setModule(Prefs.Module.AIR, it)
            if (it && !Perms.camera(ctx)) host.toast("Camera permission is needed — see Setup")
        }, bottom = 10)
        c.add(ctx.switchRow(Icon.CAMERA, "Offscreen gestures", "Runs in the background with the camera on. Uses battery.", Prefs.moduleOn(Prefs.Module.OFFSCREEN, false)) {
            Prefs.setModule(Prefs.Module.OFFSCREEN, it)
            if (it) { if (!Perms.camera(ctx) || !Perms.canOverlay(ctx)) host.toast("Needs Camera and 'Display over other apps' — see Setup") else GestureService.start(ctx) }
            else GestureService.stop(ctx)
            EcosystemService.syncModules(ctx)
        }, bottom = 10)
        c.add(ctx.switchRow(Icon.SHIELD, "Open palm to arm", "Show an open palm first, then you have 6 s to gesture. Prevents accidents.", Prefs.bool("air_arm", true)) { Prefs.set("air_arm", it) }, bottom = 18)

        c.add(sectionLabel("Speed"), bottom = 10)
        c.add(ChipRow(ctx, listOf("Balanced", "Fastest", "Battery saver"), Prefs.int("air_latency", 0)) { Prefs.set("air_latency", it) }, bottom = 6)
        c.add(caption("Fastest uses a sharper camera image and tracks more often. Battery saver lowers the camera rate. Restart offscreen gestures after changing."), bottom = 18)

        c.add(sectionLabel("What each gesture does"), bottom = 10)
        c.add(mapHolder)
        buildMap()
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
