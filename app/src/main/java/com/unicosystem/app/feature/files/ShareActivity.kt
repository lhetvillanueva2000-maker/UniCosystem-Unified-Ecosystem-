package com.unicosystem.app.feature.files

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.crypto.Crypto
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.formatBytes
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.Msg
import com.unicosystem.app.core.net.PacketWriter
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.core.toHex
import com.unicosystem.app.feature.gestures.AirBridge
import com.unicosystem.app.feature.gestures.AirWeb
import com.unicosystem.app.ui.DeviceIcons
import com.unicosystem.app.ui.MainActivity
import com.unicosystem.app.ui.OverlayActivity
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.GlassProgress
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.body
import com.unicosystem.app.ui.kit.caption
import com.unicosystem.app.ui.kit.heading
import com.unicosystem.app.ui.kit.hbox
import com.unicosystem.app.ui.kit.label

/**
 * Appears in Android's Share sheet. Pick a linked device; if "Air gesture sharing" is on, hold up an
 * open hand (ready) and close it (send) in front of the camera. Text is sent to the other clipboard.
 */
class ShareActivity : OverlayActivity() {
    private var files: List<PickedFile> = emptyList()
    private var text: String? = null
    private var target: PeerLink? = null
    private var web: WebView? = null
    private var sending = false
    private var listener: FileTransfer.Listener? = null
    private val startedAt = System.currentTimeMillis()
    private val mine = HashMap<Long, TransferState>()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        parse(intent)
        if (files.isEmpty() && text == null) { finish(); return }
        showPicker()
    }

    private fun parse(i: Intent) {
        val list = ArrayList<Uri>()
        @Suppress("DEPRECATION")
        when (i.action) {
            Intent.ACTION_SEND -> {
                val u: Uri? = i.getParcelableExtra(Intent.EXTRA_STREAM)
                if (u != null) list.add(u)
                else text = i.getStringExtra(Intent.EXTRA_TEXT)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val l: ArrayList<Uri>? = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                if (l != null) list.addAll(l)
            }
        }
        files = list.map { FileTransfer.describe(this, it) }
    }

    private fun summary(): String {
        if (text != null) return "Text · ${text!!.length} characters"
        val total = files.sumOf { it.size.coerceAtLeast(0L) }
        return if (files.size == 1) "${files[0].name} · ${formatBytes(files[0].size.coerceAtLeast(0))}"
        else "${files.size} files · ${formatBytes(total)}"
    }

    // ---- step 1: choose device --------------------------------------------------------------

    private fun showPicker() {
        body.removeAllViews()
        body.add(heading("Send to"), bottom = 4)
        body.add(caption(summary()), bottom = 16)
        val peers = Hub.peers()
        if (peers.isEmpty()) {
            body.add(body("No linked devices right now. Open UniCosystem to connect one."), bottom = 16)
            body.add(GlassButton(this, "Open UniCosystem", primary = true) {
                startActivity(Intent(this, MainActivity::class.java)); finish()
            })
            return
        }
        for (p in peers) {
            val sub = buildString {
                if (p.info.battery >= 0) append("Battery ${p.info.battery}%")
                if (p.rttMs >= 0) { if (isNotEmpty()) append(" · "); append("${p.rttMs} ms") }
            }
            val row = GlassRow(this, DeviceIcons.iconFor(p.info), p.peerName, sub)
            row.pressable = true
            row.setOnClickListener { choose(p) }
            body.add(row, bottom = 10)
        }
        body.add(GlassButton(this, "Cancel") { finish() }, top = 6)
    }

    private fun choose(p: PeerLink) {
        target = p
        if (text != null) {
            p.send(Msg.CLIP, PacketWriter().str(text!!).str(Crypto.sha256(text!!.toByteArray()).toHex()).build())
            android.widget.Toast.makeText(this, "Text sent to ${p.peerName}", android.widget.Toast.LENGTH_SHORT).show()
            finish(); return
        }
        val useGesture = Prefs.moduleOn(Prefs.Module.AIR, false) && Prefs.bool("files_air", true)
        if (useGesture) {
            if (Perms.camera(this)) showGesture(p) else requestPermissions(arrayOf(Manifest.permission.CAMERA), 52)
        } else startSending(p)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        val p = target ?: return
        if (code == 52) { if (res.isNotEmpty() && res[0] == PackageManager.PERMISSION_GRANTED) showGesture(p) else startSending(p) }
    }

    // ---- step 2: open hand -> close hand -----------------------------------------------------

    private fun showGesture(p: PeerLink) {
        body.removeAllViews()
        body.add(heading("Hold up your hand"), bottom = 4)
        body.add(caption("Open your hand to get ready, then close it to send to ${p.peerName}."), bottom = 14)

        val hints = hbox()
        hints.add(hint(com.unicosystem.app.R.drawable.gesture_open, "Open · ready"), w = 0, weight = 1f, right = 8)
        hints.add(hint(com.unicosystem.app.R.drawable.gesture_closed, "Close · send"), w = 0, weight = 1f)
        body.add(hints, bottom = 12)

        val frame = FrameLayout(this)
        frame.clipToOutline = true
        frame.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, 22f.dp) }
        }
        val wv = WebView(this)
        AirWeb.setup(this, wv, AirBridge(shareGestureCb = { s ->
            Ui.post { if (s == "CLOSED" && !sending) startSending(p) }
        }))
        web = wv
        frame.addView(wv, FrameLayout.LayoutParams(-1, -1))
        val perf = when (Prefs.int("air_latency", 0)) { 1 -> "high"; 2 -> "low"; else -> "balanced" }
        wv.loadUrl(AirWeb.url("share.html", "perf=$perf"))
        body.add(frame, h = 230.dpi, bottom = 14)

        val row = hbox()
        row.add(GlassButton(this, "Cancel") { finish() }, w = 0, weight = 1f, right = 10)
        row.add(GlassButton(this, "Send now", primary = true) { startSending(p) }, w = 0, weight = 1f)
        body.add(row)
    }

    private fun hint(res: Int, caption: String): View {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val img = ImageView(this)
        img.setImageResource(res)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        img.clipToOutline = true
        img.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, 16f.dp) }
        }
        box.addView(img, LinearLayout.LayoutParams(-1, 84.dpi))
        val t = label(caption, 12.5f, Theme.TEXT2, Theme.medium, android.view.Gravity.CENTER)
        box.addView(t, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = 6.dpi })
        return box
    }

    // ---- step 3: sending --------------------------------------------------------------------

    private fun startSending(p: PeerLink) {
        if (sending) return
        sending = true
        web?.let { it.evaluateJavascript("uniStop()", null); (it.parent as? FrameLayout)?.removeView(it); it.destroy() }
        web = null
        body.removeAllViews()
        val title = heading("Sending to ${p.peerName}")
        val sub = caption(summary())
        val bar = GlassProgress(this)
        body.add(title, bottom = 4)
        body.add(sub, bottom = 16)
        body.add(bar, bottom = 10)
        val status = caption("Waiting for ${p.peerName}…")
        body.add(status, bottom = 16)
        body.add(GlassButton(this, "Hide") { finish() })

        val l = object : FileTransfer.Listener {
            override fun onTransfer(t: TransferState) {
                if (!t.outgoing || t.purpose != FileTransfer.PURPOSE_SAVE) return
                if (t.peerName != p.peerName) return
                mine[t.id] = t
                val total = mine.values.sumOf { it.size.coerceAtLeast(1L) }
                val done = mine.values.sumOf { it.done }
                bar.progress = done.toFloat() / total
                val finished = mine.values.count { it.finished }
                val failed = mine.values.any { it.failed }
                status.text = if (failed) "Couldn't finish — is the other device awake?" else "${formatBytes(done)} of ${formatBytes(total)}"
                if (mine.size >= files.size && finished == mine.size && !failed) {
                    title.text = "Sent"
                    bar.progress = 1f
                    status.text = "Done"
                    Ui.postDelayed(900) { finish() }
                }
            }
        }
        listener = l
        FileTransfer.listeners.add(l)
        FileTransfer.send(files, p)
    }

    override fun onDestroy() {
        listener?.let { FileTransfer.listeners.remove(it) }
        web?.let { it.destroy() }
        super.onDestroy()
    }
}
