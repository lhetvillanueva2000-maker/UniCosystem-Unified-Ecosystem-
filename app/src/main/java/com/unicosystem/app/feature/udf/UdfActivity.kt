package com.unicosystem.app.feature.udf

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import com.unicosystem.app.core.dp

/**
 * A tiny see-through window over the lock screen that holds only the fingerprint target, so the
 * rest of the lock screen stays fully usable.
 */
class UdfActivity : Activity() {
    private lateinit var fp: FingerprintView

    companion object {
        @Volatile var instance: UdfActivity? = null
        val visible: Boolean get() = instance != null
        fun finishNow() { instance?.finish() }
        fun refresh() { instance?.runOnUiThread { instance?.update() } }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        instance = this
        setShowWhenLocked(true)
        window.setDecorFitsSystemWindows(false)
        val dm = resources.displayMetrics
        val size = UdfConfig.sizeDp.dp.toInt()
        val h = size + 22.dp.toInt()
        window.setBackgroundDrawableResource(android.R.color.transparent)
        window.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        )
        val lp = window.attributes
        lp.gravity = Gravity.TOP or Gravity.START
        lp.width = size
        lp.height = h
        lp.x = (dm.widthPixels * UdfConfig.xPct / 100f - size / 2f).toInt()
        lp.y = (dm.heightPixels * UdfConfig.yPct / 100f - size / 2f).toInt()
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        window.attributes = lp

        fp = FingerprintView(this)
        UdfConfig.apply(fp)
        fp.onTap = { UdfController.handleTap(this, fp) }
        setContentView(fp)
        update()
    }

    fun update() {
        fp.locked = !UdfController.faceUnlocked(this)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }
}
