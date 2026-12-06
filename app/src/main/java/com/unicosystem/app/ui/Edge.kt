package com.unicosystem.app.ui

import android.app.Activity
import android.content.Context
import android.view.View
import android.view.WindowInsets
import com.unicosystem.app.ui.kit.Insets

/**
 * Edge-to-edge helper: draws behind the system bars and records their size in [Insets].
 *
 * Some devices report zero insets for the first frames (or always, with certain launchers), which
 * made page titles slide under the status bar in v1. The status-bar height resource and the
 * display cutout are used as a floor.
 */
object Edge {
    fun statusBarHeight(ctx: Context): Int {
        val id = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) ctx.resources.getDimensionPixelSize(id) else (24 * ctx.resources.displayMetrics.density).toInt()
    }

    fun apply(a: Activity, root: View, onChange: () -> Unit = {}) {
        a.window.setDecorFitsSystemWindows(false)
        a.window.statusBarColor = 0
        a.window.navigationBarColor = 0
        a.window.isNavigationBarContrastEnforced = false
        a.window.attributes = a.window.attributes.also {
            it.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        val floorTop = statusBarHeight(a)
        if (Insets.top < floorTop) Insets.top = floorTop
        root.setOnApplyWindowInsetsListener { _, ins ->
            val bars = ins.getInsets(WindowInsets.Type.systemBars())
            val cut = ins.getInsets(WindowInsets.Type.displayCutout())
            val portrait = a.resources.displayMetrics.heightPixels >= a.resources.displayMetrics.widthPixels
            val top = maxOf(bars.top, cut.top)
            Insets.top = if (top > 0) top else if (portrait) floorTop else 0
            Insets.bottom = bars.bottom
            Insets.left = maxOf(bars.left, cut.left)
            Insets.right = maxOf(bars.right, cut.right)
            Insets.ime = ins.getInsets(WindowInsets.Type.ime()).bottom
            onChange()
            ins
        }
        root.requestApplyInsets()
    }
}
