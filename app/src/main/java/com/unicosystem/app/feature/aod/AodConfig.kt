package com.unicosystem.app.feature.aod

import android.content.Context
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.ui.kit.Theme
import java.io.File

/** All AOD settings. */
object AodConfig {
    const val TRIGGER_SCREEN_OFF = 0
    const val TRIGGER_AFTER_WAKE = 1
    const val TRIGGER_MANUAL = 2

    val enabled: Boolean get() = Prefs.moduleOn(Prefs.Module.AOD, false)
    var style: Int
        get() = Prefs.int("aod_style", 0)
        set(v) = Prefs.set("aod_style", v)
    var trigger: Int
        get() = Prefs.int("aod_trigger", TRIGGER_SCREEN_OFF)
        set(v) = Prefs.set("aod_trigger", v)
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
