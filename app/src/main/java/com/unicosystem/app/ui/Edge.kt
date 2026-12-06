package com.unicosystem.app.ui

import android.app.Activity
import android.view.View
import android.view.WindowInsets
import com.unicosystem.app.ui.kit.Insets

/** Edge-to-edge helper: draws behind the system bars and records their size in [Insets]. */
object Edge {
    fun apply(a: Activity, root: View, onChange: () -> Unit = {}) {
        a.window.setDecorFitsSystemWindows(false)
        a.window.statusBarColor = 0
        a.window.navigationBarColor = 0
        a.window.isNavigationBarContrastEnforced = false
        root.setOnApplyWindowInsetsListener { _, ins ->
            val b = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            Insets.top = b.top
            Insets.bottom = b.bottom
            Insets.ime = ins.getInsets(WindowInsets.Type.ime()).bottom
            onChange()
            ins
        }
        root.requestApplyInsets()
    }
}
