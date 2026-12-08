package com.unicosystem.app.feature.udf

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.shizuku.Priv
import com.unicosystem.app.feature.aod.AodActivity

/**
 * The rule that makes the fingerprint target honest: it only unlocks the phone after the FACE scan
 * already authenticated you. `isDeviceLocked == false` while the lock screen is still showing is
 * exactly the "face recognised, waiting for swipe" state.
 */
object UdfController {
    fun keyguardShowing(ctx: Context): Boolean =
        (ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked

    fun faceUnlocked(ctx: Context): Boolean =
        !(ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isDeviceLocked

    fun handleTap(ctx: Context, view: FingerprintView) {
        if (!faceUnlocked(ctx)) {
            view.playFail("Face scan needed")
            return
        }
        view.playOk()
        Ui.postDelayed(420) { dismissKeyguard(ctx) }
    }

    private fun dismissKeyguard(ctx: Context) {
        val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val act = ctx as? Activity
        if (act == null) {
            // from the lock-screen overlay: a tiny invisible activity asks Android to unlock
            try {
                ctx.startActivity(android.content.Intent(ctx, UdfUnlockActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_NO_ANIMATION))
                return
            } catch (t: Throwable) { Diag.err("udf", "unlock activity", t) }
        }
        if (act != null) {
            try {
                km.requestDismissKeyguard(act, object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() { closeOverlays() }
                    override fun onDismissError() { shellDismiss(ctx) }
                    override fun onDismissCancelled() {}
                })
                return
            } catch (t: Throwable) { Diag.err("udf", "requestDismissKeyguard", t) }
        }
        shellDismiss(ctx)
    }

    private fun shellDismiss(ctx: Context) {
        if (Priv.isReady) Priv.execAsync("wm dismiss-keyguard", 3000) { closeOverlays() }
    }

    fun closeOverlays() {
        UdfOverlay.hide()
        UdfActivity.finishNow()
        AodActivity.finishNow()
    }
}
