package com.unicosystem.app.feature.clipboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.crypto.Crypto
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.Msg
import com.unicosystem.app.core.net.PacketReader
import com.unicosystem.app.core.net.PacketWriter
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.core.toHex

/**
 * Universal clipboard.
 *
 * Android only lets the focused app read the clipboard, so when something is copied while another
 * app is in front we briefly show a 1px focusable overlay (we then ARE the focused window), read
 * the clip and drop the overlay again. That is optional (Settings -> Clipboard).
 */
object ClipboardSync {
    private lateinit var app: Context
    private var cm: ClipboardManager? = null
    private var started = false
    private var lastHash = ""
    private var reading = false
    private val maxChars = 400_000

    private val listener = ClipboardManager.OnPrimaryClipChangedListener { onLocalChange() }

    fun start(ctx: Context) {
        if (started) return
        started = true
        app = ctx.applicationContext
        cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm!!.addPrimaryClipChangedListener(listener)
        Hub.on(Msg.CLIP) { link, body -> onRemote(link, body) }
        Diag.log("clip", "started")
    }

    fun stop() {
        if (!started) return
        started = false
        try { cm?.removePrimaryClipChangedListener(listener) } catch (_: Throwable) {}
    }

    private fun enabled() = Prefs.moduleOn(Prefs.Module.CLIPBOARD, true)

    private fun onLocalChange() {
        if (!enabled() || !Prefs.bool("clip_auto_send", true)) return
        if (Hub.peers().isEmpty()) return
        val text = readNow()
        if (text != null) { sendText(text); return }
        if (Prefs.bool("clip_bg_capture", true) && Perms.canOverlay(app)) grabWithFocus()
    }

    private fun readNow(): String? = try {
        val c = cm?.primaryClip
        if (c != null && c.itemCount > 0) c.getItemAt(0).coerceToText(app)?.toString() else null
    } catch (_: Throwable) { null }

    private fun sendText(text: String) {
        if (text.isEmpty() || text.length > maxChars) return
        val h = Crypto.sha256(text.toByteArray()).toHex()
        if (h == lastHash) return
        lastHash = h
        val pkt = PacketWriter().str(text).str(h).build()
        Hub.broadcast(Msg.CLIP, pkt)
        ClipHistory.add(text, "Sent")
        Diag.log("clip", "sent ${text.length} chars")
    }

    /** Manual "send now" (button / island / gesture). Reads while our own UI has focus. */
    fun sendCurrentNow(): Boolean {
        if (!started) return false
        val t = readNow()
        if (t.isNullOrEmpty()) {
            if (Perms.canOverlay(app)) { grabWithFocus(force = true); return true }
            return false
        }
        lastHash = ""
        sendText(t)
        return true
    }

    private fun onRemote(link: PeerLink, body: ByteArray) {
        if (!enabled() || !Prefs.bool("clip_auto_apply", true)) return
        val r = PacketReader(body)
        val text = r.str()
        val h = r.str()
        if (text.length > maxChars) return
        lastHash = h // prevents echoing it straight back
        ClipHistory.add(text, "From ${link.peerName}")
        Ui.post {
            try {
                cm?.setPrimaryClip(ClipData.newPlainText("UniCosystem", text))
                Toast.makeText(app, "Clipboard from ${link.peerName}", Toast.LENGTH_SHORT).show()
            } catch (t: Throwable) { Diag.err("clip", "apply", t) }
        }
    }

    // ---- focus trick ----------------------------------------------------------------------

    private fun grabWithFocus(force: Boolean = false) {
        if (reading) return
        reading = true
        Ui.post {
            val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val v = View(app)
            val lp = WindowManager.LayoutParams(
                1, 1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.TOP or Gravity.START
            lp.alpha = 0f
            try {
                wm.addView(v, lp)
            } catch (t: Throwable) {
                reading = false
                return@post
            }
            Ui.postDelayed(90) {
                try {
                    val t = readNow()
                    if (!t.isNullOrEmpty()) { if (force) lastHash = ""; sendText(t) }
                } finally {
                    try { wm.removeView(v) } catch (_: Throwable) {}
                    reading = false
                }
            }
        }
    }
}
