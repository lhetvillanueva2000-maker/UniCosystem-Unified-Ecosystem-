package com.handsight.engine.core

import kotlin.math.PI
import kotlin.math.abs

/**
 * One Euro filter (Casiez et al.): adaptive low-pass. Heavy smoothing when still, low lag when moving.
 * Times in seconds.
 */
class OneEuro {
    private var x = 0f
    private var dx = 0f
    private var t = 0.0
    private var init = false

    fun reset() { init = false }

    fun filter(value: Float, time: Double, minCutoff: Float, beta: Float, dCutoff: Float = 1.2f): Float {
        if (!init) { x = value; dx = 0f; t = time; init = true; return value }
        var dt = time - t
        if (dt <= 1e-4) dt = 1.0 / 60.0
        if (dt > 0.6) { x = value; dx = 0f; t = time; return value }
        val dxr = ((value - x) / dt).toFloat()
        dx += alpha(dCutoff, dt) * (dxr - dx)
        val fc = minCutoff + beta * abs(dx)
        x += alpha(fc, dt) * (value - x)
        t = time
        return x
    }

    private fun alpha(fc: Float, dt: Double): Float {
        val tau = 1.0 / (2.0 * PI * fc)
        return (1.0 / (1.0 + tau / dt)).toFloat()
    }
}
