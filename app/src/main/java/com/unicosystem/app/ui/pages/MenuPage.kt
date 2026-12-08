package com.unicosystem.app.ui.pages

import android.content.Context
import android.view.View
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.GlassRow

class MenuPage(ctx: Context) : Page(ctx) {
    private val scaffold = Scaffold(ctx, "Menu", "Everything else")
    override val view: View get() = scaffold

    init {
        fun item(icon: Icon, title: String, sub: String, make: () -> Page) {
            val r = GlassRow(ctx, icon, title, sub, com.unicosystem.app.ui.kit.IconView(ctx, Icon.CHEVRON, com.unicosystem.app.ui.kit.Theme.TEXT3, 18f))
            r.pressable = true
            r.setOnClickListener { host.push(make()) }
            scaffold.content.add(r, bottom = 10)
        }
        item(Icon.HAND, "Air gestures", "Hand control, offscreen mode, the Hand Tracking Lab") { GesturesPage(ctx) }
        item(Icon.DISPLAY, "Display & lock screen", "Always-on display, fingerprint target, lock screen") { DisplayPage(ctx) }
        item(Icon.WAVE, "Voice gestures", "Say a phrase, a drawn movement plays") { VoicePage(ctx) }
        item(Icon.MODULES, "Modules", "Every feature, one switch each") { ModulesPage(ctx) }
        item(Icon.BOLT, "Optimizer", "Clean memory, see what is heavy") { OptimizerPage(ctx) }
        item(Icon.SLIDERS, "Settings", "Themes, app lock, account, voice commands, widget") { SettingsPage(ctx) }
        item(Icon.SHIELD, "Setup", "Permissions and Shizuku") { SetupPage(ctx) }
        // developer mode only (Settings → General → tap the version 7 times)
        if (com.unicosystem.app.feature.account.DevMode.on) item(Icon.CHIP, "Diagnostics", "Log and version") { DiagnosticsPage(ctx) }
    }
}
