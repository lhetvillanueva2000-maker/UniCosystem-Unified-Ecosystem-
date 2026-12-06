package com.unicosystem.app.ui.pages

import android.content.Context
import android.view.View
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.feature.gestures.GestureService
import com.unicosystem.app.feature.island.IslandController
import com.unicosystem.app.service.EcosystemService
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.add

/** Every feature as one on/off switch. */
class ModulesPage(ctx: Context) : Page(ctx) {
    private val scaffold = Scaffold(ctx, "Modules", "Switch features on or off. Details live in their own tabs.", back = { host.pop() })
    override val view: View get() = scaffold

    init {
        val c = scaffold.content
        fun mod(key: String, icon: Icon, title: String, sub: String, def: Boolean, needs: (() -> String?)? = null) {
            c.add(ctx.switchRow(icon, title, sub, Prefs.moduleOn(key, def)) { on ->
                if (on) {
                    val why = needs?.invoke()
                    if (why != null) host.toast(why)
                }
                Prefs.setModule(key, on)
                apply(key, on)
            }, bottom = 10)
        }
        mod(Prefs.Module.CLIPBOARD, Icon.CLIPBOARD, "Clipboard sync", "Copy here, paste on your other devices", true)
        mod(Prefs.Module.SCREEN, Icon.SCREEN, "Screen sharing & control", "Let your devices view and touch this screen", true)
        mod(Prefs.Module.FILES, Icon.FILES, "File sharing", "Receive files, show up in the Share sheet", true)
        mod(Prefs.Module.AIR, Icon.HAND, "Air gestures for sharing", "Open hand, then close it to send a file", false) {
            if (!Perms.camera(ctx)) "Camera permission is needed — see Setup" else null
        }
        mod(Prefs.Module.OFFSCREEN, Icon.HAND, "Offscreen air gestures", "Control the phone without touching it (camera stays on)", false) {
            if (!Perms.camera(ctx)) "Camera permission is needed — see Setup" else if (!Perms.canOverlay(ctx)) "Needs 'Display over other apps'" else null
        }
        mod(Prefs.Module.AOD, Icon.MOON, "Always-on display", "Clock, GIF and more on the lock screen", false) {
            if (!Perms.canOverlay(ctx)) "Works best with 'Display over other apps' — see Setup" else null
        }
        mod(Prefs.Module.UDF, Icon.FINGERPRINT, "Fingerprint target", "On-screen fingerprint that unlocks after the face scan", false)
        mod(Prefs.Module.ISLAND, Icon.ISLAND, "Dynamic Island", "Live activities at the top of the screen", false) {
            if (!Perms.canOverlay(ctx)) "Needs 'Display over other apps' — see Setup" else null
        }
        c.add(ctx.switchRow(Icon.LINK, "Connect automatically", "Re-link paired devices when they appear", Prefs.bool("autoConnect", true)) { Prefs.set("autoConnect", it) }, bottom = 10)
        c.add(ctx.switchRow(Icon.BOLT, "Start with the phone", "Run the ecosystem after a restart", Prefs.bool("autostart", true)) { Prefs.set("autostart", it) }, bottom = 10)
    }

    private fun apply(key: String, on: Boolean) {
        when (key) {
            Prefs.Module.ISLAND -> if (on) IslandController.start(ctx) else IslandController.stop()
            Prefs.Module.OFFSCREEN -> if (on) GestureService.start(ctx) else GestureService.stop(ctx)
        }
        EcosystemService.syncModules(ctx)
        com.unicosystem.app.core.net.Hub.pushState()
    }
}
