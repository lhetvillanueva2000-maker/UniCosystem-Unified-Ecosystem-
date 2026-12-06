package com.unicosystem.app.core.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Parcel
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Ui
import rikka.shizuku.Shizuku
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Tiered privileged access.
 *
 *  Tier 1 (Shizuku running + permission granted): shell-identity helper process -> fast touch
 *          injection, best-effort permission grants (pm grant), deep memory / cache / power commands.
 *          Shizuku is NOT root: some things (overlay, accessibility, notification access) may still need the user.
 *  Tier 2 (anything else): callers must fall back to Accessibility / Notification-listener APIs.
 *
 * Nothing here ever throws to the caller: if Shizuku is missing, stopped or revoked the methods
 * simply report "not available".
 */
object Priv {
    enum class State { NOT_INSTALLED, NOT_RUNNING, NEEDS_PERMISSION, CONNECTING, READY }

    private const val REQ_CODE = 7421
    private const val SERVICE_VERSION = 5
    private const val SHIZUKU_PKG = "moe.shizuku.privileged.api"

    private lateinit var app: Context
    private var service: IBinder? = null
    private var bound = false
    private var inited = false
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "uni-priv").also { it.isDaemon = true } }
    val listeners = CopyOnWriteArrayList<() -> Unit>()

    @Volatile var isReady = false
        private set
    @Volatile var state: State = State.NOT_RUNNING
        private set

    private val args: Shizuku.UserServiceArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(app.packageName, PrivService::class.java.name))
            .daemon(false).processNameSuffix("priv").debuggable(false).version(SERVICE_VERSION)
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = binder
            isReady = binder != null && binder.pingBinder()
            Diag.log("priv", "helper connected (ready=$isReady)")
            refreshState()
            if (isReady) pool.execute { try { bootstrap() } catch (t: Throwable) { Diag.err("priv", "bootstrap", t) } }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            isReady = false
            bound = false
            Diag.log("priv", "helper disconnected")
            refreshState()
        }
    }

    fun init(ctx: Context) {
        if (inited) return
        inited = true
        app = ctx.applicationContext
        try {
            Shizuku.addBinderReceivedListenerSticky { onBinder() }
            Shizuku.addBinderDeadListener { onBinderDead() }
            Shizuku.addRequestPermissionResultListener { _, result ->
                if (result == PackageManager.PERMISSION_GRANTED) bind()
                refreshState()
            }
        } catch (t: Throwable) {
            Diag.err("priv", "shizuku init", t)
        }
        refreshState()
    }

    val isInstalled: Boolean get() = try {
        app.packageManager.getPackageInfo(SHIZUKU_PKG, 0); true
    } catch (_: Throwable) { false }

    private fun onBinder() {
        refreshState()
        if (hasPermission()) bind()
    }

    private fun onBinderDead() {
        service = null
        isReady = false
        bound = false
        refreshState()
    }

    private fun hasPermission(): Boolean = try {
        Shizuku.pingBinder() && !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) { false }

    private fun bind() {
        if (bound) return
        try {
            if (!Shizuku.pingBinder()) return
            bound = true
            Shizuku.bindUserService(args, conn)
        } catch (t: Throwable) {
            bound = false
            Diag.err("priv", "bind failed", t)
        }
    }

    fun requestPermission() {
        try {
            if (!Shizuku.pingBinder()) return
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) bind()
            else Shizuku.requestPermission(REQ_CODE)
        } catch (t: Throwable) {
            Diag.err("priv", "request permission", t)
        }
    }

    fun reconnect() {
        refreshState()
        if (hasPermission()) bind()
    }

    fun openShizukuApp(ctx: Context) {
        val i = ctx.packageManager.getLaunchIntentForPackage(SHIZUKU_PKG)
        if (i != null) { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); ctx.startActivity(i) }
    }

    private fun refreshState() {
        val s = when {
            isReady -> State.READY
            !isInstalled && !pingSafe() -> State.NOT_INSTALLED
            !pingSafe() -> State.NOT_RUNNING
            !hasPermission() -> State.NEEDS_PERMISSION
            else -> State.CONNECTING
        }
        if (s != state) {
            state = s
        }
        Ui.post { for (l in listeners) l() }
    }

    private fun pingSafe(): Boolean = try { Shizuku.pingBinder() } catch (_: Throwable) { false }

    // ---- remote calls --------------------------------------------------------------------

    private fun transact(code: Int, timeoutHint: Int = 0, write: (Parcel) -> Unit): Parcel? {
        val b = service ?: return null
        val d = Parcel.obtain()
        val r = Parcel.obtain()
        return try {
            d.writeInterfaceToken(PrivService.DESCRIPTOR)
            write(d)
            b.transact(code, d, r, 0)
            r.readException()
            r
        } catch (t: Throwable) {
            r.recycle()
            if (!b.pingBinder()) { isReady = false; service = null; refreshState() }
            null
        } finally {
            d.recycle()
        }
    }

    /** Blocking. Returns the combined stdout/stderr, or null if Tier 1 is not available. */
    fun exec(cmd: String, timeoutMs: Int = 8000): String? {
        if (!isReady) return null
        val r = transact(PrivService.TX_EXEC) { it.writeString(cmd); it.writeInt(timeoutMs) } ?: return null
        return try { r.readString() } finally { r.recycle() }
    }

    fun execAsync(cmd: String, timeoutMs: Int = 8000, done: ((String?) -> Unit)? = null) {
        pool.execute {
            val out = exec(cmd, timeoutMs)
            if (done != null) Ui.post { done(out) }
        }
    }

    /** Injects a touch event with absolute pixel coordinates on the real display. */
    fun touch(action: Int, ids: IntArray, xs: FloatArray, ys: FloatArray, downTime: Long): Boolean {
        if (!isReady) return false
        val r = transact(PrivService.TX_TOUCH) { p ->
            p.writeInt(action); p.writeInt(ids.size)
            for (i in ids.indices) { p.writeInt(ids[i]); p.writeFloat(xs[i]); p.writeFloat(ys[i]) }
            p.writeLong(downTime); p.writeInt(0)
        } ?: return false
        return try { r.readInt() == 1 } finally { r.recycle() }
    }

    // ---- app windows (virtual displays) --------------------------------------------------------

    /** Creates a display [w] x [h] that renders into [surface]. Returns its id, or -1 and why. */
    fun createDisplay(name: String, w: Int, h: Int, dpi: Int, surface: android.view.Surface?): Pair<Int, String> {
        if (!isReady) return -1 to "Shizuku isn't running"
        val r = transact(PrivService.TX_VD_CREATE) { p ->
            p.writeString(name); p.writeInt(w); p.writeInt(h); p.writeInt(dpi)
            if (surface != null) { p.writeInt(1); surface.writeToParcel(p, 0) } else p.writeInt(0)
        } ?: return -1 to "The Shizuku helper didn't answer (restart Shizuku)"
        return try { r.readInt() to (r.readString() ?: "") } catch (_: Throwable) { -1 to "Update needed: restart UniCosystem and Shizuku" } finally { r.recycle() }
    }

    fun displaySurface(id: Int, surface: android.view.Surface?): Boolean {
        val r = transact(PrivService.TX_VD_SURFACE) { p ->
            p.writeInt(id)
            if (surface != null) { p.writeInt(1); surface.writeToParcel(p, 0) } else p.writeInt(0)
        } ?: return false
        return try { r.readInt() == 1 } finally { r.recycle() }
    }

    fun resizeDisplay(id: Int, w: Int, h: Int, dpi: Int): Boolean {
        val r = transact(PrivService.TX_VD_RESIZE) { p -> p.writeInt(id); p.writeInt(w); p.writeInt(h); p.writeInt(dpi) } ?: return false
        return try { r.readInt() == 1 } finally { r.recycle() }
    }

    fun releaseDisplay(id: Int) {
        val r = transact(PrivService.TX_VD_RELEASE) { p -> p.writeInt(id) } ?: return
        r.recycle()
    }

    /** Touch on display [display] (0 = the main screen). */
    fun touchOn(display: Int, action: Int, ids: IntArray, xs: FloatArray, ys: FloatArray, downTime: Long): Boolean {
        if (!isReady) return false
        val r = transact(PrivService.TX_TOUCH) { p ->
            p.writeInt(action); p.writeInt(ids.size)
            for (i in ids.indices) { p.writeInt(ids[i]); p.writeFloat(xs[i]); p.writeFloat(ys[i]) }
            p.writeLong(downTime); p.writeInt(display)
        } ?: return false
        return try { r.readInt() == 1 } finally { r.recycle() }
    }

    fun keyOn(display: Int, keyCode: Int): Boolean {
        if (!isReady) return false
        for (action in intArrayOf(0, 1)) {
            val r = transact(PrivService.TX_KEY_DISPLAY) { it.writeInt(keyCode); it.writeInt(action); it.writeInt(display) } ?: return false
            val ok = try { r.readInt() == 1 } finally { r.recycle() }
            if (!ok) return false
        }
        return true
    }

    /** Types [text] on [display]; false when some letters have no key (use paste for those). */
    fun textOn(display: Int, text: String): Boolean {
        if (!isReady) return false
        val r = transact(PrivService.TX_TEXT_DISPLAY) { it.writeString(text); it.writeInt(display) } ?: return false
        return try { r.readInt() == 1 } finally { r.recycle() }
    }

    fun key(keyCode: Int): Boolean {
        if (!isReady) return false
        for (action in intArrayOf(0, 1)) {
            val r = transact(PrivService.TX_KEY) { it.writeInt(keyCode); it.writeInt(action) } ?: return false
            val ok = try { r.readInt() == 1 } finally { r.recycle() }
            if (!ok) return false
        }
        return true
    }

    // ---- silent setup ---------------------------------------------------------------------

    /** Grants everything the app can be granted without UI, once the helper is running. */
    private fun bootstrap() {
        val pkg = app.packageName
        val cmds = listOf(
            "pm grant $pkg android.permission.POST_NOTIFICATIONS",
            "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS",
            "pm grant $pkg android.permission.READ_PHONE_STATE",
            "pm grant $pkg android.permission.CAMERA",
            "pm grant $pkg android.permission.READ_MEDIA_IMAGES",
            "appops set $pkg SYSTEM_ALERT_WINDOW allow",
            "appops set $pkg PROJECT_MEDIA allow",
            "dumpsys deviceidle whitelist +$pkg"
        )
        for (c in cmds) exec(c, 5000)
        Diag.log("priv", "bootstrap permissions applied")
    }

    /** Enables our accessibility service and notification listener without opening Settings. */
    fun enableServices(): Boolean {
        if (!isReady) return false
        val pkg = app.packageName
        val acc = "$pkg/com.unicosystem.app.service.UniAccessibilityService"
        val nl = "$pkg/com.unicosystem.app.feature.island.UniNotificationListener"
        val cur = exec("settings get secure enabled_accessibility_services", 4000)?.trim().orEmpty()
        if (!cur.contains(acc)) {
            val v = if (cur.isEmpty() || cur == "null") acc else "$cur:$acc"
            exec("settings put secure enabled_accessibility_services $v", 4000)
            exec("settings put secure accessibility_enabled 1", 4000)
        }
        exec("cmd notification allow_listener $nl", 4000)
        return true
    }
}
