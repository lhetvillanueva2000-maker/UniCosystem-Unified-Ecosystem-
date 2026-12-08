package com.unicosystem.app.feature.aod

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.provider.Settings

/**
 * Does this phone have its own always-on display? Those use the screen's low-power mode (the panel
 * refreshes ~1×/s and the processor sleeps), which no app can use. UniCosystem's AOD has to keep the
 * screen awake, so on these phones the built-in one is the better choice and ours is marked
 * unavailable, with the reason.
 */
object SystemAod {
    class Found(val name: String, val reason: String, val settings: Intent?)

    private val vendorApps = listOf(
        "com.samsung.android.app.aodservice" to "Samsung's Always On Display",
        "com.miui.aod" to "Xiaomi's Always-on display",
        "com.oneplus.aod" to "OnePlus' Always-on display",
        "com.oplus.aod" to "the always-on display of ColorOS / OxygenOS",
        "com.coloros.aod" to "ColorOS' always-on display",
        "com.huawei.aod" to "Huawei's Always On Display",
        "com.hihonor.aod" to "Honor's Always On Display",
        "com.vivo.nightpearl" to "vivo's always-on display",
        "com.motorola.motodisplay" to "Moto Display",
        "com.nothing.aod" to "Nothing's always-on display",
        "com.asus.aod" to "ASUS' Always-on Panel",
        "com.sonymobile.aod" to "Sony's Ambient display"
    )

    /** The phone's own AOD, or null when it has none (UniCosystem's can be used). */
    fun detect(ctx: Context): Found? {
        val pm = ctx.packageManager
        for ((pkg, name) in vendorApps) {
            val installed = try { pm.getApplicationInfo(pkg, 0).enabled } catch (_: Throwable) { false }
            if (installed) return Found(name, "This phone has $name built in. It uses the screen's low-power mode, which apps can't use, so it lasts much longer on battery than UniCosystem's could. Turn it on in the phone's Settings (Lock screen or Display).", lockScreenSettings())
        }
        // Pixel and other phones with Android's own "Always show time and info"
        if (frameworkBool("config_dozeAlwaysOnDisplayAvailable")) {
            return Found("Always show time and info", "This phone has Android's own always-on display (Settings → Display → Lock screen → \"Always show time and info\"). It uses the screen's low-power mode, which apps can't use, so it is far better on battery than UniCosystem's.", lockScreenSettings())
        }
        // a vendor AOD we don't know by name, but that is switched on
        val on = try { Settings.Secure.getInt(ctx.contentResolver, "doze_always_on", 0) == 1 } catch (_: Throwable) { false }
        if (on) return Found("Always-on display", "This phone's own always-on display is switched on. Two at once would fight over the screen and use more battery.", lockScreenSettings())
        return null
    }

    private fun frameworkBool(name: String): Boolean = try {
        val id = Resources.getSystem().getIdentifier(name, "bool", "android")
        id != 0 && Resources.getSystem().getBoolean(id)
    } catch (_: Throwable) { false }

    private fun lockScreenSettings(): Intent =
        Intent("android.settings.LOCK_SCREEN_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Use UniCosystem's AOD even though the phone has its own (your choice). */
    var override: Boolean
        get() = com.unicosystem.app.core.Prefs.bool("aod_override_system", false)
        set(v) = com.unicosystem.app.core.Prefs.set("aod_override_system", v)

    fun blocked(ctx: Context): Found? = if (override) null else detect(ctx)
}
