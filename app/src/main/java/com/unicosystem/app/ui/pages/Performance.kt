package com.unicosystem.app.ui.pages

import android.content.Context
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.optimizer.Optimizer
import com.unicosystem.app.ui.kit.ChipRow
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.caption
import com.unicosystem.app.ui.kit.label
import com.unicosystem.app.ui.kit.sectionLabel

/**
 * Profile chips (Minimal / Balance / Performance / Custom), the three tappable stage cards that
 * explain what each stage does to RAM, CPU and battery, and the custom sliders. Shared by the AOD
 * and the fingerprint screens: only [prefix] ("aod" / "udf") differs.
 */
fun Context.performanceSection(prefix: String, onChange: () -> Unit): LinearLayout {
    val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    root.add(sectionLabel("Performance"), bottom = 10)
    val custom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val cards = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    fun profile() = com.unicosystem.app.core.Prefs.int("${prefix}_profile", Optimizer.PROFILE_BALANCE)

    fun buildCards() {
        cards.removeAllViews()
        val active = Optimizer.stageOf(prefix)
        for (st in Optimizer.stages) {
            val card = GlassPanel(this).apply { cornerDp = 24f; pressable = true; density = if (st.id == active) 1.5f else 1f; if (st.id == active) tint = Theme.accent }
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20.dpi, 16.dpi, 20.dpi, 16.dpi) }
            val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            head.add(label(st.title, 17f, Theme.TEXT, Theme.medium), w = 0, weight = 1f)
            head.add(label(if (st.id == active) "Active" else "Tap for details", 12.5f, if (st.id == active) Theme.GOOD else Theme.TEXT3, Theme.medium))
            col.add(head)
            col.add(caption(st.tagline), top = 4)
            val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = android.view.View.GONE }
            fun line(k: String, v: String) {
                details.add(label(k, 11.5f, Theme.accent, Theme.medium).also { it.letterSpacing = 0.1f }, top = 12)
                details.add(label(v, 14f, Theme.TEXT2), top = 3)
            }
            line("RAM", st.ram); line("CPU", st.cpu); line("BATTERY", st.battery)
            col.add(details)
            card.addView(col, FrameLayout.LayoutParams(-1, -2))
            card.setOnClickListener {
                val open = details.visibility == android.view.View.VISIBLE
                details.visibility = if (open) android.view.View.GONE else android.view.View.VISIBLE
                if (!open) {
                    // second tap on an open card is "use this stage"; first tap only reveals the details
                }
            }
            cards.add(card, bottom = 10)
        }
    }

    fun buildCustom() {
        custom.removeAllViews()
        if (profile() != Optimizer.PROFILE_CUSTOM) return
        val base = Optimizer.tuning(Optimizer.stageOf(prefix))
        custom.add(caption("Custom starts from a stage and lets you override the numbers."), bottom = 10)
        custom.add(ChipRow(this, Optimizer.stages.map { it.title }, com.unicosystem.app.core.Prefs.int("${prefix}_c_stage", Optimizer.BALANCE)) {
            com.unicosystem.app.core.Prefs.set("${prefix}_c_stage", it); buildCards(); buildCustom(); onChange()
        }, bottom = 10)
        val t = Optimizer.resolve(prefix)
        custom.add(sliderRow("Brightness", 0.4f, 25f, t.brightness * 100f, 0.1f, { String.format("%.1f%%", it) }) {
            com.unicosystem.app.core.Prefs.set("${prefix}_c_bright", it); onChange()
        }, bottom = 10)
        if (prefix == "aod") {
            custom.add(caption("Clock refresh"), bottom = 6)
            val ticks = listOf(250, 1000, 60000)
            custom.add(ChipRow(this, listOf("250 ms", "1 second", "1 minute"), ticks.indexOf(t.tickMs.toInt()).coerceAtLeast(1)) {
                com.unicosystem.app.core.Prefs.set("${prefix}_c_tick", ticks[it]); onChange()
            }, bottom = 10)
            custom.add(sliderRow("GIF frame rate", 4f, 30f, t.gifFps.toFloat(), 1f, { "${it.toInt()} fps" }) {
                com.unicosystem.app.core.Prefs.set("${prefix}_c_gifps", it.toInt()); onChange()
            }, bottom = 10)
            custom.add(sliderRow("Move content every", 20f, 180f, t.pixelShiftSec.toFloat(), 5f, { "${it.toInt()} s" }) {
                com.unicosystem.app.core.Prefs.set("${prefix}_c_shift", it.toInt()); onChange()
            }, bottom = 10)
        } else {
            custom.add(sliderRow("Animation smoothness", 10f, 60f, t.udfAnimFps.toFloat(), 5f, { "${it.toInt()} fps" }) {
                com.unicosystem.app.core.Prefs.set("${prefix}_c_udffps", it.toInt()); onChange()
            }, bottom = 10)
        }
        @Suppress("UNUSED_VARIABLE") val unused = base
    }

    val names = Optimizer.profileNames
    root.add(ChipRow(this, names, profile().coerceIn(0, 3)) {
        com.unicosystem.app.core.Prefs.set("${prefix}_profile", it)
        buildCards(); buildCustom(); onChange()
    }, bottom = 12)
    buildCards()
    root.add(cards)
    buildCustom()
    root.add(custom)
    return root
}
