package com.unicosystem.app.ui.kit

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.unicosystem.app.core.dpi

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.label(
    text: CharSequence, sp: Float = 15f, color: Int = Theme.TEXT, font: Typeface = Theme.regular, gravity: Int = Gravity.START
): TextView = TextView(this).apply {
    this.text = text
    textSize = sp
    setTextColor(color)
    typeface = font
    this.gravity = gravity
    includeFontPadding = false
    setLineSpacing(0f, 1.12f)
}

fun Context.pageTitle(text: String) = label(text, 36f, Theme.TEXT, Theme.light)
fun Context.heading(text: String) = label(text, 20f, Theme.TEXT, Theme.medium)
fun Context.body(text: String) = label(text, 15f, Theme.TEXT2)
fun Context.caption(text: String) = label(text, 12.5f, Theme.TEXT3)
fun Context.sectionLabel(text: String) = label(text.uppercase(), 11.5f, Theme.TEXT3, Theme.medium).apply { letterSpacing = 0.12f }

fun Context.vbox(pad: Int = 0): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    setPadding(pad.dpi, pad.dpi, pad.dpi, pad.dpi)
}

fun Context.hbox(center: Boolean = true): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    if (center) gravity = Gravity.CENTER_VERTICAL
}

/** Adds [v] with margins (dp) and returns it. */
fun <T : View> LinearLayout.add(
    v: T, top: Number = 0, bottom: Number = 0, left: Number = 0, right: Number = 0,
    w: Int = MATCH, h: Int = WRAP, weight: Float = 0f
): T {
    val lp = LinearLayout.LayoutParams(w, h, weight)
    lp.setMargins(left.dpi, top.dpi, right.dpi, bottom.dpi)
    addView(v, lp)
    return v
}

fun Context.spacer(dp: Number): View = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp.dpi) }
