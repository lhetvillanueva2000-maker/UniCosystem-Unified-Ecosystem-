package com.unicosystem.app.ui.pages

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.ui.AppHost
import com.unicosystem.app.ui.DeviceIcons
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.GlassSlider
import com.unicosystem.app.ui.kit.GlassSwitch
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.SheetLayer
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.body
import com.unicosystem.app.ui.kit.caption
import com.unicosystem.app.ui.kit.heading
import com.unicosystem.app.ui.kit.label

fun Context.switchRow(icon: Icon?, title: String, sub: String?, initial: Boolean, onChange: (Boolean) -> Unit): GlassRow {
    val sw = GlassSwitch(this)
    sw.set(initial)
    sw.onChange = onChange
    val row = GlassRow(this, icon, title, sub, sw)
    row.pressable = true
    row.setOnClickListener { sw.set(!sw.checked, true); sw.onChange?.invoke(sw.checked) }
    return row
}

/** Title + current value on one line, slider underneath, inside a glass card. */
fun Context.sliderRow(title: String, min: Float, max: Float, value: Float, step: Float, fmt: (Float) -> String, onChange: (Float) -> Unit): GlassPanel {
    val p = GlassPanel(this).apply { cornerDp = 22f }
    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(18.dpi, 14.dpi, 18.dpi, 8.dpi) }
    val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    val t = label(title, 15.5f, Theme.TEXT, Theme.medium)
    val v = label(fmt(value), 14f, Theme.TEXT2)
    head.add(t, w = 0, weight = 1f)
    head.add(v)
    col.add(head)
    val s = GlassSlider(this, min, max, step)
    s.value = value
    s.format = fmt
    s.onChange = { x, _ -> v.text = fmt(x); onChange(x) }
    col.add(s, top = 4)
    p.addView(col, FrameLayout.LayoutParams(-1, -2))
    return p
}

/** Bottom sheet that lists linked devices and calls [onPick] for the chosen one. */
fun pickDevice(ctx: Context, host: AppHost, title: String, onPick: (PeerLink) -> Unit) {
    val peers = Hub.peers()
    if (peers.isEmpty()) { host.toast("No linked devices yet — open Connections"); return }
    if (peers.size == 1) { onPick(peers[0]); return }
    val s = SheetLayer.body(ctx)
    s.add(ctx.heading(title), bottom = 14)
    for (p in peers) {
        val r = GlassRow(ctx, DeviceIcons.iconFor(p.info), p.peerName, p.remoteIp)
        r.pressable = true
        r.setOnClickListener { host.sheets.dismiss(); onPick(p) }
        s.add(r, bottom = 10)
    }
    host.sheets.show(s)
}

fun Context.note(text: String): View = caption(text)

fun Context.primaryButton(text: String, onClick: () -> Unit) = GlassButton(this, text, primary = true, onClick = onClick)
