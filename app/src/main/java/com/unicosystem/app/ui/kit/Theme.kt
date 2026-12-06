package com.unicosystem.app.ui.kit

import android.graphics.Color
import android.graphics.Typeface
import com.unicosystem.app.core.Prefs

/** Colours, fonts and the two glass styles every screen shares. */
object Theme {
    const val BG0 = 0xFF04060F.toInt()
    const val BG1 = 0xFF0A1230.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
    const val TEXT = 0xFFF4F6FF.toInt()
    const val TEXT2 = 0xB8E8ECFF.toInt()
    const val TEXT3 = 0x80D6DCFF.toInt()
    const val GOOD = 0xFF4ADE9A.toInt()
    const val WARN = 0xFFFFC857.toInt()
    const val BAD = 0xFFFF6B7A.toInt()

    private val accents = intArrayOf(
        0xFF6C8CFF.toInt(), // logo blue
        0xFF9B7BFF.toInt(), // violet
        0xFF3CCBE8.toInt(), // cyan
        0xFF3DDC97.toInt(), // green
        0xFFFF7EB6.toInt()  // pink
    )
    val accentNames = arrayOf("Orbit blue", "Violet", "Cyan", "Mint", "Rose")

    val accent: Int get() = accents[Prefs.accent.coerceIn(0, accents.size - 1)]
    fun accentAt(i: Int): Int = accents[i.coerceIn(0, accents.size - 1)]
    val accentCount: Int get() = accents.size

    fun withAlpha(c: Int, a: Float): Int = Color.argb((a * 255).toInt().coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))
    fun alphaOf(c: Int): Float = Color.alpha(c) / 255f

    fun mix(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        return Color.argb(
            (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * k).toInt(),
            (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt()
        )
    }

    val liquid: Boolean get() = Prefs.glassStyle == 1
    val animated: Boolean get() = Prefs.animationsOn

    val light: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    val regular: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    val bold: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    val mono: Typeface = Typeface.MONOSPACE
}
