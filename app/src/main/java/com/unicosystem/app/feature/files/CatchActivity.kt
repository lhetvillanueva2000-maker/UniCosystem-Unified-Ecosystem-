package com.unicosystem.app.feature.files

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.TextView
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.feature.gestures.AirBridge
import com.unicosystem.app.feature.gestures.AirWeb
import com.unicosystem.app.ui.OverlayActivity
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.caption
import com.unicosystem.app.ui.kit.hbox
import com.unicosystem.app.ui.kit.heading

/**
 * Opens on your other devices when one of them grabs files ([AirDrop]). Show a closed hand to the
 * camera, then open it, to catch them (or tap Catch). Closes by itself when the files are on their
 * way, when another device caught them, or after a minute.
 */
class CatchActivity : OverlayActivity() {
    companion object {
        @Volatile private var current: CatchActivity? = null

        /** Closes the catch screen for drop [id], with an optional message. */
        fun close(id: String, msg: String?) {
            val c = current ?: return
            if (c.dropId != id) return
            if (!msg.isNullOrEmpty()) android.widget.Toast.makeText(c, msg, android.widget.Toast.LENGTH_SHORT).show()
            c.finish()
        }
    }

    private var dropId = ""
    private var peerId = ""
    private var from = ""
    private var web: WebView? = null
    private var pulled = false
    private var status: TextView? = null
    private val expire = Runnable { finish() }
    private val noAnswer = Runnable {
        if (!isFinishing) { status?.text = "$from didn't answer. Try again."; pulled = false; web?.evaluateJavascript("window.uniReset && uniReset()", null) }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        current = this
        load(intent)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        load(i)
    }

    private fun load(i: Intent) {
        dropId = i.getStringExtra("id") ?: ""
        peerId = i.getStringExtra("peer") ?: ""
        from = i.getStringExtra("from") ?: "Your device"
        pulled = false
        val until = i.getLongExtra("until", System.currentTimeMillis() + AirDrop.HOLD_MS)
        root.removeCallbacks(expire)
        root.postDelayed(expire, (until - System.currentTimeMillis()).coerceIn(3000L, AirDrop.HOLD_MS))
        build(i.getStringExtra("summary") ?: "")
    }

    private fun build(summary: String) {
        web?.let { it.evaluateJavascript("uniStop()", null); (it.parent as? FrameLayout)?.removeView(it); it.destroy() }
        web = null
        body.removeAllViews()
        body.add(heading("Catch from $from"), bottom = 4)
        if (summary.isNotEmpty()) body.add(caption(summary), bottom = 12)
        if (Perms.camera(this)) addCamera() else requestPermissions(arrayOf(Manifest.permission.CAMERA), 54)
        val st = caption("Show a closed hand to the camera, then open it.")
        status = st
        body.add(st, bottom = 12)
        val row = hbox()
        row.add(GlassButton(this, "Not now") { finish() }, w = 0, weight = 1f, right = 10)
        row.add(GlassButton(this, "Catch", primary = true) { doCatch() }, w = 0, weight = 1f)
        body.add(row)
    }

    private fun addCamera() {
        val frame = FrameLayout(this)
        frame.clipToOutline = true
        frame.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, 22f.dp) }
        }
        val wv = WebView(this)
        AirWeb.setup(this, wv, AirBridge(shareGestureCb = { s ->
            Ui.post {
                when (s) {
                    "FIST" -> if (!pulled) status?.text = "Now open your hand"
                    "CATCH" -> doCatch()
                }
            }
        }))
        web = wv
        frame.addView(wv, FrameLayout.LayoutParams(-1, -1))
        val perf = when (Prefs.int("air_latency", 0)) { 1 -> "high"; 2 -> "low"; else -> "balanced" }
        wv.loadUrl(AirWeb.url("share.html", "perf=$perf&mode=catch"))
        body.add(frame, h = 200.dpi, bottom = 12)
    }

    private fun doCatch() {
        if (pulled) return
        val link = Hub.link(peerId)
        if (link == null) { status?.text = "$from isn't connected any more"; root.postDelayed({ finish() }, 1500); return }
        pulled = true
        status?.text = "Catching…"
        root.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
        AirDrop.pull(link, dropId)
        root.removeCallbacks(noAnswer)
        root.postDelayed(noAnswer, 8000)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        if (code == 54 && res.isNotEmpty() && res[0] == PackageManager.PERMISSION_GRANTED && web == null && !isFinishing) {
            val idx = 2.coerceAtMost(body.childCount)
            addCamera()
            // keep the camera above the status line and buttons
            val frame = body.getChildAt(body.childCount - 1)
            body.removeView(frame)
            body.addView(frame, idx)
        }
    }

    override fun onDestroy() {
        if (current === this) current = null
        root.removeCallbacks(expire)
        root.removeCallbacks(noAnswer)
        web?.let { it.evaluateJavascript("uniStop()", null); it.destroy() }
        web = null
        super.onDestroy()
    }
}
