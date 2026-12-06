package com.unicosystem.app.feature.udf

import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.optimizer.Optimizer
import com.unicosystem.app.ui.kit.Theme

/** All fingerprint (UDF) settings in one place. */
object UdfConfig {
    val enabled: Boolean get() = Prefs.moduleOn(Prefs.Module.UDF, false)
    var style: Int
        get() = Prefs.int("udf_style", 0)
        set(v) = Prefs.set("udf_style", v)
    var anim: Int
        get() = Prefs.int("udf_anim", 0)
        set(v) = Prefs.set("udf_anim", v)
    var colorIdx: Int
        get() = Prefs.int("udf_color", 0)
        set(v) = Prefs.set("udf_color", v)
    var sizeDp: Int
        get() = Prefs.int("udf_size", 72)
        set(v) = Prefs.set("udf_size", v)
    /** Centre of the circle as a percentage of screen width / height. */
    var xPct: Int
        get() = Prefs.int("udf_x", 50)
        set(v) = Prefs.set("udf_x", v)
    var yPct: Int
        get() = Prefs.int("udf_y", 85)
        set(v) = Prefs.set("udf_y", v)
    var inAod: Boolean
        get() = Prefs.bool("udf_in_aod", true)
        set(v) = Prefs.set("udf_in_aod", v)
    var haptics: Boolean
        get() = Prefs.bool("udf_haptics", true)
        set(v) = Prefs.set("udf_haptics", v)
    var breathing: Boolean
        get() = Prefs.bool("udf_breathing", true)
        set(v) = Prefs.set("udf_breathing", v)
    var opacity: Int
        get() = Prefs.int("udf_opacity", 100)
        set(v) = Prefs.set("udf_opacity", v)

    val color: Int get() = Theme.accentAt(colorIdx)

    fun apply(v: FingerprintView) {
        val t = Optimizer.resolve("udf")
        v.style = style
        v.anim = anim
        v.color = color
        v.haptics = haptics
        v.breathing = breathing && Optimizer.stageOf("udf") != Optimizer.MINIMUM
        v.fpsCap = t.udfAnimFps
        v.opacity = opacity / 100f
    }
}
