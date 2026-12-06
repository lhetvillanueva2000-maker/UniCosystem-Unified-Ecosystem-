package com.unicosystem.app.ui

import android.app.Activity
import android.graphics.Canvas
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.unicosystem.app.core.Metrics
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.dpi
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.Insets
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.vbox

/** Base for small see-through windows (share sheet, permission prompts): a glass panel on a dim scrim. */
abstract class OverlayActivity : Activity() {
    protected lateinit var root: FrameLayout
    protected lateinit var panel: GlassPanel
    protected lateinit var body: android.widget.LinearLayout
    protected var dismissOnScrim = true

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.setDecorFitsSystemWindows(false)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        root = object : FrameLayout(this) {
            override fun dispatchDraw(c: Canvas) {
                c.drawColor(Theme.withAlpha(0xFF000000.toInt(), 0.52f))
                super.dispatchDraw(c)
            }
        }
        root.setWillNotDraw(false)
        root.setOnApplyWindowInsetsListener { _, ins ->
            val bars = ins.getInsets(android.view.WindowInsets.Type.systemBars())
            Insets.top = bars.top; Insets.bottom = bars.bottom
            (panel.layoutParams as FrameLayout.LayoutParams).bottomMargin = 12.dpi + bars.bottom
            panel.requestLayout()
            ins
        }
        root.setOnTouchListener { _, e ->
            if (dismissOnScrim && e.actionMasked == MotionEvent.ACTION_UP) finish()
            true
        }
        panel = object : GlassPanel(this) {
            override fun onMeasure(w: Int, h: Int) {
                // keep the panel phone-sized on tablets and in landscape
                val maxW = Metrics.MAX_SHEET_DP.dp.toInt()
                val ww = if (MeasureSpec.getSize(w) > maxW) MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.EXACTLY) else w
                val maxH = (resources.displayMetrics.heightPixels * 0.9f).toInt()
                super.onMeasure(ww, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
            }
        }.apply { cornerDp = 30f; density = 2.2f; setOnTouchListener { _, _ -> true } }
        body = vbox().apply { setPadding(20.dpi, 20.dpi, 20.dpi, 20.dpi) }
        // scrolls when the content is taller than the screen (camera + device list on small phones)
        val scroll = android.widget.ScrollView(this).apply { overScrollMode = View.OVER_SCROLL_NEVER; isVerticalScrollBarEnabled = false }
        scroll.addView(body, android.view.ViewGroup.LayoutParams(-1, -2))
        panel.addView(scroll, FrameLayout.LayoutParams(-1, -2))
        val lp = FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        lp.setMargins(12.dpi, 0, 12.dpi, 12.dpi)
        root.addView(panel, lp)
        setContentView(root)
        panel.translationY = 600f
        panel.alpha = 0f
        panel.post {
            panel.animate().translationY(0f).alpha(1f).setDuration(if (Theme.liquid) 520 else 320)
                .setInterpolator(if (Theme.liquid) android.view.animation.OvershootInterpolator(0.9f) else android.view.animation.DecelerateInterpolator(2f)).start()
        }
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(0, android.R.anim.fade_out)
    }
}
