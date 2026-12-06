package com.unicosystem.app.feature.island

import com.unicosystem.app.core.Prefs

/** Every Dynamic Island setting. Defaults follow the iOS look: small black pill, springy motion. */
object IslandConfig {
    val enabled: Boolean get() = Prefs.moduleOn(Prefs.Module.ISLAND, false)

    var idleVisible: Boolean get() = Prefs.bool("isl_idle", false); set(v) = Prefs.set("isl_idle", v)
    var widthDp: Int get() = Prefs.int("isl_w", 120); set(v) = Prefs.set("isl_w", v)
    var heightDp: Int get() = Prefs.int("isl_h", 34); set(v) = Prefs.set("isl_h", v)
    var offsetYDp: Int get() = Prefs.int("isl_y", 8); set(v) = Prefs.set("isl_y", v)
    var offsetXDp: Int get() = Prefs.int("isl_x", 0); set(v) = Prefs.set("isl_x", v)
    var expandedWidthDp: Int get() = Prefs.int("isl_ew", 352); set(v) = Prefs.set("isl_ew", v)
    /** 0 = very bouncy ... 100 = no overshoot. */
    var smooth: Int get() = Prefs.int("isl_smooth", 35); set(v) = Prefs.set("isl_smooth", v)
    var haptics: Boolean get() = Prefs.bool("isl_haptics", true); set(v) = Prefs.set("isl_haptics", v)
    var autoHideSec: Int get() = Prefs.int("isl_autohide", 6); set(v) = Prefs.set("isl_autohide", v)
    /** 0 = solid black, 1 = glass */
    var look: Int get() = Prefs.int("isl_look", 0); set(v) = Prefs.set("isl_look", v)

    var showMedia: Boolean get() = Prefs.bool("isl_media", true); set(v) = Prefs.set("isl_media", v)
    var showCharging: Boolean get() = Prefs.bool("isl_charge", true); set(v) = Prefs.set("isl_charge", v)
    var showCalls: Boolean get() = Prefs.bool("isl_call", true); set(v) = Prefs.set("isl_call", v)
    var showNotifs: Boolean get() = Prefs.bool("isl_notif", true); set(v) = Prefs.set("isl_notif", v)
    var showBluetooth: Boolean get() = Prefs.bool("isl_bt", true); set(v) = Prefs.set("isl_bt", v)
    var showEco: Boolean get() = Prefs.bool("isl_eco", true); set(v) = Prefs.set("isl_eco", v)

    /** 0 = notifications from every app, 1 = only the selected apps. */
    var appMode: Int get() = Prefs.int("isl_appmode", 0); set(v) = Prefs.set("isl_appmode", v)
    var apps: Set<String> get() = Prefs.strSet("isl_apps"); set(v) = Prefs.setStrSet("isl_apps", v)

    const val G_EXPAND = 0
    const val G_OPEN = 1
    const val G_PLAYPAUSE = 2
    const val G_DISMISS = 3
    const val G_NONE = 4
    val gestureNames = listOf("Expand / collapse", "Open the app", "Play / pause", "Dismiss", "Nothing")

    var onTap: Int get() = Prefs.int("isl_g_tap", G_EXPAND); set(v) = Prefs.set("isl_g_tap", v)
    var onLong: Int get() = Prefs.int("isl_g_long", G_OPEN); set(v) = Prefs.set("isl_g_long", v)
    var onSwipeUp: Int get() = Prefs.int("isl_g_up", G_DISMISS); set(v) = Prefs.set("isl_g_up", v)
}
