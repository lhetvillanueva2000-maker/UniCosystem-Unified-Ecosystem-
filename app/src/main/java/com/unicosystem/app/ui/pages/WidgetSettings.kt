package com.unicosystem.app.ui.pages

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.widget.LinearLayout
import android.widget.ScrollView
import com.unicosystem.app.feature.shortcuts.ShortcutsGridWidget
import com.unicosystem.app.feature.shortcuts.WidgetItems
import com.unicosystem.app.feature.shortcuts.Widgets
import com.unicosystem.app.ui.AppHost
import com.unicosystem.app.ui.kit.ChipRow
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.SheetLayer
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.caption
import com.unicosystem.app.ui.kit.heading
import com.unicosystem.app.ui.kit.hbox
import com.unicosystem.app.ui.kit.sectionLabel
import com.unicosystem.app.ui.kit.vbox

/** Settings → Widget: what the "Shortcuts" home-screen widget shows (up to 8). */
object WidgetSettings {

    fun build(ctx: Context, host: AppHost, c: LinearLayout, refresh: () -> Unit) {
        c.add(ctx.sectionLabel("Shortcut widget"), bottom = 6)
        c.add(ctx.caption("Up to ${WidgetItems.MAX} buttons: shortcuts, UniCosystem actions, or any action on one of your devices. Make the widget 2 rows tall to see all 8. Long-press it on the home screen and choose Reconfigure (or Edit) to come back here."), bottom = 12)
        c.add(ChipRow(ctx, listOf("Smart", "Manual"), if (WidgetItems.smart) 0 else 1) { i ->
            val smart = i == 0
            if (smart != WidgetItems.smart) {
                // switching to Manual starts from what Smart was showing
                if (!smart && WidgetItems.manual.isEmpty()) WidgetItems.manual = WidgetItems.smartList().map { it.id }
                WidgetItems.smart = smart
                Widgets.refreshAll(ctx)
                refresh()
            }
        }, bottom = 10)

        if (WidgetItems.smart) {
            c.add(ctx.caption("Smart: fills itself with what you use most (from the widget, the app, voice and gestures). Recent use counts more. It updates as you go."), bottom = 10)
            for ((n, it) in WidgetItems.smartList().withIndex()) {
                val sc = WidgetItems.smartScore(it.id)
                val why = if (sc >= 0.5) "Used a lot lately" else "Suggested"
                c.add(GlassRow(ctx, it.icon, "${n + 1}. ${it.name}", why), bottom = 6)
            }
            c.add(GlassButton(ctx, "Forget what it learned") { WidgetItems.forget(); Widgets.refreshAll(ctx); refresh() }, w = -1, top = 8, bottom = 8)
        } else {
            c.add(ctx.caption("Manual: your picks, in this order. Tap one to move or remove it."), bottom = 10)
            val picks = WidgetItems.manual
            if (picks.isEmpty()) c.add(ctx.caption("Nothing picked yet."), bottom = 8)
            for ((n, id) in picks.withIndex()) {
                val it = WidgetItems.resolve(id)
                val r = GlassRow(ctx, it?.icon ?: Icon.CLOSE, "${n + 1}. ${it?.name ?: "Removed"}", it?.sub ?: "Its shortcut or device is gone", IconView(ctx, Icon.SLIDERS, Theme.TEXT3, 16f))
                r.pressable = true
                r.setOnClickListener { itemMenu(ctx, host, n, refresh) }
                c.add(r, bottom = 6)
            }
            if (picks.size < WidgetItems.MAX) c.add(GlassButton(ctx, "Add a button (${picks.size}/${WidgetItems.MAX})", primary = true) { picker(ctx, host, refresh) }, w = -1, top = 8, bottom = 8)
        }

        val m = AppWidgetManager.getInstance(ctx)
        val placed = runCatching { m.getAppWidgetIds(ComponentName(ctx, ShortcutsGridWidget::class.java)).size }.getOrDefault(0)
        c.add(ctx.caption(if (placed > 0) "On your home screen: $placed." else "Not on your home screen yet."), top = 6, bottom = 8)
        if (m.isRequestPinAppWidgetSupported) c.add(GlassButton(ctx, "Add the widget to the home screen") {
            runCatching { m.requestPinAppWidget(ComponentName(ctx, ShortcutsGridWidget::class.java), null, null) }
        }, w = -1, bottom = 18)
    }

    private fun itemMenu(ctx: Context, host: AppHost, index: Int, refresh: () -> Unit) {
        val list = WidgetItems.manual.toMutableList()
        val id = list.getOrNull(index) ?: return
        val s = SheetLayer.body(ctx)
        s.add(ctx.heading(WidgetItems.resolve(id)?.name ?: "Button"), bottom = 12)
        fun done(l: List<String>) { WidgetItems.manual = l; Widgets.refreshAll(ctx); host.sheets.dismiss(); refresh() }
        val row = ctx.hbox()
        row.add(GlassButton(ctx, "Move up") { if (index > 0) { list.add(index - 1, list.removeAt(index)); done(list) } }, w = 0, weight = 1f, right = 8)
        row.add(GlassButton(ctx, "Move down") { if (index < list.size - 1) { list.add(index + 1, list.removeAt(index)); done(list) } }, w = 0, weight = 1f)
        s.add(row, bottom = 8)
        s.add(GlassButton(ctx, "Remove", primary = true) { list.removeAt(index); done(list) }, w = -1)
        host.sheets.show(s)
    }

    private fun picker(ctx: Context, host: AppHost, refresh: () -> Unit) {
        val have = WidgetItems.manual.toSet()
        val s = SheetLayer.body(ctx)
        s.add(ctx.heading("Add a button"), bottom = 10)
        val sv = ScrollView(ctx)
        val col = ctx.vbox()
        sv.addView(col)
        var group = ""
        for (it in WidgetItems.all()) {
            if (it.id in have) continue
            if (it.group != group) { group = it.group; col.add(ctx.sectionLabel(group), top = 8, bottom = 6) }
            val r = GlassRow(ctx, it.icon, it.name, it.sub)
            r.pressable = true
            r.setOnClickListener { _ ->
                WidgetItems.manual = WidgetItems.manual + it.id
                Widgets.refreshAll(ctx)
                host.sheets.dismiss()
                refresh()
            }
            col.add(r, bottom = 6)
        }
        s.add(sv, h = (ctx.resources.displayMetrics.heightPixels * 0.62f).toInt())
        host.sheets.show(s, 0.9f)
    }
}
