package com.unicosystem.app.core

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import java.util.concurrent.CopyOnWriteArrayList

/** The decisions behind [Power], without Android, so they can be tested. */
object PowerRules {
    const val AUTO = 0
    const val FULL = 1
    const val SAVER = 2

    /** At or below this (and not charging), Automatic switches to Saver. */
    const val LOW_BATTERY = 20

    /** An older or entry-level phone: low-RAM flag, under 3.5 GB of memory, or 4 cores or fewer. */
    fun isOldPhone(lowRamFlag: Boolean, memBytes: Long, cores: Int): Boolean =
        lowRamFlag || (memBytes in 1 until 3_758_096_384L) || (cores in 1..4)

    fun saver(mode: Int, oldPhone: Boolean, systemSaver: Boolean, level: Int, charging: Boolean): Boolean = when (mode) {
        FULL -> false
        SAVER -> true
        else -> oldPhone || systemSaver || (level in 0..LOW_BATTERY && !charging)
    }

    /** Seconds between discovery beacons. */
    fun beaconEvery(screenOn: Boolean, saver: Boolean, pairing: Boolean): Int = when {
        pairing -> 1
        !screenOn -> if (saver) 20 else 10
        saver -> 4
        else -> 2
    }

    /** Seconds between status updates to linked devices (battery, name, what's playing). */
    fun stateEvery(screenOn: Boolean, saver: Boolean): Int = when {
        !screenOn -> if (saver) 120 else 60
        saver -> 30
        else -> 15
    }

    /** Seconds between keep-alives on a quiet link. Linked devices drop a link after 20 s of silence. */
    fun pingEvery(screenOn: Boolean): Long = if (screenOn) 4L else 8L
}

/**
 * Battery policy, in one place. Settings → General → Battery has three modes:
 *  - Automatic (default): full speed, but Saver turns itself on for older phones, when Android's
 *    battery saver is on, and at 20 % or less when not charging.
 *  - Full speed: never restricted.
 *  - Saver: always restricted.
 *
 * Whatever the mode, a phone with its screen off sends fewer discovery beacons and status updates,
 * slower keep-alives, and lets go of the Wi-Fi multicast lock (which keeps the Wi-Fi chip awake).
 * Saver also lowers the gesture camera's picture and frame rate, the screen-share frame rate, and
 * turns off decorative animations.
 */
object Power {
    var mode: Int
        get() = Prefs.int("power_mode", PowerRules.AUTO)
        set(v) { Prefs.set("power_mode", v); recompute() }

    @Volatile var screenOn = true; private set
    @Volatile var charging = false; private set
    @Volatile var level = 100; private set
    @Volatile var systemSaver = false; private set
    @Volatile var saver = false; private set
    @Volatile var oldPhone = false; private set
    /** Why this counts as an older phone, for Settings. */
    var oldPhoneWhy = ""; private set

    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private var started = false

    fun listen(l: () -> Unit) { listeners.add(l) }
    fun unlisten(l: () -> Unit) { listeners.remove(l) }

    fun init(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val cores = Runtime.getRuntime().availableProcessors()
        oldPhone = PowerRules.isOldPhone(am.isLowRamDevice, mi.totalMem, cores)
        oldPhoneWhy = when {
            am.isLowRamDevice -> "Android marks this phone as a low-memory device"
            mi.totalMem in 1 until 3_758_096_384L -> "this phone has ${"%.1f".format(mi.totalMem / 1_073_741_824.0)} GB of memory"
            cores in 1..4 -> "this phone has $cores processor cores"
            else -> ""
        }
        val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        screenOn = pm.isInteractive
        systemSaver = pm.isPowerSaveMode
        app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { readBattery(it) }
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val before = Triple(screenOn, saver, charging)
                when (i.action) {
                    Intent.ACTION_SCREEN_ON -> screenOn = true
                    Intent.ACTION_SCREEN_OFF -> screenOn = false
                    PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> systemSaver = pm.isPowerSaveMode
                    Intent.ACTION_BATTERY_CHANGED -> readBattery(i)
                }
                saver = compute()
                // battery broadcasts come often (every 1 %, voltage, temperature): only real changes count
                if (Triple(screenOn, saver, charging) != before) tellListeners()
            }
        }, f)
        saver = compute()
        Diag.log("power", "mode ${mode}, saver $saver" + if (oldPhone) " (older phone: $oldPhoneWhy)" else "")
    }

    private fun readBattery(i: Intent) {
        val l = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val s = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        if (l >= 0) level = l * 100 / s
        val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
    }

    private fun compute() = PowerRules.saver(mode, oldPhone, systemSaver, level, charging)

    private fun recompute() {
        val was = saver
        saver = compute()
        if (was != saver) tellListeners()
    }

    private fun tellListeners() { for (l in listeners) try { l() } catch (t: Throwable) { Diag.err("power", "listener", t) } }

    /** One line for Settings: what is happening and why. */
    fun status(): String = when {
        mode == PowerRules.FULL -> "Full speed. Only the screen-off savings apply."
        mode == PowerRules.SAVER -> "Saver is on (you chose it)."
        systemSaver -> "Saver is on, because Android's battery saver is on."
        oldPhone -> "Saver is on, because $oldPhoneWhy. Choose Full speed if it feels slow."
        saver -> "Saver is on: battery at $level % and not charging."
        else -> "Full speed now. Saver turns on by itself at ${PowerRules.LOW_BATTERY} % or with Android's battery saver."
    }
}
