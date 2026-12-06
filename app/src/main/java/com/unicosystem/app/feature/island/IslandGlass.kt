package com.unicosystem.app.feature.island

import android.app.Dialog
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.annotation.TargetApi
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.dpRaw
import java.util.function.Consumer

/**
 * The body of the glass looks: a window under the island that blurs whatever is behind it
 * ([Window.setBackgroundBlurRadius], Android 12+). Android takes the blur region from the window's
 * bounds and the corner radius of its background, so this window is moved and resized to follow
 * the island's shape while it animates. When the phone can't blur (Android 11, battery saver, or
 * the maker turned cross-window blur off) [show] returns false and the island draws a tinted glass
 * body itself.
 */
class IslandGlass(private val ctx: Context, private val type: Int, private val onLost: () -> Unit) {
    private var dialog: Dialog? = null
    private var lastKey = ""
    private var blurListener: Consumer<Boolean>? = null
    val active: Boolean get() = dialog != null

    private fun tint(): Int = if (IslandConfig.look == IslandConfig.LOOK_LIQUID) 0x47121218 else 0x8C1A1A20.toInt()

    private fun radiusPx(): Int {
        val b = IslandConfig.blur.coerceIn(0, 100)
        val dp = if (IslandConfig.look == IslandConfig.LOOK_LIQUID) 2f + b * 0.12f else 10f + b * 0.3f
        return dp.dpRaw.toInt().coerceAtLeast(1)
    }

    private fun bg(r: Float): GradientDrawable = GradientDrawable().apply { setColor(tint()); cornerRadius = r }

    /** Adds the window. Call before the island's own window is added so it sits underneath. */
    fun show(): Boolean {
        if (Build.VERSION.SDK_INT < 31) return false
        return show31()
    }

    @TargetApi(31)
    private fun show31(): Boolean {
        val wm = ctx.getSystemService(WindowManager::class.java) ?: return false
        if (!wm.isCrossWindowBlurEnabled) return false
        return try {
            val d = Dialog(ctx, android.R.style.Theme_Translucent_NoTitleBar)
            d.requestWindowFeature(Window.FEATURE_NO_TITLE)
            d.setCancelable(false)
            val w = d.window ?: return false
            w.setType(type)
            w.setBackgroundDrawable(bg(10f.dpRaw))
            w.setDimAmount(0f)
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
            val p = w.attributes
            p.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            p.width = 1; p.height = 1
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            p.windowAnimations = 0
            p.title = "UniIslandGlass"
            w.attributes = p
            d.setContentView(View(ctx))
            d.show()
            w.setBackgroundBlurRadius(radiusPx())
            dialog = d
            val l = Consumer<Boolean> { on -> if (!on) { hide(); onLost() } }
            wm.addCrossWindowBlurEnabledListener(l)
            blurListener = l
            true
        } catch (t: Throwable) {
            Diag.err("island", "glass window", t)
            hide()
            false
        }
    }

    /** Moves the glass to a rectangle given relative to the top centre of the screen. */
    fun place(dx: Int, y: Int, w: Int, h: Int, radius: Float, visible: Boolean) {
        val d = dialog ?: return
        val win = d.window ?: return
        val r = radius.coerceAtMost(minOf(w, h) / 2f)
        val key = "$dx,$y,$w,$h,${r.toInt()},$visible,${radiusPx()},${IslandConfig.look}"
        if (key == lastKey) return
        lastKey = key
        try {
            if (!visible || w < 2 || h < 2) { win.decorView.visibility = View.INVISIBLE; return }
            win.decorView.visibility = View.VISIBLE
            val p = win.attributes
            if (p.x != dx || p.y != y || p.width != w || p.height != h) {
                p.x = dx; p.y = y; p.width = w; p.height = h
                win.attributes = p
            }
            win.setBackgroundDrawable(bg(r))
            if (Build.VERSION.SDK_INT >= 31) win.setBackgroundBlurRadius(radiusPx())
        } catch (_: Throwable) {}
    }

    fun hide() {
        val d = dialog ?: return
        dialog = null
        lastKey = ""
        if (Build.VERSION.SDK_INT >= 31) blurListener?.let { l ->
            try { ctx.getSystemService(WindowManager::class.java)?.removeCrossWindowBlurEnabledListener(l) } catch (_: Throwable) {}
        }
        blurListener = null
        try { d.dismiss() } catch (_: Throwable) {}
    }
}
