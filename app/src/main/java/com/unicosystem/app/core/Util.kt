package com.unicosystem.app.core

import android.content.Context
import android.content.res.Resources
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.View
import java.util.Locale

/** Small helpers shared by the whole app. */
object Ui {
    val main = Handler(Looper.getMainLooper())

    fun post(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    fun postDelayed(ms: Long, block: () -> Unit) {
        main.postDelayed(block, ms)
    }
}

/**
 * Sizes. [dp] follows the user's "Interface size" (Settings), so the whole UI can be made smaller or
 * larger in one go; [dpRaw] is the plain physical dp for things that must keep a real size (camera
 * cutout alignment, touch slop). [sp] scales text the same way, on top of the system font size.
 */
object Metrics {
    /** User interface scale, 0.8 .. 1.3. Read from [Prefs.uiScale]; refreshed by [reload]. */
    @Volatile var scale = 1f
        private set

    /** Content never gets wider than this on tablets / landscape; it is centred instead. */
    const val MAX_COLUMN_DP = 640
    /** Bottom sheets and pop-up panels on big screens. */
    const val MAX_SHEET_DP = 600

    // size tokens (dp, before scaling). v1 used 52 dp buttons / 46 dp segments, which read as too big.
    const val BUTTON_H = 44
    const val FIELD_H = 46
    const val SEGMENT_H = 40
    const val CHIP_H = 34
    const val SLIDER_H = 36
    const val SWITCH_W = 46
    const val SWITCH_H = 28
    const val ROW_ICON = 34
    const val DOCK_H = 62
    const val DOCK_MAX_W = 520
    const val PAGE_PAD = 18

    fun reload() {
        scale = try { Prefs.uiScale.coerceIn(0.8f, 1.3f) } catch (_: Throwable) { 1f }
    }
}

val Number.dp: Float get() = TypedValue.applyDimension(
    TypedValue.COMPLEX_UNIT_DIP, this.toFloat(), Resources.getSystem().displayMetrics
) * Metrics.scale
val Number.dpi: Int get() = this.dp.toInt()
val Number.dpRaw: Float get() = TypedValue.applyDimension(
    TypedValue.COMPLEX_UNIT_DIP, this.toFloat(), Resources.getSystem().displayMetrics
)
val Number.sp: Float get() = TypedValue.applyDimension(
    TypedValue.COMPLEX_UNIT_SP, this.toFloat(), Resources.getSystem().displayMetrics
) * Metrics.scale

fun View.dpf(v: Number): Float = v.dp

fun formatBytes(b: Long): String {
    if (b < 1024) return "$b B"
    val kb = b / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}

fun formatRate(bytesPerSec: Double): String {
    val mbps = bytesPerSec * 8.0 / 1_000_000.0
    return if (mbps >= 1.0) String.format(Locale.US, "%.1f Mbit/s", mbps)
    else String.format(Locale.US, "%.0f kbit/s", mbps * 1000.0)
}

fun ByteArray.toHex(): String {
    val sb = StringBuilder(size * 2)
    for (b in this) sb.append(String.format("%02x", b))
    return sb.toString()
}

fun hexToBytes(s: String): ByteArray {
    val out = ByteArray(s.length / 2)
    for (i in out.indices) out[i] = s.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    return out
}

fun Float.clamp(lo: Float, hi: Float): Float = if (this < lo) lo else if (this > hi) hi else this
fun Int.clamp(lo: Int, hi: Int): Int = if (this < lo) lo else if (this > hi) hi else this

fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

fun Context.safeString(res: Int): String = try { getString(res) } catch (_: Throwable) { "" }
