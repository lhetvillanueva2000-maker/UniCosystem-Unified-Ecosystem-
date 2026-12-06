package com.unicosystem.app.feature.island

import com.unicosystem.app.core.Prefs

/**
 * Every island setting. The island engine (v2.1) wraps the front camera: a small pill (or circle /
 * rounded square) that grows into live activities, splits off a bubble for a second activity and
 * opens into full cards. Its body can be black, frosted glass or liquid glass.
 */
object IslandConfig {
    val enabled: Boolean get() = Prefs.moduleOn(Prefs.Module.ISLAND, false)

    var idleVisible: Boolean get() = Prefs.bool("isl_idle", true); set(v) = Prefs.set("isl_idle", v)
    var widthDp: Int get() = Prefs.int("isl_w", 96); set(v) = Prefs.set("isl_w", v)
    var heightDp: Int get() = Prefs.int("isl_h", 30); set(v) = Prefs.set("isl_h", v)
    var offsetYDp: Int get() = Prefs.int("isl_y", 8); set(v) = Prefs.set("isl_y", v)
    var offsetXDp: Int get() = Prefs.int("isl_x", 0); set(v) = Prefs.set("isl_x", v)
    var expandedWidthDp: Int get() = Prefs.int("isl_ew", 340); set(v) = Prefs.set("isl_ew", v)
    /** 0 = very bouncy ... 100 = no overshoot. */
    var smooth: Int get() = Prefs.int("isl_smooth", 40); set(v) = Prefs.set("isl_smooth", v)
    var haptics: Boolean get() = Prefs.bool("isl_haptics", true); set(v) = Prefs.set("isl_haptics", v)
    var autoHideSec: Int get() = Prefs.int("isl_autohide", 6); set(v) = Prefs.set("isl_autohide", v)
    /** 0 = black (blends with the camera), 1 = frosted glass, 2 = liquid glass. */
    var look: Int get() = Prefs.int("isl_look2", 0).coerceIn(0, 2); set(v) = Prefs.set("isl_look2", v)
    const val LOOK_BLACK = 0
    const val LOOK_FROSTED = 1
    const val LOOK_LIQUID = 2
    val glass: Boolean get() = look != LOOK_BLACK
    /** Glass blur strength, 0..100. */
    var blur: Int get() = Prefs.int("isl_blur", 60); set(v) = Prefs.set("isl_blur", v)
    /** Glass tint: 0 = dark, 1 = light. */
    var glassTint: Int get() = Prefs.int("isl_gtint", 0); set(v) = Prefs.set("isl_gtint", v)
    /** A second live activity splits off into a small bubble next to the island. */
    var bubble: Boolean get() = Prefs.bool("isl_bubble", true); set(v) = Prefs.set("isl_bubble", v)
    /** Hide the island while the notification shade is pulled down (needs the accessibility service). */
    var hideWithShade: Boolean get() = Prefs.bool("isl_hideshade", true); set(v) = Prefs.set("isl_hideshade", v)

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
    /** Show your other devices' battery on the island when it gets low. */
    var showPeerBattery: Boolean get() = Prefs.bool("isl_peer_batt", true); set(v) = Prefs.set("isl_peer_batt", v)
    /** "Low" for [showPeerBattery], in percent. */
    var peerBatteryLow: Int get() = Prefs.int("isl_peer_low", 20); set(v) = Prefs.set("isl_peer_low", v)
    var showTimers: Boolean get() = Prefs.bool("isl_timer", true); set(v) = Prefs.set("isl_timer", v)
    var showNav: Boolean get() = Prefs.bool("isl_nav", true); set(v) = Prefs.set("isl_nav", v)
    var showTorch: Boolean get() = Prefs.bool("isl_torch", true); set(v) = Prefs.set("isl_torch", v)
    var showRinger: Boolean get() = Prefs.bool("isl_ringer", true); set(v) = Prefs.set("isl_ringer", v)
    var showUnlock: Boolean get() = Prefs.bool("isl_unlock", true); set(v) = Prefs.set("isl_unlock", v)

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
