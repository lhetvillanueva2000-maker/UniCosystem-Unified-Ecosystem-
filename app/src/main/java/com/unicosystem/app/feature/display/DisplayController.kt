package com.unicosystem.app.feature.display

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import com.unicosystem.app.core.ActivityLauncher
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.optimizer.Optimizer
import com.unicosystem.app.feature.aod.AodActivity
import com.unicosystem.app.feature.aod.AodConfig
import com.unicosystem.app.feature.udf.UdfActivity
import com.unicosystem.app.feature.udf.UdfOverlay
import com.unicosystem.app.feature.udf.UdfConfig
import com.unicosystem.app.feature.udf.UdfController

/**
 * Watches screen on/off + lock state and decides when the AOD or the fingerprint target appear.
 * Lives inside the always-running ecosystem service.
 */
object DisplayController {
    private lateinit var app: Context
    private var started = false
    private val handler = Handler(Looper.getMainLooper())
    private var suppressUntilWake = false
    private var aodLaunchedAt = 0L

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> onScreenOff()
                Intent.ACTION_SCREEN_ON -> onScreenOn()
                Intent.ACTION_USER_PRESENT -> onUnlocked()
            }
        }
    }

    fun start(ctx: Context) {
        if (started) return
        started = true
        app = ctx.applicationContext
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
        }
        app.registerReceiver(receiver, f)
        Diag.log("display", "watching screen state")
    }

    fun stop() {
        if (!started) return
        started = false
        try { app.unregisterReceiver(receiver) } catch (_: Throwable) {}
        handler.removeCallbacksAndMessages(null)
    }

    private fun interactive(): Boolean = (app.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive

    private fun onScreenOff() {
        handler.removeCallbacksAndMessages(null)
        UdfOverlay.hide()
        UdfActivity.finishNow()
        if (AodActivity.visible) {
            // The power button was pressed while the AOD was showing: honour it and stay dark.
            AodActivity.finishNow()
            suppressUntilWake = true
            return
        }
        if (AodConfig.enabled && !suppressUntilWake && com.unicosystem.app.feature.aod.SystemAod.blocked(app) == null) {
            when (AodConfig.trigger) {
                AodConfig.TRIGGER_SCREEN_OFF -> handler.postDelayed({ showAod(0, limitMin = AodConfig.alwaysMinutes) }, 380)
                AodConfig.TRIGGER_TAP -> handler.postDelayed({ showAod(0, taps = 1, limitMin = AodConfig.tapMinutes) }, 380)
                AodConfig.TRIGGER_DOUBLE_TAP -> handler.postDelayed({ showAod(0, taps = 2, limitMin = AodConfig.tapMinutes) }, 380)
            }
        }
    }

    private fun onScreenOn() {
        if (System.currentTimeMillis() - aodLaunchedAt < 4000 && AodActivity.visible) return
        suppressUntilWake = false
        if (!UdfController.keyguardShowing(app)) return
        // Double tap also works with the phone's own "double tap to wake": the clock shows for a few seconds
        if (AodConfig.enabled && AodConfig.trigger == AodConfig.TRIGGER_DOUBLE_TAP && com.unicosystem.app.feature.aod.SystemAod.blocked(app) == null) {
            showAod(AodConfig.durationSec)
            startWatcher()
        } else if (UdfConfig.enabled) {
            startWatcher()
        }
    }

    private fun onUnlocked() {
        handler.removeCallbacksAndMessages(null)
        UdfOverlay.hide()
        UdfActivity.finishNow()
        AodActivity.finishNow()
    }

    fun showAod(autoCloseSec: Int, ctx: Context? = null, taps: Int = 0, limitMin: Int = 0) {
        val c = ctx?.applicationContext ?: app
        aodLaunchedAt = System.currentTimeMillis()
        val stage = Optimizer.stageOf("aod")
        val clean = Optimizer.tuning(stage).hostClean
        if (clean > 0) Optimizer.clean(c, clean)
        ActivityLauncher.launch(c, AodActivity::class.java,
            mapOf(AodActivity.EXTRA_AUTOCLOSE to autoCloseSec, AodActivity.EXTRA_TAPS to taps, AodActivity.EXTRA_LIMIT_MIN to limitMin), 3101)
    }

    /** While the lock screen is up, keep the fingerprint target in sync with the face scan state. */
    private fun startWatcher() {
        handler.removeCallbacksAndMessages(null)
        handler.post(object : Runnable {
            override fun run() {
                if (!interactive() || !UdfController.keyguardShowing(app)) return
                if (UdfConfig.enabled && !AodActivity.visible && !UdfActivity.visible) {
                    // on the real lock screen (accessibility overlay); the old window only as a fallback
                    if (!UdfOverlay.show()) ActivityLauncher.launch(app, UdfActivity::class.java, emptyMap(), 3102)
                } else if (AodActivity.visible) UdfOverlay.hide()
                UdfOverlay.update(app)
                UdfActivity.refresh()
                AodActivity.instance?.runOnUiThread { }
                handler.postDelayed(this, 450)
            }
        })
    }
}
