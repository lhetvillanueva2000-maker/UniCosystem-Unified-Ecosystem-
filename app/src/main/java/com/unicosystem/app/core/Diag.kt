package com.unicosystem.app.core

import android.util.Log
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/** Tiny in-memory log ring (also mirrored to logcat) shown on the Diagnostics screen. */
object Diag {
    private const val TAG = "UniCosystem"
    private const val MAX = 400
    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun log(area: String, msg: String) {
        Log.i(TAG, "[$area] $msg")
        if (lines.size >= MAX) lines.removeFirst()
        lines.addLast("${fmt.format(Date())}  $area  $msg")
    }

    fun err(area: String, msg: String, t: Throwable? = null) {
        Log.w(TAG, "[$area] $msg", t)
        log(area, "ERROR $msg" + (t?.let { " (${it.javaClass.simpleName}: ${it.message})" } ?: ""))
    }

    @Synchronized
    fun dump(): String = lines.joinToString("\n")

    @Synchronized
    fun clear() = lines.clear()
}
