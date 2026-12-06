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

val Number.dp: Float get() = TypedValue.applyDimension(
    TypedValue.COMPLEX_UNIT_DIP, this.toFloat(), Resources.getSystem().displayMetrics
)
val Number.dpi: Int get() = this.dp.toInt()
val Number.sp: Float get() = TypedValue.applyDimension(
    TypedValue.COMPLEX_UNIT_SP, this.toFloat(), Resources.getSystem().displayMetrics
)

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
