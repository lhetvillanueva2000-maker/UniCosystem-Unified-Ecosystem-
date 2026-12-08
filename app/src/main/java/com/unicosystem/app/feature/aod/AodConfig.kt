package com.unicosystem.app.feature.aod

import android.content.Context
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.ui.kit.Theme
import java.io.File

/** All AOD settings. */
object AodConfig {
    /** "Always on": appears when the screen would turn off and stays (see [alwaysMinutes]). */
    const val TRIGGER_SCREEN_OFF = 0
    /** 2.2's "After wake": now part of Double tap. */
    const val TRIGGER_AFTER_WAKE = 1
    const val TRIGGER_MANUAL = 2
    /** Screen stays black; double tap shows the clock for [durationSec]. */
    const val TRIGGER_DOUBLE_TAP = 3
    /** Screen stays black; one tap shows the clock for [durationSec]. */
    const val TRIGGER_TAP = 4

    val enabled: Boolean get() = Prefs.moduleOn(Prefs.Module.AOD, false)
    var style: Int
        get() = Prefs.int("aod_style", 0)
        set(v) = Prefs.set("aod_style", v)
    var trigger: Int
        get() = Prefs.int("aod_trigger", TRIGGER_SCREEN_OFF).let { if (it == TRIGGER_AFTER_WAKE) TRIGGER_DOUBLE_TAP else it }
        set(v) = Prefs.set("aod_trigger", v)
    /** Tap modes: the black screen waits for a tap. */
    val tapMode: Boolean get() = trigger == TRIGGER_DOUBLE_TAP || trigger == TRIGGER_TAP
    /**
     * How long it stays before the screen really turns off, in minutes (0 = no limit). Always on and
     * the tap modes both use it (tap modes default to 30 min so a black screen never stays on all night).
     */
    var alwaysMinutes: Int
        get() = Prefs.int("aod_always_min", 0)
        set(v) = Prefs.set("aod_always_min", v.coerceIn(0, 24 * 60))
    var tapMinutes: Int
        get() = Prefs.int("aod_tap_min", 30)
        set(v) = Prefs.set("aod_tap_min", v.coerceIn(1, 24 * 60))
    /** Seconds the overlay stays after waking (0 = until tapped). */
    var durationSec: Int
        get() = Prefs.int("aod_duration", 15)
        set(v) = Prefs.set("aod_duration", v)
    var showSeconds: Boolean
        get() = Prefs.bool("aod_seconds", false)
        set(v) = Prefs.set("aod_seconds", v)
    var showDate: Boolean
        get() = Prefs.bool("aod_date", true)
        set(v) = Prefs.set("aod_date", v)
    var showBattery: Boolean
        get() = Prefs.bool("aod_battery", true)
        set(v) = Prefs.set("aod_battery", v)
    /** -1 = white, otherwise an accent index. */
    var colorIdx: Int
        get() = Prefs.int("aod_color", -1)
        set(v) = Prefs.set("aod_color", v)
    var gifOn: Boolean
        get() = Prefs.bool("aod_gif_on", true)
        set(v) = Prefs.set("aod_gif_on", v)
    var gifOpacity: Int
        get() = Prefs.int("aod_gif_opacity", 70)
        set(v) = Prefs.set("aod_gif_opacity", v)
    var gifHeightPct: Int
        get() = Prefs.int("aod_gif_size", 30)
        set(v) = Prefs.set("aod_gif_size", v)

    /** The settings page registers here to refresh its preview after a GIF was picked. */
    var onMediaChanged: (() -> Unit)? = null

    val color: Int get() = if (colorIdx < 0) Theme.WHITE else Theme.accentAt(colorIdx)

    fun mediaFile(ctx: Context): File = File(ctx.filesDir, "aod_media")
    fun hasMedia(ctx: Context): Boolean = mediaFile(ctx).let { it.exists() && it.length() > 0 }
}
