package com.unicosystem.app.feature.island

import com.unicosystem.app.core.Prefs

/**
 * Every island setting. The v2 "Capsule" engine wraps the front camera: a small capsule (or
 * circle / rounded square) that grows into live activities and cards.
 */
object IslandConfig {
    val enabled: Boolean get() = Prefs.moduleOn(Prefs.Module.ISLAND, false)

    /** 0 = Capsule (v2, follows the camera, more cards and gestures), 1 = Classic pill (v1 look). */
    var engine: Int get() = Prefs.int("isl_engine", 0); set(v) = Prefs.set("isl_engine", v)

    var idleVisible: Boolean get() = Prefs.bool("isl_idle", engine == 0); set(v) = Prefs.set("isl_idle", v)
    var widthDp: Int get() = Prefs.int("isl_w", 96); set(v) = Prefs.set("isl_w", v)
    var heightDp: Int get() = Prefs.int("isl_h", 30); set(v) = Prefs.set("isl_h", v)
    var offsetYDp: Int get() = Prefs.int("isl_y", 8); set(v) = Prefs.set("isl_y", v)
    var offsetXDp: Int get() = Prefs.int("isl_x", 0); set(v) = Prefs.set("isl_x", v)
    var expandedWidthDp: Int get() = Prefs.int("isl_ew", 340); set(v) = Prefs.set("isl_ew", v)
    /** 0 = very bouncy ... 100 = no overshoot. */
    var smooth: Int get() = Prefs.int("isl_smooth", 40); set(v) = Prefs.set("isl_smooth", v)
    var haptics: Boolean get() = Prefs.bool("isl_haptics", true); set(v) = Prefs.set("isl_haptics", v)
    var autoHideSec: Int get() = Prefs.int("isl_autohide", 6); set(v) = Prefs.set("isl_autohide", v)
    /** 0 = solid black, 1 = glass */
    var look: Int get() = Prefs.int("isl_look", 0); set(v) = Prefs.set("isl_look", v)

    /** Shape around the camera when idle: 0 = capsule, 1 = circle, 2 = rounded square. */
    var coverShape: Int get() = Prefs.int("isl_cshape", 0); set(v) = Prefs.set("isl_cshape", v)
    /** Outline width in dp (0 = none). */
    var coverBorder: Int get() = Prefs.int("isl_cborder", 0); set(v) = Prefs.set("isl_cborder", v)
    /** Outline / glow colour: 0 = subtle white, 1 = accent colour, 2 = from content (album art, app icon). */
    var coverColors: Int get() = Prefs.int("isl_ccolors", 2); set(v) = Prefs.set("isl_ccolors", v)
    /** Show a thin progress line (music, downloads, transfers) under the collapsed capsule. */
    var showProgress: Boolean get() = Prefs.bool("isl_progress", true); set(v) = Prefs.set("isl_progress", v)
    /** Apps in the shortcuts card (package names, max 6). */
    var shortcutApps: List<String>
        get() = Prefs.str("isl_shortcuts", "").split(',').filter { it.isNotBlank() }.take(6)
        set(v) = Prefs.set("isl_shortcuts", v.take(6).joinToString(","))

    var showMedia: Boolean get() = Prefs.bool("isl_media", true); set(v) = Prefs.set("isl_media", v)
    var showCharging: Boolean get() = Prefs.bool("isl_charge", true); set(v) = Prefs.set("isl_charge", v)
    var showCalls: Boolean get() = Prefs.bool("isl_call", true); set(v) = Prefs.set("isl_call", v)
    var showNotifs: Boolean get() = Prefs.bool("isl_notif", true); set(v) = Prefs.set("isl_notif", v)
    var showBluetooth: Boolean get() = Prefs.bool("isl_bt", true); set(v) = Prefs.set("isl_bt", v)
    var showEco: Boolean get() = Prefs.bool("isl_eco", true); set(v) = Prefs.set("isl_eco", v)
    var showTimers: Boolean get() = Prefs.bool("isl_timer", true); set(v) = Prefs.set("isl_timer", v)

    /** 0 = notifications from every app, 1 = only the selected apps. */
    var appMode: Int get() = Prefs.int("isl_appmode", 0); set(v) = Prefs.set("isl_appmode", v)
    var apps: Set<String> get() = Prefs.strSet("isl_apps"); set(v) = Prefs.setStrSet("isl_apps", v)

    const val G_EXPAND = 0
    const val G_OPEN = 1
    const val G_PLAYPAUSE = 2
    const val G_DISMISS = 3
    const val G_NONE = 4
    const val G_VOLUME = 5
    const val G_BRIGHTNESS = 6
    const val G_SHORTCUTS = 7
    const val G_SCROLLTOP = 8
    val gestureNames = listOf("Expand / collapse", "Open the app", "Play / pause", "Dismiss", "Nothing",
        "Volume slider", "Brightness slider", "App shortcuts", "Scroll to top")

    var onTap: Int get() = Prefs.int("isl_g_tap", G_EXPAND); set(v) = Prefs.set("isl_g_tap", v)
    var onDouble: Int get() = Prefs.int("isl_g_double", G_SCROLLTOP); set(v) = Prefs.set("isl_g_double", v)
    var onLong: Int get() = Prefs.int("isl_g_long", G_SHORTCUTS); set(v) = Prefs.set("isl_g_long", v)
    var onSwipeUp: Int get() = Prefs.int("isl_g_up", G_DISMISS); set(v) = Prefs.set("isl_g_up", v)
    var onSwipeDown: Int get() = Prefs.int("isl_g_down", G_VOLUME); set(v) = Prefs.set("isl_g_down", v)
}
