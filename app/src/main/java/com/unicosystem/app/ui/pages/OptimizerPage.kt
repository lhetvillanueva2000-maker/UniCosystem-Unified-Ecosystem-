package com.unicosystem.app.ui.pages

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.optimizer.Optimizer
import com.unicosystem.app.core.shizuku.Priv
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.add

/** Clean memory and see what is using it. The deep parts need Shizuku. */
class OptimizerPage(ctx: Context) : Page(ctx) {
    private val scaffold = Scaffold(ctx, "Optimizer", "Free memory, find the heavy apps", back = { host.pop() })
    override val view: View get() = scaffold
    private val top = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val status = caption("")

    init {
        val c = scaffold.content
        c.add(status, bottom = 14)
        c.add(GlassButton(ctx, "Quick clean · background apps", primary = true) { run(1) }, bottom = 10)
        c.add(GlassButton(ctx, "Deep clean · apps and caches") { run(2) }, bottom = 6)
        c.add(caption(if (Priv.isReady) "Shizuku is connected: cleaning is system-wide." else "Without Shizuku only this app's memory can be released. Start Shizuku for the real thing."), bottom = 18)
        c.add(sectionLabel("Heaviest apps"), bottom = 10)
        c.add(top)
        refresh()
    }

    private fun run(level: Int) {
        status.text = "Cleaning…"
        Optimizer.clean(ctx, level) { status.text = it; refresh() }
    }

    private fun refresh() {
        val t = Optimizer.snapshot(ctx)
        status.text = "RAM free ${t.ramFreeMb} of ${t.ramTotalMb} MB · battery ${t.batteryTempC}°C · ${t.thermal}"
        top.removeAllViews()
        if (!Priv.isReady) { top.add(caption("The list of memory users needs Shizuku.")); return }
        Optimizer.topMemory(8) { list ->
            top.removeAllViews()
            if (list.isEmpty()) top.add(caption("Nothing to show."))
            for ((name, mb) in list) top.add(GlassRow(ctx, Icon.CHIP, name.substringAfterLast('.').ifEmpty { name }, "$name · $mb MB"), bottom = 10)
        }
    }

    override fun onShow() { Ui.post { refresh() } }
}
