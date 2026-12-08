package com.unicosystem.app.ui.lock

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.dpi
import com.unicosystem.app.feature.lock.AppLock
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.label
import kotlin.math.hypot

/**
 * The full-screen lock over the app. It swallows every touch until the secret (or a fingerprint)
 * is accepted, then plays the unlock animation for the length chosen in Settings. The app below
 * only becomes touchable once that animation has finished.
 */
class LockOverlay(private val act: Activity, private val onUnlocked: () -> Unit) : FrameLayout(act) {
    private val bg = Paint()
    private val reveal = Path()
    private var revealR = 0f
    private var revealing = false
    private var revealCx = 0f
    private var revealCy = 0f
    private val lockIcon = IconView(act, Icon.LOCK, Theme.TEXT, 34f)
    private val input = SecretInput(act, AppLock.kind, AppLock.patternLayers, secretPattern = false) { s -> tryUnlock(s) }
    private val waitNote = act.label("", 12.5f, Theme.WARN, Theme.regular, Gravity.CENTER)
    private var busy = false
    private var bioCancel: CancellationSignal? = null
    private val tick = object : Runnable { override fun run() { updateWait(); if (AppLock.waitMs() > 0) postDelayed(this, 1000) } }

    init {
        setWillNotDraw(false)
        isClickable = true
        isFocusable = true
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        col.add(lockIcon, w = 64.dpi, h = 64.dpi, bottom = 10)
        col.add(act.label("UniCosystem is locked", 22f, Theme.TEXT, Theme.light, Gravity.CENTER), w = -1, bottom = 22)
        col.add(input, w = -1, bottom = 12)
        col.add(waitNote, w = -1, bottom = 12)
        if (AppLock.biometrics && bioAvailable()) {
            val b = GlassButton(act, "Use fingerprint or face") { askBiometric() }
            col.add(b, w = -2, top = 6)
        }
        val scroll = ScrollView(act).apply { isFillViewport = true; overScrollMode = OVER_SCROLL_NEVER; isVerticalScrollBarEnabled = false }
        val holder = FrameLayout(act)
        holder.addView(col, LayoutParams(-1, -2, Gravity.CENTER).also { it.setMargins(28.dpi, 60.dpi, 28.dpi, 40.dpi) })
        scroll.addView(holder, LayoutParams(-1, -1))
        addView(scroll, LayoutParams(-1, -1))
        updateWait()
        if (AppLock.waitMs() > 0) postDelayed(tick, 1000)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (AppLock.kind == AppLock.Kind.PASSWORD) input.focus()
        if (AppLock.biometrics && bioAvailable() && AppLock.waitMs() == 0L) post { askBiometric() }
    }

    override fun onDetachedFromWindow() {
        bioCancel?.cancel()
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        bg.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), Theme.BG1, Theme.BG0, Shader.TileMode.CLAMP)
    }

    override fun dispatchDraw(c: Canvas) {
        if (revealing) {
            // a hole grows from the lock icon and shows the app underneath
            reveal.reset()
            reveal.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
            reveal.addCircle(revealCx, revealCy, revealR, Path.Direction.CCW)
            c.save(); c.clipPath(reveal)
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bg)
            super.dispatchDraw(c)
            c.restore()
            return
        }
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bg)
        super.dispatchDraw(c)
    }

    // every touch stops here while locked
    override fun onTouchEvent(e: MotionEvent): Boolean = true

    private fun updateWait() {
        val w = AppLock.waitMs()
        input.enabledInput = w == 0L
        waitNote.text = if (w > 0) "Too many wrong tries. Try again in ${fmt(w)}." else if (AppLock.failures in 1..4) "${5 - AppLock.failures} tries left before a wait." else ""
    }

    private fun fmt(ms: Long): String { val s = (ms + 999) / 1000; return if (s >= 60) "${s / 60} min ${s % 60} s" else "$s s" }

    private fun tryUnlock(secret: String) {
        if (busy || AppLock.waitMs() > 0) return
        busy = true
        input.say("Checking…")
        // the hash takes a moment on older phones: keep the screen smooth
        Thread {
            val ok = AppLock.check(secret)
            Ui.post {
                busy = false
                if (ok) playUnlock()
                else {
                    input.wrong(when (AppLock.kind) { AppLock.Kind.PIN -> "Wrong PIN"; AppLock.Kind.PASSWORD -> "Wrong password"; else -> "Wrong pattern" })
                    updateWait()
                    if (AppLock.waitMs() > 0) { removeCallbacks(tick); postDelayed(tick, 1000) }
                }
            }
        }.start()
    }

    private fun bioAvailable(): Boolean = try {
        val bm = act.getSystemService(BiometricManager::class.java)
        bm?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS
    } catch (_: Throwable) { false }

    private fun askBiometric() {
        if (busy || AppLock.waitMs() > 0) return
        val cancel = CancellationSignal()
        bioCancel?.cancel()
        bioCancel = cancel
        try {
            val p = BiometricPrompt.Builder(act)
                .setTitle("Unlock UniCosystem")
                .setSubtitle("Or cancel and use your ${AppLock.kind.name.lowercase()}")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK)
                .setNegativeButton("Use ${AppLock.kind.name.lowercase()}", act.mainExecutor) { _, _ -> if (AppLock.kind == AppLock.Kind.PASSWORD) input.focus() }
                .setConfirmationRequired(false)
                .build()
            p.authenticate(cancel, act.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) {
                    AppLock.unlockedByBiometrics()
                    playUnlock()
                }
            })
        } catch (_: Throwable) {}
    }

    private fun playUnlock() {
        input.hideKeyboard()
        lockIcon.icon = Icon.CHECK
        lockIcon.tint = Theme.GOOD
        performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
        val ms = if (Theme.animated) AppLock.unlockAnimMs.toLong() else 0L
        if (ms <= 0L) { finish(); return }
        // 1) the icon pops, 2) everything lifts and fades, 3) a hole opens onto the app
        lockIcon.animate().scaleX(1.25f).scaleY(1.25f).setDuration((ms * 0.25f).toLong()).setInterpolator(DecelerateInterpolator()).start()
        val me = IntArray(2); getLocationInWindow(me)
        val ic = IntArray(2); lockIcon.getLocationInWindow(ic)
        revealCx = (ic[0] - me[0] + lockIcon.width / 2).toFloat()
        revealCy = (ic[1] - me[1] + lockIcon.height / 2).toFloat()
        val far = hypot(maxOf(revealCx, width - revealCx), maxOf(revealCy, height - revealCy))
        revealing = true
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = ms
        a.interpolator = PathInterpolator(0.6f, 0f, 0.2f, 1f)
        a.addUpdateListener {
            val t = it.animatedValue as Float
            revealR = far * ((t - 0.25f) / 0.75f).coerceIn(0f, 1f)
            val k = 1f - t
            getChildAt(0).alpha = k
            getChildAt(0).translationY = -24f.dp * t
            invalidate()
        }
        a.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(an: android.animation.Animator) { finish() }
        })
        a.start()
    }

    private fun finish() {
        (parent as? android.view.ViewGroup)?.removeView(this)
        onUnlocked()
    }
}
