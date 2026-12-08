package com.unicosystem.app.core

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Central settings store. Everything the user can change in the UI lives here so that
 * every service (overlays, AOD, island, gestures...) reads the very same values.
 */
object Prefs {
    private lateinit var sp: SharedPreferences
    private val listeners = CopyOnWriteArrayList<(String) -> Unit>()
    private var registered = false
    private val spListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != null) for (l in listeners) l(key)
    }

    fun init(ctx: Context) {
        if (::sp.isInitialized) return
        sp = ctx.applicationContext.getSharedPreferences("uni_settings", Context.MODE_PRIVATE)
        if (!registered) {
            sp.registerOnSharedPreferenceChangeListener(spListener)
            registered = true
        }
        if (!sp.contains("deviceId")) {
            sp.edit().putString("deviceId", UUID.randomUUID().toString()).apply()
        }
        Metrics.reload()
    }

    /** Listen for any changed key. Returns a function that removes the listener. */
    fun listen(l: (String) -> Unit): () -> Unit {
        listeners.add(l)
        return { listeners.remove(l) }
    }

    fun int(key: String, def: Int): Int = sp.getInt(key, def)
    fun long(key: String, def: Long): Long = sp.getLong(key, def)
    fun float(key: String, def: Float): Float = sp.getFloat(key, def)
    fun bool(key: String, def: Boolean): Boolean = sp.getBoolean(key, def)
    fun str(key: String, def: String): String = sp.getString(key, def) ?: def

    fun set(key: String, v: Int) = sp.edit().putInt(key, v).apply()
    fun set(key: String, v: Long) = sp.edit().putLong(key, v).apply()
    fun set(key: String, v: Float) = sp.edit().putFloat(key, v).apply()
    fun set(key: String, v: Boolean) = sp.edit().putBoolean(key, v).apply()
    fun set(key: String, v: String) = sp.edit().putString(key, v).apply()
    fun remove(key: String) = sp.edit().remove(key).apply()

    fun strSet(key: String): Set<String> = sp.getStringSet(key, emptySet())?.toSet() ?: emptySet()
    fun setStrSet(key: String, v: Set<String>) = sp.edit().putStringSet(key, v).apply()

    // ---- commonly used typed accessors -------------------------------------------------

    val deviceId: String get() = str("deviceId", "unknown")
    var deviceName: String
        get() = str("deviceName", defaultName())
        set(v) = set("deviceName", v)

    private fun defaultName(): String {
        val m = Build.MODEL ?: "Android"
        val manu = Build.MANUFACTURER ?: ""
        return if (m.startsWith(manu, ignoreCase = true) || manu.isEmpty()) m
        else manu.replaceFirstChar { it.uppercase() } + " " + m
    }

    /** 0 = Frosted glass, 1 = Liquid glass */
    var glassStyle: Int
        get() = int("glassStyle", 1)
        set(v) = set("glassStyle", v)
    var animationsOn: Boolean
        get() = bool("animationsOn", true)
        set(v) = set("animationsOn", v)
    var auroraOn: Boolean
        get() = bool("auroraOn", true)
        set(v) = set("auroraOn", v)
    var accent: Int
        get() = int("accent", 0)
        set(v) = set("accent", v)
    /** "Interface size" in Settings: 0.88 compact, 1.0 default, 1.12 large, 1.25 extra large. */
    var uiScale: Float
        get() = float("uiScale", 1f)
        set(v) { set("uiScale", v); Metrics.reload() }
    /** The transfer ring animation when sending / receiving files. */
    var transferRing: Boolean
        get() = bool("fx_ring", true)
        set(v) = set("fx_ring", v)
    /** The ring's look: pure white (default) or the colourful one from 2.2. */
    var transferWhite: Boolean
        get() = bool("fx_ring_white", true)
        set(v) = set("fx_ring_white", v)
    /** After a file arrives, show it as a card that floats to the middle, then shrinks away. */
    var receivedPreview: Boolean
        get() = bool("fx_preview", true)
        set(v) = set("fx_preview", v)

    fun moduleOn(key: String, def: Boolean): Boolean = bool("mod_$key", def)
    fun setModule(key: String, on: Boolean) = set("mod_$key", on)

    object Module {
        const val CLIPBOARD = "clipboard"
        const val SCREEN = "screen"
        const val FILES = "files"
        const val AIR = "air"
        const val OFFSCREEN = "offscreen"
        const val AOD = "aod"
        const val UDF = "udf"
        const val ISLAND = "island"
        const val OPTIMIZER = "optimizer"
        const val BT_SPEAKER = "speaker"
        const val REMOTE = "remote"
        const val VOICE = "voice"
    }
}
