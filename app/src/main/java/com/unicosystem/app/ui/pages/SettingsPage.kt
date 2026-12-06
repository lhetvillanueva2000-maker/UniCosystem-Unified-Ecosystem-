package com.unicosystem.app.ui.pages

import android.content.Context
import android.view.View
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.ui.kit.ChipRow
import com.unicosystem.app.ui.kit.ColorDots
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassField
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.Segmented
import com.unicosystem.app.ui.kit.add

/** Look & feel, device name, clipboard and screen-sharing quality. */
class SettingsPage(ctx: Context) : Page(ctx) {
    private val scaffold = Scaffold(ctx, "Settings", back = { host.pop() })
    override val view: View get() = scaffold

    init {
        val c = scaffold.content

        c.add(sectionLabel("Glass style"), bottom = 10)
        val seg = Segmented(ctx, listOf("Frosted glass", "Liquid glass"))
        seg.select(Prefs.glassStyle, false)
        seg.onSelect = { Prefs.glassStyle = it; host.toast(if (it == 1) "Liquid glass" else "Frosted glass") }
        c.add(seg, bottom = 8)
        c.add(caption("Frosted is calm and even. Liquid bends the light at the edges and bounces. It applies to the whole app, including transitions."), bottom = 16)
        c.add(ctx.switchRow(null, "Animations", "Transitions, springs and the living background", Prefs.animationsOn) { Prefs.animationsOn = it }, bottom = 10)
        c.add(ctx.switchRow(null, "Animated background", "Turn off to save a little battery", Prefs.auroraOn) { Prefs.auroraOn = it }, bottom = 14)
        c.add(sectionLabel("Accent colour"), bottom = 4)
        c.add(ColorDots(ctx, false, Prefs.accent) { Prefs.accent = it }, bottom = 14)

        c.add(sectionLabel("This device"), bottom = 10)
        val f = GlassField(ctx, "Device name", Prefs.deviceName)
        c.add(f, bottom = 10)
        c.add(GlassButton(ctx, "Save name") {
            if (f.text.isNotEmpty()) { Prefs.deviceName = f.text; com.unicosystem.app.core.net.Hub.pushState(); host.toast("Saved — other devices see it after reconnecting") }
        }, bottom = 18)

        c.add(sectionLabel("Clipboard"), bottom = 10)
        c.add(ctx.switchRow(Icon.CLIPBOARD, "Send what I copy", "Automatically, to every linked device", Prefs.bool("clip_auto_send", true)) { Prefs.set("clip_auto_send", it) }, bottom = 10)
        c.add(ctx.switchRow(Icon.CLIPBOARD, "Apply what arrives", "Put it on this clipboard", Prefs.bool("clip_auto_apply", true)) { Prefs.set("clip_auto_apply", it) }, bottom = 10)
        c.add(ctx.switchRow(Icon.CLIPBOARD, "Capture in the background", "Briefly takes focus to read the clip. Needs 'Display over other apps'", Prefs.bool("clip_bg_capture", true)) { Prefs.set("clip_bg_capture", it) }, bottom = 18)

        c.add(sectionLabel("Screen sharing quality"), bottom = 10)
        val fpsOpts = listOf(30, 60, 90, 120)
        c.add(ChipRow(ctx, fpsOpts.map { "$it fps" }, fpsOpts.indexOf(Prefs.int("scr_fps", 60)).coerceAtLeast(1)) { Prefs.set("scr_fps", fpsOpts[it]) }, bottom = 10)
        val resOpts = listOf(720, 1080, 1440)
        c.add(ChipRow(ctx, resOpts.map { "${it}p" }, resOpts.indexOf(Prefs.int("scr_short", 1080)).coerceAtLeast(1)) { Prefs.set("scr_short", resOpts[it]) }, bottom = 10)
        c.add(ctx.sliderRow("Bitrate", 4f, 40f, Prefs.int("scr_mbps", 16).toFloat(), 1f, { "${it.toInt()} Mbit/s" }) { Prefs.set("scr_mbps", it.toInt()) }, bottom = 10)
        c.add(ctx.switchRow(Icon.SCREEN, "Let viewers touch my screen", "Applies to the next share", Prefs.bool("scr_allow_control", true)) { Prefs.set("scr_allow_control", it) }, bottom = 10)
        c.add(caption("The device that is being viewed still adapts quality to the Wi-Fi on its own. 90 / 120 fps only helps if the phone's screen runs at that rate."), bottom = 18)

        c.add(sectionLabel("Files"), bottom = 10)
        c.add(ctx.switchRow(Icon.HAND, "Hand gesture when sharing", "Open hand = ready, closed hand = send (needs the Air gestures module)", Prefs.bool("files_air", true)) { Prefs.set("files_air", it) }, bottom = 10)
    }
}
