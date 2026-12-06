package com.unicosystem.app.core.shizuku

import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Build
import android.view.Surface
import android.os.Binder
import android.os.Parcel
import android.os.Process
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import android.view.KeyEvent
import java.io.BufferedReader
import java.io.InputStreamReader
import java.lang.reflect.Method
import java.util.concurrent.TimeUnit

/**
 * Runs inside the Shizuku user-service process (shell / root identity, no hidden-API limits).
 * It is a hand-rolled Binder so no AIDL tooling is needed: the client side lives in [Priv].
 *
 * Shizuku instantiates this class by reflection; both constructors are required to exist.
 */
class PrivService() : Binder() {
    private var base: Context? = null
    constructor(context: Context) : this() { base = context }

    companion object {
        const val DESCRIPTOR = "com.unicosystem.app.IPriv"
        const val TX_EXEC = 1
        const val TX_TOUCH = 2
        const val TX_KEY = 3
        const val TX_PING = 4
        /** v2.2 app windows: a virtual display an app runs on, shown wherever its surface is. */
        const val TX_VD_CREATE = 5
        const val TX_VD_SURFACE = 6
        const val TX_VD_RESIZE = 7
        const val TX_VD_RELEASE = 8
        const val TX_KEY_DISPLAY = 9
        const val TX_TEXT_DISPLAY = 10
        /** Reserved by Shizuku: asks a user service to clean up and exit. */
        const val TX_DESTROY = 16777115
    }

    private val inputManager: Any? by lazy {
        val candidates = arrayOf("android.hardware.input.InputManagerGlobal", "android.hardware.input.InputManager")
        var found: Any? = null
        for (cn in candidates) {
            try {
                found = Class.forName(cn).getMethod("getInstance").invoke(null)
                if (found != null) break
            } catch (_: Throwable) {}
        }
        found
    }

    private val injectMethod: Method? by lazy {
        val im = inputManager ?: return@lazy null
        try {
            im.javaClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
        } catch (_: Throwable) { null }
    }

    private val setDisplayId: Method? by lazy {
        try { InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType) } catch (_: Throwable) { null }
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        when (code) {
            TX_PING -> {
                data.enforceInterface(DESCRIPTOR)
                reply?.writeNoException()
                reply?.writeInt(Process.myUid())
                return true
            }
            TX_EXEC -> {
                data.enforceInterface(DESCRIPTOR)
                val cmd = data.readString() ?: ""
                val timeout = data.readInt()
                val out = exec(cmd, timeout)
                reply?.writeNoException()
                reply?.writeString(out)
                return true
            }
            TX_TOUCH -> {
                data.enforceInterface(DESCRIPTOR)
                val action = data.readInt()
                val n = data.readInt()
                val ids = IntArray(n)
                val xs = FloatArray(n)
                val ys = FloatArray(n)
                for (i in 0 until n) { ids[i] = data.readInt(); xs[i] = data.readFloat(); ys[i] = data.readFloat() }
                val downTime = data.readLong()
                val display = data.readInt()
                val ok = injectTouch(action, ids, xs, ys, downTime, display)
                reply?.writeNoException()
                reply?.writeInt(if (ok) 1 else 0)
                return true
            }
            TX_KEY -> {
                data.enforceInterface(DESCRIPTOR)
                val keyCode = data.readInt()
                val action = data.readInt()
                val ok = injectKey(keyCode, action)
                reply?.writeNoException()
                reply?.writeInt(if (ok) 1 else 0)
                return true
            }
            TX_VD_CREATE -> {
                data.enforceInterface(DESCRIPTOR)
                val name = data.readString() ?: "UniCosystem window"
                val w = data.readInt(); val h = data.readInt(); val dpi = data.readInt()
                val surface = if (data.readInt() != 0) Surface.CREATOR.createFromParcel(data) else null
                val (id, err) = createDisplay(name, w, h, dpi, surface)
                reply?.writeNoException()
                reply?.writeInt(id)
                reply?.writeString(err)
                return true
            }
            TX_VD_SURFACE -> {
                data.enforceInterface(DESCRIPTOR)
                val id = data.readInt()
                val surface = if (data.readInt() != 0) Surface.CREATOR.createFromParcel(data) else null
                val vd = synchronized(displays) { displays[id] }
                val ok = try { vd?.surface = surface; vd != null } catch (_: Throwable) { false }
                reply?.writeNoException()
                reply?.writeInt(if (ok) 1 else 0)
                return true
            }
            TX_VD_RESIZE -> {
                data.enforceInterface(DESCRIPTOR)
                val id = data.readInt(); val w = data.readInt(); val h = data.readInt(); val dpi = data.readInt()
                val vd = synchronized(displays) { displays[id] }
                val ok = try { vd?.resize(w, h, dpi); vd != null } catch (_: Throwable) { false }
                reply?.writeNoException()
                reply?.writeInt(if (ok) 1 else 0)
                return true
            }
            TX_VD_RELEASE -> {
                data.enforceInterface(DESCRIPTOR)
                val id = data.readInt()
                val vd = synchronized(displays) { displays.remove(id) }
                try { vd?.release() } catch (_: Throwable) {}
                reply?.writeNoException()
                reply?.writeInt(if (vd != null) 1 else 0)
                return true
            }
            TX_KEY_DISPLAY -> {
                data.enforceInterface(DESCRIPTOR)
                val keyCode = data.readInt(); val action = data.readInt(); val display = data.readInt()
                val ok = injectKey(keyCode, action, display)
                reply?.writeNoException()
                reply?.writeInt(if (ok) 1 else 0)
                return true
            }
            TX_TEXT_DISPLAY -> {
                data.enforceInterface(DESCRIPTOR)
                val text = data.readString() ?: ""; val display = data.readInt()
                val ok = injectText(text, display)
                reply?.writeNoException()
                reply?.writeInt(if (ok) 1 else 0)
                return true
            }
            TX_DESTROY -> {
                synchronized(displays) { for (vd in displays.values) try { vd.release() } catch (_: Throwable) {}; displays.clear() }
                reply?.writeNoException()
                // Give the reply a moment to flush, then end this helper process.
                Thread { try { Thread.sleep(100) } catch (_: Throwable) {}; System.exit(0) }.start()
                return true
            }
        }
        return super.onTransact(code, data, reply, flags)
    }

    private fun exec(cmd: String, timeoutMs: Int): String {
        return try {
            val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
            val sb = StringBuilder()
            val reader = Thread {
                try {
                    BufferedReader(InputStreamReader(p.inputStream)).use { r ->
                        var line = r.readLine()
                        while (line != null && sb.length < 200_000) { sb.append(line).append('\n'); line = r.readLine() }
                    }
                } catch (_: Throwable) {}
            }
            reader.start()
            val done = p.waitFor(timeoutMs.toLong().coerceAtLeast(500), TimeUnit.MILLISECONDS)
            if (!done) p.destroyForcibly()
            reader.join(500)
            sb.toString()
        } catch (t: Throwable) {
            "ERR: ${t.message}"
        }
    }

    private fun inject(ev: InputEvent): Boolean {
        val im = inputManager ?: return false
        val m = injectMethod ?: return false
        return try {
            m.invoke(im, ev, 0)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun injectTouch(action: Int, ids: IntArray, xs: FloatArray, ys: FloatArray, downTime: Long, display: Int): Boolean {
        val n = ids.size
        if (n == 0) return false
        val props = Array(n) { i -> MotionEvent.PointerProperties().also { it.id = ids[i]; it.toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = Array(n) { i -> MotionEvent.PointerCoords().also { it.x = xs[i]; it.y = ys[i]; it.pressure = 1f; it.size = 1f } }
        val now = SystemClock.uptimeMillis()
        val ev = MotionEvent.obtain(
            if (downTime > 0) downTime else now, now, action, n, props, coords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
        )
        return try {
            if (display > 0) try { setDisplayId?.invoke(ev, display) } catch (_: Throwable) {}
            inject(ev)
        } finally {
            ev.recycle()
        }
    }

    private fun injectKey(keyCode: Int, action: Int, display: Int = 0): Boolean {
        val now = SystemClock.uptimeMillis()
        val ev = KeyEvent(now, now, action, keyCode, 0, 0, -1, 0, 0, InputDevice.SOURCE_KEYBOARD)
        if (display > 0) try { setDisplayId?.invoke(ev, display) } catch (_: Throwable) {}
        return inject(ev)
    }

    /** Types [text] on [display] as key presses (what `input text` does, without starting a process). */
    private fun injectText(text: String, display: Int): Boolean {
        val map = try { android.view.KeyCharacterMap.load(android.view.KeyCharacterMap.VIRTUAL_KEYBOARD) } catch (_: Throwable) { return false }
        val events = map.getEvents(text.toCharArray()) ?: return false
        var ok = true
        for (e in events) {
            val now = SystemClock.uptimeMillis()
            val ev = KeyEvent(now, now, e.action, e.keyCode, 0, e.metaState, -1, 0, 0, InputDevice.SOURCE_KEYBOARD)
            if (display > 0) try { setDisplayId?.invoke(ev, display) } catch (_: Throwable) {}
            if (!inject(ev)) ok = false
        }
        return ok
    }

    // ---- virtual displays (app windows) ------------------------------------------------------

    private val displays = HashMap<Int, VirtualDisplay>()

    /**
     * A context that says it is this process's own package (the shell, when Shizuku runs through
     * ADB), so the display service accepts a virtual display from this uid.
     */
    private class AsUid(b: Context, private val pkg: String) : ContextWrapper(b) {
        override fun getPackageName(): String = pkg
        override fun getOpPackageName(): String = pkg
        override fun getApplicationContext(): Context = this
        @android.annotation.TargetApi(31)
        override fun getAttributionSource(): AttributionSource = AttributionSource.Builder(Process.myUid()).setPackageName(pkg).build()
    }

    private fun createDisplay(name: String, w: Int, h: Int, dpi: Int, surface: Surface?): Pair<Int, String> {
        val b = base ?: return -1 to "The helper started without a context (update Shizuku)"
        val pkgs = (try { b.packageManager.getPackagesForUid(Process.myUid())?.toList() } catch (_: Throwable) { null } ?: emptyList()) + "com.android.shell"
        // public + own content + touch, destroyed with the display; trusted/unlocked where allowed
        val baseFlags = 1 or 8 or 64 or 128 or 256
        val extra = if (Build.VERSION.SDK_INT >= 33) 1024 or 2048 or 4096 or 8192 else 0
        var err = "Couldn't create the window"
        for (pkg in pkgs.distinct()) {
            val ctx = AsUid(b, pkg)
            val dm = try {
                DisplayManager::class.java.getDeclaredConstructor(Context::class.java).also { it.isAccessible = true }.newInstance(ctx)
            } catch (t: Throwable) { err = "No display service: ${t.message}"; continue }
            for (flags in if (extra != 0) intArrayOf(baseFlags or extra, baseFlags) else intArrayOf(baseFlags)) {
                try {
                    val vd = dm.createVirtualDisplay(name, w, h, dpi, surface, flags) ?: continue
                    val id = vd.display.displayId
                    synchronized(displays) { displays[id] = vd }
                    return id to ""
                } catch (t: Throwable) { err = t.message ?: t.javaClass.simpleName }
            }
        }
        return -1 to err
    }
}
