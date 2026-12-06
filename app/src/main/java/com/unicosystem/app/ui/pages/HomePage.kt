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
import com.unicosystem.app.ui.MainActivity
import com.unicosystem.app.ui.kit.FlowGrid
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
    private val count: TextView = label("0", 52f, Theme.TEXT, Theme.light)
    private val countLabel: TextView = label("devices linked", 14f, Theme.TEXT2)
    private val stateLabel: TextView = label("", 13f, Theme.TEXT3)
    private val ram = stat("RAM")
    private val cpu = stat("CPU")
    private val bat = stat("Battery")
    private val thermal = stat("Thermal")
    private val setupHolder = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val handoffHolder = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val handoffListener: () -> Unit = { Ui.post { if (live) buildHandoff() } }
    private var live = false

    private val hubListener = object : Hub.Listener { override fun onPeersChanged() { refresh() } }
    private val privListener: () -> Unit = { refresh() }

    private fun stat(name: String): Pair<TextView, TextView> =
        label("–", 18f, Theme.TEXT, Theme.medium) to label(name, 11.5f, Theme.TEXT3)

    init {
        val c = scaffold.content
        // hero
        val hero = GlassPanel(ctx).apply { cornerDp = 28f; tint = Theme.accent }
        val hv = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(20.dpi, 18.dpi, 20.dpi, 18.dpi) }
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
        btns.add(GlassButton(ctx, "Connections", primary = true) { host.selectTab(MainActivity.TAB_DEVICES) }, w = 0, weight = 1f, right = 10)
        btns.add(GlassButton(ctx, "Modules") { host.push(ModulesPage(ctx)) }, w = 0, weight = 1f)
        hv.add(btns, top = 16)
        hero.addView(hv, FrameLayout.LayoutParams(-1, -2))
        c.add(hero, bottom = 16)

        c.add(setupHolder)
        c.add(handoffHolder)

        // quick actions
        c.add(sectionLabel("Quick actions"), bottom = 10)
        // a wrapping grid: 2 columns on a phone, 3-4 on a tablet or in landscape
        val grid = FlowGrid(ctx, minCellDp = 148, maxCols = 4)
        grid.addView(tile(Icon.CLIPBOARD, "Send clipboard") {
            if (Hub.peers().isEmpty()) host.toast("No linked devices yet")
            else if (!ClipboardSync.sendCurrentNow()) host.toast("Copy something first")
            else host.toast("Sent")
        })
        grid.addView(tile(Icon.SCREEN, "View a screen") {
            pickDevice(ctx, host, "View which screen?") { ScreenViewer.request(it) }
        })
        grid.addView(tile(Icon.FILES, "Send files") {
            pickDevice(ctx, host, "Send to…") { host.pickFiles(it) }
        })
        grid.addView(tile(Icon.CONTROL, "Control a device") { host.selectTab(MainActivity.TAB_CONTROL) })
        grid.addView(tile(Icon.LOCATION, "Find a device") { host.push(FindPage(ctx)) })
        grid.addView(tile(Icon.TOOLS, "All tools") { host.selectTab(MainActivity.TAB_TOOLS) })
        grid.addView(tile(Icon.HAND, "Gestures Studio") { host.push(GesturesPage(ctx)) })
        grid.addView(tile(Icon.BOLT, "Clean memory") {
            host.toast("Cleaning…")
            Optimizer.clean(ctx, 2) { host.toast(it) }
        })
        c.add(grid, bottom = 18)

        // pulse
        c.add(sectionLabel("System pulse"), bottom = 10)
        val pulse = GlassPanel(ctx).apply { cornerDp = 24f }
        val pr = LinearLayout(ctx).apply { setPadding(8.dpi, 14.dpi, 8.dpi, 14.dpi) }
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
        val p = GlassPanel(ctx).apply { cornerDp = 22f; pressable = true; setOnClickListener { click() } }
        val col = vbox()
        col.setPadding(14.dpi, 14.dpi, 14.dpi, 14.dpi)
        col.add(IconView(ctx, icon, Theme.TEXT, 22f, animated = true), w = 30.dpi, h = 30.dpi)
        col.add(label(title, 14f, Theme.TEXT, Theme.medium), top = 10)
        p.addView(col, FrameLayout.LayoutParams(-1, -2))
        return p
    }

    private fun shizukuText(): String = when (Priv.state) {
        Priv.State.READY -> "Running · live touch, cleanup and some toggles"
        Priv.State.CONNECTING -> "Connecting…"
        Priv.State.NEEDS_PERMISSION -> "Needs your OK · tap to set up"
        Priv.State.NOT_RUNNING -> "Installed but not running · optional"
        Priv.State.NOT_INSTALLED -> "Not installed · optional, adds live touch + cleanup (not root)"
    }

    private fun refresh() {
        Ui.post {
            val n = Hub.peers().size
            count.text = n.toString()
            countLabel.text = if (n == 1) "device linked" else "devices linked"
            stateLabel.text = if (EcosystemService.running) "● Online" else "○ Offline"
            stateLabel.setTextColor(if (EcosystemService.running) Theme.GOOD else Theme.TEXT3)
            buildSetupCard()
            buildHandoff()
        }
    }

    /** "Continue where you left off": what you were doing on your other devices (Handoff). */
    private fun buildHandoff() {
        handoffHolder.removeAllViews()
        val items = com.unicosystem.app.feature.handoff.Handoff.available().take(4)
        if (items.isEmpty()) return
        handoffHolder.add(sectionLabel("Continue where you left off"), bottom = 10)
        for ((p, a) in items) {
            val ho = com.unicosystem.app.feature.handoff.Handoff
            val icon = when (a.kind) { ho.WEB -> Icon.LINK; ho.NOTE -> Icon.PEN; ho.VIDEO -> Icon.PLAY; else -> Icon.MUSIC }
            val sub = "${ho.label(a.kind)} on ${p.peerName}" + (if (a.app.isNotEmpty()) " · ${a.app}" else "") +
                " · " + android.text.format.DateUtils.getRelativeTimeSpanString(a.at, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS)
            val r = GlassRow(ctx, icon, a.title, sub, IconView(ctx, Icon.CHEVRON, Theme.TEXT3, 16f).also { it.layoutParams = LinearLayout.LayoutParams(18.dpi, 18.dpi) })
            r.titleView.maxLines = 2
            r.pressable = true
            r.setOnClickListener { host.toast(ho.continueHere(ctx, p.peerId, p.acts.indexOf(a).coerceAtLeast(0))); buildHandoff() }
            handoffHolder.add(r, bottom = 8)
        }
        handoffHolder.add(View(ctx), h = 8.dpi)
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
        com.unicosystem.app.feature.handoff.Handoff.listeners.add(handoffListener)
        refresh()
        pulseTick.run()
    }

    override fun onHide() {
        live = false
        Hub.listeners.remove(hubListener)
        Priv.listeners.remove(privListener)
        com.unicosystem.app.feature.handoff.Handoff.listeners.remove(handoffListener)
    }
}
