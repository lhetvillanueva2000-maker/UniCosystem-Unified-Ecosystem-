package com.unicosystem.app.ui.kit

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.sp

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
/**
 * Default width for [add]: MATCH inside a vertical box, WRAP inside a horizontal row.
 * (v1 always used MATCH, which stretched every button / label that sat in a row.)
 */
const val AUTO = -3

/** Sets the text size in scaled sp (follows Settings -> Interface size). */
fun TextView.setTextSp(size: Float) = setTextSize(TypedValue.COMPLEX_UNIT_PX, size.sp)

fun Context.label(
    text: CharSequence, sp: Float = 15f, color: Int = Theme.TEXT, font: Typeface = Theme.regular, gravity: Int = Gravity.START
): TextView = TextView(this).apply {
    this.text = text
    setTextSp(sp)
    setTextColor(color)
    typeface = font
    this.gravity = gravity
    includeFontPadding = false
    setLineSpacing(0f, 1.12f)
}

fun Context.pageTitle(text: String) = label(text, 30f, Theme.TEXT, Theme.light)
fun Context.heading(text: String) = label(text, 18f, Theme.TEXT, Theme.medium)
fun Context.body(text: String) = label(text, 14f, Theme.TEXT2)
fun Context.caption(text: String) = label(text, 12f, Theme.TEXT3)
fun Context.sectionLabel(text: String) = label(text.uppercase(), 11f, Theme.TEXT3, Theme.medium).apply { letterSpacing = 0.12f }

fun Context.vbox(pad: Int = 0): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    setPadding(pad.dpi, pad.dpi, pad.dpi, pad.dpi)
}

fun Context.hbox(center: Boolean = true): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    if (center) gravity = Gravity.CENTER_VERTICAL
}

/** Adds [v] with margins (dp) and returns it. [w] defaults to [AUTO]. */
fun <T : View> LinearLayout.add(
    v: T, top: Number = 0, bottom: Number = 0, left: Number = 0, right: Number = 0,
    w: Int = AUTO, h: Int = WRAP, weight: Float = 0f
): T {
    val width = if (w == AUTO) (if (orientation == LinearLayout.HORIZONTAL) WRAP else MATCH) else w
    val lp = LinearLayout.LayoutParams(width, h, weight)
    lp.setMargins(left.dpi, top.dpi, right.dpi, bottom.dpi)
    addView(v, lp)
    return v
}

fun Context.spacer(dp: Number): View = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp.dpi) }
