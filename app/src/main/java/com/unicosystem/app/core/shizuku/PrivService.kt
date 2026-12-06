package com.unicosystem.app.core.shizuku

import android.content.Context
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
    @Suppress("UNUSED_PARAMETER")
    constructor(context: Context) : this()

    companion object {
        const val DESCRIPTOR = "com.unicosystem.app.IPriv"
        const val TX_EXEC = 1
        const val TX_TOUCH = 2
        const val TX_KEY = 3
        const val TX_PING = 4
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
            TX_DESTROY -> {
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

    private fun injectKey(keyCode: Int, action: Int): Boolean {
        val now = SystemClock.uptimeMillis()
        val ev = KeyEvent(now, now, action, keyCode, 0, 0, -1, 0, 0, InputDevice.SOURCE_KEYBOARD)
        return inject(ev)
    }
}
