package com.unicosystem.app.ui.pages

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.View
import com.unicosystem.app.BuildInfo
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.shizuku.Priv
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add

/** Connection log and version info, for when something does not link. */
class DiagnosticsPage(ctx: Context) : Page(ctx) {
    private val scaffold = Scaffold(ctx, "Diagnostics", "What the app has been doing", back = { host.pop() })
    override val view: View get() = scaffold
    private val logView = label("", 11.5f, Theme.TEXT2, Theme.mono)

    init {
        val c = scaffold.content
        c.add(body("UniCosystem ${BuildInfo.VERSION} · device ${Prefs.deviceName}\nid ${Prefs.deviceId.take(8)}… · port ${Hub.PORT}\nShizuku: ${Priv.state}\nAndroid ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})"), bottom = 16)
        val card = GlassPanel(ctx).apply { cornerDp = 22f }
        logView.setPadding(16.dpi, 14.dpi, 16.dpi, 14.dpi)
        card.addView(logView)
        c.add(card, bottom = 14)
        val row = hbox()
        row.add(GlassButton(ctx, "Refresh") { load() }, w = 0, weight = 1f, right = 10)
        row.add(GlassButton(ctx, "Copy log", primary = true) {
            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("UniCosystem log", Diag.dump()))
            host.toast("Copied")
        }, w = 0, weight = 1f)
        c.add(row)
        load()
    }

    private fun load() { logView.text = Diag.dump().ifEmpty { "(empty)" } }
    override fun onShow() { load() }
}
