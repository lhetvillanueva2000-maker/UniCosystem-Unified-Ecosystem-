package com.unicosystem.app.feature.aod

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.optimizer.Optimizer
import com.unicosystem.app.core.optimizer.Tuning
import com.unicosystem.app.feature.udf.FingerprintView
import com.unicosystem.app.feature.udf.UdfConfig
import com.unicosystem.app.feature.udf.UdfController
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.label
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

/**
 * The whole always-on screen: clock, date, GIF, battery and (optionally) the fingerprint target.
 * Used full-screen by [AodActivity] and scaled down for the live preview in the settings.
 */
class AodView(ctx: Context, private val preview: Boolean = false) : FrameLayout(ctx) {
    private val content = LinearLayout(ctx)
    val clock = ClockView(ctx)
    private val dateView: TextView = ctx.label("", 17f, Theme.TEXT2, Theme.light, Gravity.CENTER)
    val gif = GifView(ctx)
    private val battView: TextView = ctx.label("", 14f, Theme.TEXT3, Theme.regular, Gravity.CENTER)
    var udf: FingerprintView? = null
        private set
    var onWake: (() -> Unit)? = null

    private val handler = Handler(Looper.getMainLooper())
    private var tuning: Tuning = Optimizer.tuning(1)
    private var running = false
    private val dateFmt = SimpleDateFormat("EEEE, d MMMM", Locale.getDefault())
    private var lastMinute = -1

    init {
        setBackgroundColor(0xFF000000.toInt())
        content.orientation = LinearLayout.VERTICAL
        content.gravity = Gravity.CENTER_HORIZONTAL
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        applyConfig()
    }

    /** Re-reads every setting and rebuilds the layout. */
    fun applyConfig() {
        tuning = Optimizer.resolve("aod")
        val stage = Optimizer.stageOf("aod")
        content.removeAllViews()
        clock.style = AodConfig.style
        clock.color = AodConfig.color
        clock.showSeconds = AodConfig.showSeconds && stage != Optimizer.MINIMUM
        clock.dim = if (stage == Optimizer.MINIMUM) 0.82f else 0.95f

        val top = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.0f)
        content.addView(View(context), top)
        val clp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        clp.setMargins(26.dpi, 0, 26.dpi, 0)
        content.addView(clock, clp)

        dateView.visibility = if (AodConfig.showDate) VISIBLE else GONE
        dateView.setTextColor(Theme.withAlpha(AodConfig.color, 0.62f))
        (dateView.parent as? android.view.ViewGroup)?.removeView(dateView)
        content.addView(dateView, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = 10.dpi })

        gif.fps = tuning.gifFps
        gif.pauseAfterSec = tuning.gifPauseSec
        gif.opacity = AodConfig.gifOpacity / 100f
        (gif.parent as? android.view.ViewGroup)?.removeView(gif)
        val hasGif = AodConfig.gifOn && AodConfig.hasMedia(context) && gif.load(AodConfig.mediaFile(context))
        if (hasGif) {
            val dm = resources.displayMetrics
            val screenH = if (preview) dm.heightPixels else dm.heightPixels
            val glp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (screenH * AodConfig.gifHeightPct / 100f).toInt())
            glp.setMargins(36.dpi, 18.dpi, 36.dpi, 0)
            content.addView(gif, glp)
        }

        (battView.parent as? android.view.ViewGroup)?.removeView(battView)
        content.addView(View(context), LinearLayout.LayoutParams(-1, 0, 1.0f))
        battView.visibility = if (AodConfig.showBattery) VISIBLE else GONE
        content.addView(battView, LinearLayout.LayoutParams(-1, -2).also { it.bottomMargin = 26.dpi })
        content.addView(View(context), LinearLayout.LayoutParams(-1, 70.dpi))

        // fingerprint target inside the AOD
        udf?.let { removeView(it) }
        udf = null
        if (UdfConfig.enabled && UdfConfig.inAod) {
            val f = FingerprintView(context)
            UdfConfig.apply(f)
            f.locked = !UdfController.faceUnlocked(context)
            val s = UdfConfig.sizeDp.dpi
            addView(f, LayoutParams(s, s + 22.dpi))
            udf = f
            if (!preview) f.onTap = { UdfController.handleTap(context, f) }
            positionUdf()
        }
        updateTexts()
        clock.invalidate()
    }

    private fun positionUdf() {
        val f = udf ?: return
        post {
            val w = width.toFloat()
            val h = height.toFloat()
            f.x = w * UdfConfig.xPct / 100f - UdfConfig.sizeDp.dp / 2f
            f.y = h * UdfConfig.yPct / 100f - UdfConfig.sizeDp.dp / 2f
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { positionUdf() }

    private fun updateTexts() {
        dateView.text = dateFmt.format(Date())
        try {
            val i: Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (i != null) {
                val l = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val s = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                val charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
                if (l >= 0) battView.text = (l * 100 / s).toString() + "%" + if (charging) "  ·  charging" else ""
            }
        } catch (_: Throwable) {}
    }

    fun start() {
        if (running) return
        running = true
        gif.start()
        scheduleTick()
        if (tuning.pixelShiftSec > 0 && !preview) handler.postDelayed(shift, tuning.pixelShiftSec * 1000L)
    }

    fun stop() {
        running = false
        handler.removeCallbacksAndMessages(null)
        gif.stop()
    }

    private fun scheduleTick() {
        val delay = if (tuning.tickMs >= 60_000L) 60_000L - (System.currentTimeMillis() % 60_000L) + 20L else tuning.tickMs
        handler.postDelayed({
            if (!running) return@postDelayed
            clock.invalidate()
            val m = (System.currentTimeMillis() / 60_000L).toInt()
            if (m != lastMinute) { lastMinute = m; updateTexts() }
            scheduleTick()
        }, delay)
    }

    private val shift = object : Runnable {
        override fun run() {
            if (!running) return
            content.animate().translationX(Random.nextInt(-16, 17).dp).translationY(Random.nextInt(-26, 27).dp).setDuration(1800).start()
            handler.postDelayed(this, tuning.pixelShiftSec * 1000L)
        }
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean = false

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP && !preview) onWake?.invoke()
        return true
    }

    fun refreshUdfState() {
        udf?.locked = !UdfController.faceUnlocked(context)
    }
}
