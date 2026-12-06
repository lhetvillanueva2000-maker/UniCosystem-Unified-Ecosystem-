package com.unicosystem.app.ui.pages

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.unicosystem.app.BuildInfo
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.optimizer.Optimizer
import com.unicosystem.app.core.shizuku.Priv
import com.unicosystem.app.feature.clipboard.ClipboardSync
import com.unicosystem.app.feature.screen.ScreenViewer
import com.unicosystem.app.service.EcosystemService
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.label

/** The control panel: ecosystem status, the two big entry points, quick actions and a live system pulse. */
class HomePage(ctx: Context) : Page(ctx) {
    private val scaffold = Scaffold(ctx, "UniCosystem", "One ecosystem, all your devices")
    override val view: View get() = scaffold
    private val count: TextView = label("0", 64f, Theme.TEXT, Theme.light)
    private val countLabel: TextView = label("devices linked", 15f, Theme.TEXT2)
    private val stateLabel: TextView = label("", 13f, Theme.TEXT3)
    private val ram = stat("RAM")
    private val cpu = stat("CPU")
    private val bat = stat("Battery")
    private val thermal = stat("Thermal")
    private val setupHolder = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private var live = false

    private val hubListener = object : Hub.Listener { override fun onPeersChanged() { refresh() } }
    private val privListener: () -> Unit = { refresh() }

    private fun stat(name: String): Pair<TextView, TextView> =
        label("–", 20f, Theme.TEXT, Theme.medium) to label(name, 12f, Theme.TEXT3)

    init {
        val c = scaffold.content
        // hero
        val hero = GlassPanel(ctx).apply { cornerDp = 32f; tint = Theme.accent }
        val hv = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(24.dpi, 22.dpi, 24.dpi, 22.dpi) }
        val top = hbox()
        val left = vbox()
        left.add(count)
        left.add(countLabel, top = 2)
        top.add(left, w = 0, weight = 1f)
        val right = vbox()
        right.gravity = Gravity.END
        right.add(stateLabel)
        top.add(right)
        hv.add(top)
        val btns = hbox()
        btns.add(GlassButton(ctx, "Connections", primary = true) { host.selectTab(1) }, w = 0, weight = 1f, right = 10)
        btns.add(GlassButton(ctx, "Modules") { host.push(ModulesPage(ctx)) }, w = 0, weight = 1f)
        hv.add(btns, top = 20)
        hero.addView(hv, FrameLayout.LayoutParams(-1, -2))
        c.add(hero, bottom = 16)

        c.add(setupHolder)

        // quick actions
        c.add(sectionLabel("Quick actions"), bottom = 10)
        val r1 = hbox()
        r1.add(tile(Icon.CLIPBOARD, "Send clipboard") {
            if (Hub.peers().isEmpty()) host.toast("No linked devices yet")
            else if (!ClipboardSync.sendCurrentNow()) host.toast("Copy something first")
            else host.toast("Sent")
        }, w = 0, weight = 1f, right = 10)
        r1.add(tile(Icon.SCREEN, "View a screen") {
            pickDevice(ctx, host, "View which screen?") { ScreenViewer.request(it) }
        }, w = 0, weight = 1f)
        c.add(r1, bottom = 10)
        val r2 = hbox()
        r2.add(tile(Icon.FILES, "Send files") {
            pickDevice(ctx, host, "Send to…") { host.pickFiles(it) }
        }, w = 0, weight = 1f, right = 10)
        r2.add(tile(Icon.BOLT, "Clean memory") {
            host.toast("Cleaning…")
            Optimizer.clean(ctx, 2) { host.toast(it) }
        }, w = 0, weight = 1f)
        c.add(r2, bottom = 18)

        // pulse
        c.add(sectionLabel("System pulse"), bottom = 10)
        val pulse = GlassPanel(ctx).apply { cornerDp = 26f }
        val pr = LinearLayout(ctx).apply { setPadding(10.dpi, 18.dpi, 10.dpi, 18.dpi) }
        for (s in listOf(ram, cpu, bat, thermal)) {
            val col = vbox()
            col.gravity = Gravity.CENTER_HORIZONTAL
            s.first.gravity = Gravity.CENTER
            s.second.gravity = Gravity.CENTER
            col.add(s.first)
            col.add(s.second, top = 4)
            pr.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        }
        pulse.addView(pr, FrameLayout.LayoutParams(-1, -2))
        c.add(pulse, bottom = 16)

        val sh = GlassRow(ctx, Icon.SHIELD, "Shizuku", shizukuText())
        sh.pressable = true
        sh.setOnClickListener { host.push(SetupPage(ctx)) }
        c.add(sh, bottom = 10, top = 0)
        c.add(label("UniCosystem ${BuildInfo.VERSION} · ${Prefs.deviceName}", 12f, Theme.TEXT3, gravity = Gravity.CENTER), top = 14)
    }

    private fun tile(icon: Icon, title: String, click: () -> Unit): GlassPanel {
        val p = GlassPanel(ctx).apply { cornerDp = 26f; pressable = true; setOnClickListener { click() } }
        val col = vbox()
        col.setPadding(18.dpi, 18.dpi, 18.dpi, 18.dpi)
        col.add(IconView(ctx, icon, Theme.TEXT, 26f), w = 36.dpi, h = 36.dpi)
        col.add(label(title, 15.5f, Theme.TEXT, Theme.medium), top = 12)
        p.addView(col, FrameLayout.LayoutParams(-1, -2))
        return p
    }

    private fun shizukuText(): String = when (Priv.state) {
        Priv.State.READY -> "Running · full control, silent permissions"
        Priv.State.CONNECTING -> "Connecting…"
        Priv.State.NEEDS_PERMISSION -> "Needs your OK · tap to set up"
        Priv.State.NOT_RUNNING -> "Installed but not running · optional"
        Priv.State.NOT_INSTALLED -> "Not installed · optional, adds live touch + cleanup"
    }

    private fun refresh() {
        Ui.post {
            val n = Hub.peers().size
            count.text = n.toString()
            countLabel.text = if (n == 1) "device linked" else "devices linked"
            stateLabel.text = if (EcosystemService.running) "● Online" else "○ Offline"
            stateLabel.setTextColor(if (EcosystemService.running) Theme.GOOD else Theme.TEXT3)
            buildSetupCard()
        }
    }

    private fun buildSetupCard() {
        setupHolder.removeAllViews()
        val miss = SetupPage.missing(ctx)
        if (miss > 0) {
            val r = GlassRow(ctx, Icon.SPARK, "Finish setup", "$miss thing${if (miss == 1) "" else "s"} left to switch on")
            r.tint = Theme.WARN
            r.pressable = true
            r.setOnClickListener { host.push(SetupPage(ctx)) }
            setupHolder.add(r, bottom = 16)
        }
    }

    private val pulseTick = object : Runnable {
        override fun run() {
            if (!live) return
            val t = Optimizer.snapshot(ctx)
            ram.first.text = "${t.ramFreeMb / 1024f}".take(3) + " GB"
            cpu.first.text = "${t.appCpuPct.toInt()}%"
            bat.first.text = if (t.batteryPct >= 0) "${t.batteryPct}%" else "–"
            thermal.first.text = t.thermal
            ram.second.text = "RAM free"
            cpu.second.text = "This app"
            Ui.postDelayed(2000) { run() }
        }
    }

    override fun onShow() {
        live = true
        Hub.listeners.add(hubListener)
        Priv.listeners.add(privListener)
        refresh()
        pulseTick.run()
    }

    override fun onHide() {
        live = false
        Hub.listeners.remove(hubListener)
        Priv.listeners.remove(privListener)
    }
}
