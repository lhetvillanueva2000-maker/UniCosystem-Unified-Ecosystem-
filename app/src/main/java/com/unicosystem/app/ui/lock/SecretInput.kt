package com.unicosystem.app.ui.lock

import android.content.Context
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.unicosystem.app.core.dpi
import com.unicosystem.app.feature.lock.AppLock
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassField
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.label

/**
 * Asks for one secret of [kind]: a number pad for a PIN, a hidden text field for a password, or the
 * pattern pad (drawn [layers] times in a row for a stacked pattern). [onSecret] gets the result;
 * patterns come back as "p1" or "p1|p2".
 */
class SecretInput(
    ctx: Context,
    private val kind: AppLock.Kind,
    private val layers: Int = 1,
    private val submitLabel: String = "Unlock",
    secretPattern: Boolean = false,
    private val onSecret: (String) -> Unit
) : LinearLayout(ctx) {

    val prompt: TextView = ctx.label("", 13.5f, Theme.TEXT2, Theme.regular, Gravity.CENTER)
    private val pin = StringBuilder()
    private var pinDots: TextView? = null
    private var field: GlassField? = null
    private var pattern: PatternView? = null
    private val drawn = ArrayList<String>()
    var enabledInput = true

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        add(prompt, w = -1, bottom = 14)
        when (kind) {
            AppLock.Kind.PIN -> buildPin(ctx)
            AppLock.Kind.PASSWORD -> buildPassword(ctx)
            AppLock.Kind.PATTERN -> {
                val p = PatternView(ctx, secretPattern) { s -> onPattern(s) }
                pattern = p
                add(p)
            }
            AppLock.Kind.NONE -> {}
        }
        setPrompt(null)
    }

    private fun setPrompt(extra: String?) {
        prompt.text = extra ?: when (kind) {
            AppLock.Kind.PIN -> "Enter your PIN"
            AppLock.Kind.PASSWORD -> "Enter your password"
            AppLock.Kind.PATTERN -> if (layers == 2) "Draw pattern ${drawn.size + 1} of 2" else "Draw your pattern"
            AppLock.Kind.NONE -> ""
        }
    }

    private fun buildPin(ctx: Context) {
        val dots = ctx.label("", 26f, Theme.TEXT, Theme.medium, Gravity.CENTER)
        dots.letterSpacing = 0.3f
        pinDots = dots
        add(dots, w = -1, h = 40.dpi, bottom = 12)
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "⌫", "0", "OK")
        val grid = LinearLayout(ctx).apply { orientation = VERTICAL }
        for (r in 0 until 4) {
            val row = LinearLayout(ctx).apply { gravity = Gravity.CENTER }
            for (k in 0 until 3) {
                val key = keys[r * 3 + k]
                val b = GlassPanel(ctx).apply { cornerDp = 32f; pressable = true; density = 0.8f; if (key == "OK") tint = Theme.accent }
                b.addView(ctx.label(key, if (key.length == 1) 24f else 15f, Theme.TEXT, Theme.light, Gravity.CENTER), FrameLayout.LayoutParams(-1, -1))
                b.setOnClickListener { pinKey(key) }
                row.add(b, w = 68.dpi, h = 68.dpi, right = if (k < 2) 16 else 0)
            }
            grid.add(row, bottom = if (r < 3) 12 else 0)
        }
        add(grid)
    }

    private fun pinKey(k: String) {
        if (!enabledInput) return
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        when (k) {
            "⌫" -> if (pin.isNotEmpty()) pin.deleteCharAt(pin.length - 1)
            "OK" -> { if (pin.isNotEmpty()) { val s = pin.toString(); pin.setLength(0); onSecret(s) } }
            else -> if (pin.length < 16) pin.append(k)
        }
        pinDots?.text = "•".repeat(pin.length)
    }

    private fun buildPassword(ctx: Context) {
        val f = GlassField(ctx, "Password", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        f.edit.imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        f.edit.setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_DONE) { submitPassword(); true } else false }
        field = f
        add(f, w = -1, bottom = 12)
        add(GlassButton(ctx, submitLabel, primary = true) { submitPassword() }, w = -1)
    }

    private fun submitPassword() {
        if (!enabledInput) return
        val f = field ?: return
        val s = f.edit.text.toString()
        if (s.isEmpty()) return
        f.edit.setText("")
        onSecret(s)
    }

    private fun onPattern(s: String) {
        if (!enabledInput) return
        drawn.add(s)
        if (drawn.size < layers) {
            pattern?.clear()
            setPrompt("Now draw pattern 2 of 2")
            return
        }
        val all = drawn.joinToString("|")
        drawn.clear()
        pattern?.clear()
        setPrompt(null)
        onSecret(all)
    }

    /** Shows the keyboard for the password field. */
    fun focus() {
        val e = field?.edit ?: return
        e.requestFocus()
        e.post { (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(e, 0) }
    }

    fun hideKeyboard() {
        val e = field?.edit ?: return
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(e.windowToken, 0)
    }

    /** Wrong secret: shake, clear, and say [msg]. */
    fun wrong(msg: String) {
        pin.setLength(0); pinDots?.text = ""
        drawn.clear()
        pattern?.showError()
        prompt.text = msg
        prompt.setTextColor(Theme.BAD)
        performHapticFeedback(HapticFeedbackConstants.REJECT)
        animate().translationX(14f).setDuration(50).withEndAction {
            animate().translationX(-12f).setDuration(60).withEndAction {
                animate().translationX(6f).setDuration(50).withEndAction { animate().translationX(0f).setDuration(40).start() }.start()
            }.start()
        }.start()
        postDelayed({ prompt.setTextColor(Theme.TEXT2) }, 1500)
    }

    fun say(msg: String) { prompt.text = msg; prompt.setTextColor(Theme.TEXT2) }
}
