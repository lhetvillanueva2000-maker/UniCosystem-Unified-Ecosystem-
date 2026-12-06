package com.unicosystem.app.ui.kit

import android.content.Context
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.FrameLayout
import com.unicosystem.app.core.Metrics
import com.unicosystem.app.core.dpi

/** Glass text input. Returns the container (add this to a layout) and the EditText inside it. */
class GlassField(ctx: Context, hint: String, initial: String = "", inputType: Int = InputType.TYPE_CLASS_TEXT) : GlassPanel(ctx) {
    val edit: EditText = EditText(ctx)

    init {
        cornerDp = 16f
        edit.background = null
        edit.setTextColor(Theme.TEXT)
        edit.setHintTextColor(Theme.TEXT3)
        edit.hint = hint
        edit.setText(initial)
        edit.setTextSp(15f)
        edit.typeface = Theme.regular
        edit.isSingleLine = true
        edit.inputType = inputType
        edit.gravity = Gravity.CENTER_VERTICAL
        edit.setPadding(16.dpi, 0, 16.dpi, 0)
        addView(edit, FrameLayout.LayoutParams(-1, Metrics.FIELD_H.dpi))
    }

    val text: String get() = edit.text.toString().trim()
}
