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
        /** Tap modes: start black and wait for a tap (1) or a double tap (2). */
        const val EXTRA_TAPS = "taps"
        /** Close and let the screen turn off after this many minutes (0 = no limit). */
        const val EXTRA_LIMIT_MIN = "limit_min"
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
        setupTaps(intent)
    }

    // ---- tap modes: a black screen that shows the clock on a tap / double tap -------------------

    private var taps = 0
    private var dark = false
    private val goDark = Runnable { setDark(true) }
    private val detector by lazy {
        android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: android.view.MotionEvent) = true
            override fun onSingleTapConfirmed(e: android.view.MotionEvent): Boolean { if (taps == 1) showClock(); return true }
            override fun onDoubleTap(e: android.view.MotionEvent): Boolean { if (taps == 2) showClock(); return true }
        })
    }

    private fun setupTaps(i: Intent?) {
        taps = i?.getIntExtra(EXTRA_TAPS, 0) ?: 0
        val limit = i?.getIntExtra(EXTRA_LIMIT_MIN, 0) ?: 0
        handler.removeCallbacks(sleepNow)
        if (limit > 0) handler.postDelayed(sleepNow, limit * 60_000L)
        if (taps > 0) setDark(true)
    }

    private fun setDark(d: Boolean) {
        dark = d
        aod.visibility = if (d) View.INVISIBLE else View.VISIBLE
        if (d) aod.stop() else aod.start()
        window.attributes = window.attributes.also {
            it.screenBrightness = if (d) 0.004f else Optimizer.resolve("aod").brightness.coerceIn(0.004f, 1f)
        }
    }

    private fun showClock() {
        setDark(false)
        handler.removeCallbacks(goDark)
        val sec = AodConfig.durationSec.coerceAtLeast(5)
        handler.postDelayed(goDark, sec * 1000L)
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (taps > 0 && dark) { detector.onTouchEvent(ev); return true }
        return super.dispatchTouchEvent(ev)
    }

    /** Time's up: close and turn the screen off (lock-screen action, else the normal screen timeout). */
    private val sleepNow = Runnable {
        val locked = com.unicosystem.app.service.UniAccessibilityService.global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
        if (!locked && com.unicosystem.app.core.shizuku.Priv.isReady) com.unicosystem.app.core.shizuku.Priv.key(android.view.KeyEvent.KEYCODE_SLEEP)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        finish()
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
        setupTaps(i)
    }

    private fun scheduleClose(i: Intent?) {
        handler.removeCallbacksAndMessages(null)
        dark = false
        val sec = i?.getIntExtra(EXTRA_AUTOCLOSE, 0) ?: 0
        if (sec > 0) handler.postDelayed({ finish() }, sec * 1000L)
    }

    override fun onResume() { super.onResume(); aod.refreshUdfState(); if (!dark) aod.start() }
    override fun onPause() { aod.stop(); super.onPause() }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (instance === this) instance = null
        super.onDestroy()
    }
}
