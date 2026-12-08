package com.unicosystem.app.feature.udf

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.graphics.PixelFormat
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.dp
import com.unicosystem.app.service.UniAccessibilityService

/**
 * The fingerprint target drawn ON the real lock screen.
 *
 * Before 2.3 it was a small activity shown over the lock screen; Android then treats the lock screen
 * as covered ("occluded") and hides it, so you saw the target on an empty background. Now it is an
 * accessibility overlay: a window exactly the size of the target, layered above the real lock screen,
 * which stays visible and usable around it. It needs UniCosystem's accessibility service (already
 * used for gestures and Handoff); without it, the old window is used.
 */
object UdfOverlay {
    private var view: FingerprintView? = null
    private var wm: WindowManager? = null
    val showing: Boolean get() = view != null

    /** Shows (or refreshes) the target. False when the accessibility service isn't on. */
    fun show(test: Boolean = false): Boolean {
        val svc = UniAccessibilityService.instance ?: return false
        view?.let { update(svc); return true }
        return try {
            val w = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val dm = svc.resources.displayMetrics
            val size = UdfConfig.sizeDp.dp.toInt()
            val fp = FingerprintView(svc)
            UdfConfig.apply(fp)
            fp.onTap = { if (!test) UdfController.handleTap(svc, fp) }
            val lp = WindowManager.LayoutParams(
                size, size + 22.dp.toInt(),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.TOP or Gravity.START
            lp.x = (dm.widthPixels * UdfConfig.xPct / 100f - size / 2f).toInt()
            lp.y = (dm.heightPixels * UdfConfig.yPct / 100f - size / 2f).toInt()
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            lp.title = "UniCosystem fingerprint target"
            w.addView(fp, lp)
            view = fp; wm = w
            update(svc)
            true
        } catch (t: Throwable) { Diag.err("udf", "overlay", t); false }
    }

    fun update(ctx: Context) {
        view?.locked = !UdfController.faceUnlocked(ctx)
    }

    val target: FingerprintView? get() = view

    fun hide() {
        val v = view ?: return
        view = null
        try { wm?.removeView(v) } catch (_: Throwable) {}
        wm = null
    }
}

/**
 * Unlocks after the face scan passed: Android only lets an activity ask to dismiss the lock screen,
 * so this invisible one does it and closes. Not exported.
 */
class UdfUnlockActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setShowWhenLocked(true)
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        try {
            km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() { UdfController.closeOverlays(); finish() }
                override fun onDismissError() { finish() }
                override fun onDismissCancelled() { finish() }
            })
        } catch (t: Throwable) { Diag.err("udf", "dismiss", t); finish() }
        window.decorView.postDelayed({ if (!isFinishing) finish() }, 4000)
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}
