package com.unicosystem.app.core.optimizer

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.shizuku.Priv
import java.util.concurrent.Executors

/** What one optimisation stage promises, written so it can be shown to the user verbatim. */
class StageInfo(
    val id: Int,
    val title: String,
    val tagline: String,
    val ram: String,
    val cpu: String,
    val battery: String
)

/** Concrete numbers a stage resolves to. */
data class Tuning(
    val tickMs: Long,
    val gifFps: Int,
    val gifPauseSec: Int,
    val brightness: Float,
    val pixelShiftSec: Int,
    val udfAnimFps: Int,
    val hostClean: Int
)

data class Telemetry(
    val ramTotalMb: Long,
    val ramFreeMb: Long,
    val appCpuPct: Float,
    val batteryPct: Int,
    val batteryTempC: Float,
    val thermal: String
)

/** The three optimisation stages shared by the AOD and the fingerprint (UDF) screens. */
object Optimizer {
    const val MINIMUM = 0
    const val BALANCE = 1
    const val PERFORMANCE = 2

    val stages = listOf(
        StageInfo(
            MINIMUM, "Minimum", "Smallest footprint. Lowest power use.",
            "Keeps one decoded GIF frame, drops caches when the display starts.",
            "Redraws once a minute, GIF freezes after 10 s, no idle animations.",
            "Very dim panel, content shifts every 2 min against burn-in, seconds hidden."
        ),
        StageInfo(
            BALANCE, "Balance", "Smooth enough, still frugal.",
            "Trims background apps once when the display starts.",
            "Clock ticks every second, GIF at 15 fps, light idle animation.",
            "Low brightness, content shifts every minute."
        ),
        StageInfo(
            PERFORMANCE, "Performance", "Fluid motion first.",
            "Full clean (background apps and caches) before the display starts, GIF stays decoded.",
            "250 ms clock updates, GIF at 30 fps, 60 fps fingerprint animations.",
            "Brighter panel and more activity: uses the most battery of the three."
        )
    )

    fun tuning(stage: Int): Tuning = when (stage) {
        MINIMUM -> Tuning(60_000, 8, 10, 0.012f, 120, 24, 0)
        PERFORMANCE -> Tuning(250, 30, 0, 0.12f, 45, 60, 2)
        else -> Tuning(1_000, 15, 0, 0.045f, 60, 40, 1)
    }

    // ---- profiles (shared by AOD and UDF) ----------------------------------------------------

    const val PROFILE_MINIMAL = 0
    const val PROFILE_BALANCE = 1
    const val PROFILE_PERFORMANCE = 2
    const val PROFILE_CUSTOM = 3
    val profileNames = listOf("Minimal", "Balance", "Performance", "Custom")

    /** Resolves the active tuning for a feature prefix ("aod" or "udf"), honouring Custom overrides. */
    fun resolve(prefix: String): Tuning {
        return when (val p = Prefs.int("${prefix}_profile", PROFILE_BALANCE)) {
            PROFILE_CUSTOM -> {
                val base = tuning(Prefs.int("${prefix}_c_stage", BALANCE))
                base.copy(
                    brightness = Prefs.float("${prefix}_c_bright", base.brightness * 100f) / 100f,
                    tickMs = Prefs.int("${prefix}_c_tick", base.tickMs.toInt()).toLong(),
                    gifFps = Prefs.int("${prefix}_c_gifps", base.gifFps),
                    pixelShiftSec = Prefs.int("${prefix}_c_shift", base.pixelShiftSec),
                    udfAnimFps = Prefs.int("${prefix}_c_udffps", base.udfAnimFps)
                )
            }
            else -> tuning(p.coerceIn(0, 2))
        }
    }

    fun stageOf(prefix: String): Int {
        val p = Prefs.int("${prefix}_profile", PROFILE_BALANCE)
        return if (p == PROFILE_CUSTOM) Prefs.int("${prefix}_c_stage", BALANCE) else p.coerceIn(0, 2)
    }

    // ---- telemetry ---------------------------------------------------------------------------

    private var lastCpuMs = 0L
    private var lastWall = 0L

    fun snapshot(ctx: Context): Telemetry {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val cpuNow = Process.getElapsedCpuTime()
        val wall = SystemClock.elapsedRealtime()
        var cpu = 0f
        if (lastWall != 0L && wall > lastWall) cpu = ((cpuNow - lastCpuMs).toFloat() / (wall - lastWall) * 100f).coerceIn(0f, 100f)
        lastCpuMs = cpuNow; lastWall = wall

        var pct = -1
        var temp = 0f
        try {
            val i: Intent? = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (i != null) {
                val l = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val s = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                if (l >= 0 && s > 0) pct = l * 100 / s
                temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
            }
        } catch (_: Throwable) {}
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        val th = if (Build.VERSION.SDK_INT >= 29) when (pm.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "Cool"
            PowerManager.THERMAL_STATUS_LIGHT -> "Warm"
            PowerManager.THERMAL_STATUS_MODERATE -> "Hot"
            else -> "Throttling"
        } else "n/a"
        return Telemetry(mi.totalMem / 1048576, mi.availMem / 1048576, cpu, pct, temp, th)
    }

    // ---- host cleaning (needs Shizuku for the system-wide part) -------------------------------

    private val pool = Executors.newSingleThreadExecutor { r -> Thread(r, "uni-optimizer").also { it.isDaemon = true } }

    /** level 0 = nothing, 1 = background apps, 2 = background apps + caches. */
    fun clean(ctx: Context, level: Int, done: ((String) -> Unit)? = null) {
        if (level <= 0) { done?.let { Ui.post { it("Nothing to do") } }; return }
        pool.execute {
            val before = snapshot(ctx).ramFreeMb
            val msg: String
            if (!Priv.isReady) {
                // Without Shizuku we can only release our own memory.
                (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).let { }
                System.runFinalization()
                msg = "Released this app's memory. Start Shizuku for a system-wide clean."
            } else {
                Priv.exec("am kill-all", 6000)
                if (level >= 2) Priv.exec("pm trim-caches 8G", 20000)
                SystemClock.sleep(600)
                val after = snapshot(ctx).ramFreeMb
                val gained = (after - before).coerceAtLeast(0)
                msg = "Freed about $gained MB of RAM"
            }
            Diag.log("optimizer", msg)
            if (done != null) Ui.post { done(msg) }
        }
    }

    /** Parses `dumpsys meminfo` into "name -> MB" for the biggest memory users. */
    fun topMemory(count: Int, done: (List<Pair<String, Int>>) -> Unit) {
        pool.execute {
            val out = Priv.exec("dumpsys meminfo", 12000)
            val res = ArrayList<Pair<String, Int>>()
            if (out != null) {
                var inSection = false
                for (line in out.lineSequence()) {
                    if (line.startsWith("Total PSS by process")) { inSection = true; continue }
                    if (inSection) {
                        if (line.isBlank()) break
                        val m = Regex("^\\s*([\\d,]+)K: (\\S+)").find(line) ?: continue
                        val kb = m.groupValues[1].replace(",", "").toIntOrNull() ?: continue
                        res.add(m.groupValues[2] to kb / 1024)
                        if (res.size >= count) break
                    }
                }
            }
            Ui.post { done(res) }
        }
    }
}
