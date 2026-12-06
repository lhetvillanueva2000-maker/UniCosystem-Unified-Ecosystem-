package com.unicosystem.app.feature.aod

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import com.unicosystem.app.core.optimizer.Optimizer

/**
 * Full-screen black "always on" surface. It turns the screen on, keeps it on at a very low
 * brightness and shows over the lock screen. Touch anywhere to leave (the lock screen is then visible).
 */
class AodActivity : Activity() {
    private lateinit var aod: AodView
    private val handler = Handler(Looper.getMainLooper())

    companion object {
        const val EXTRA_AUTOCLOSE = "autoclose"
        @Volatile var instance: AodActivity? = null
        val visible: Boolean get() = instance != null
        fun finishNow() { instance?.finish() }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        instance = this
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setDecorFitsSystemWindows(false)
        window.attributes = window.attributes.also {
            it.screenBrightness = Optimizer.resolve("aod").brightness.coerceIn(0.004f, 1f)
            it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        aod = AodView(this)
        aod.onWake = { finish() }
        setContentView(aod)
        hideBars()
        scheduleClose(intent)
    }

    private fun hideBars() {
        window.insetsController?.hide(WindowInsets.Type.systemBars())
        window.insetsController?.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        aod.applyConfig()
        scheduleClose(i)
    }

    private fun scheduleClose(i: Intent?) {
        handler.removeCallbacksAndMessages(null)
        val sec = i?.getIntExtra(EXTRA_AUTOCLOSE, 0) ?: 0
        if (sec > 0) handler.postDelayed({ finish() }, sec * 1000L)
    }

    override fun onResume() { super.onResume(); aod.refreshUdfState(); aod.start() }
    override fun onPause() { aod.stop(); super.onPause() }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (instance === this) instance = null
        super.onDestroy()
    }
}
