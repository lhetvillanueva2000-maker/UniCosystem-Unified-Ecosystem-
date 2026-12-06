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
import com.unicosystem.app.feature.fx.RingFxView
import com.unicosystem.app.feature.fx.TransferOverlay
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
 * Appears in Android's Share sheet for any file (or several). Pick a linked device, then hold up an
 * open hand (the ring under the camera starts circling) and close it, or push your fist toward the
 * other device: sparkles fly, the ring glides to the middle and becomes the progress ring.
 * Text is sent to the other device's clipboard.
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
        val list = LinkedHashSet<Uri>()
        @Suppress("DEPRECATION")
        try {
            when (i.action) {
                Intent.ACTION_SEND -> (i.getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) as? Uri)?.let { list.add(it) }
                Intent.ACTION_SEND_MULTIPLE -> i.getParcelableArrayListExtra<android.os.Parcelable>(Intent.EXTRA_STREAM)?.forEach { (it as? Uri)?.let { u -> list.add(u) } }
            }
        } catch (_: Throwable) {}
        // some apps only put the files in ClipData or in the data field
        i.clipData?.let { cd -> for (k in 0 until cd.itemCount) cd.getItemAt(k).uri?.let { list.add(it) } }
        i.data?.let { if (it.scheme == "content" || it.scheme == "file") list.add(it) }
        files = list.mapNotNull { u -> try { FileTransfer.describe(this, u) } catch (_: Throwable) { null } }
        if (files.isEmpty()) {
            val t = i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                ?: i.clipData?.let { cd -> if (cd.itemCount > 0) cd.getItemAt(0).coerceToText(this)?.toString() else null }
            val subj = i.getStringExtra(Intent.EXTRA_SUBJECT)
            text = when {
                t.isNullOrBlank() -> null
                !subj.isNullOrBlank() && !t.contains(subj) -> "$subj\n$t"
                else -> t
            }
        }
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
        val hasCam = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT) || packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
        val useGesture = Prefs.bool("files_air", true) && hasCam
        if (useGesture) {
            if (Perms.camera(this)) showGesture(p) else requestPermissions(arrayOf(Manifest.permission.CAMERA), 52)
        } else startSending(p, false)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        val p = target ?: return
        if (code == 52) { if (res.isNotEmpty() && res[0] == PackageManager.PERMISSION_GRANTED) showGesture(p) else startSending(p, false) }
    }

    // ---- step 2: open hand -> close hand -----------------------------------------------------

    private var ring: RingFxView? = null

    /** The ring lives in a full-screen layer above the panel. */
    private fun ensureRing(): RingFxView? {
        if (!Prefs.transferRing) return null
        ring?.let { return it }
        val r = RingFxView(this)
        r.onBlur = { k -> blurBehind(k) }
        root.addView(r, FrameLayout.LayoutParams(-1, -1))
        ring = r
        return r
    }

    private var lastBlur = -1
    private fun blurBehind(k: Float) {
        if (android.os.Build.VERSION.SDK_INT < 31) return
        val px = (k * 36f.dp).toInt()
        if (kotlin.math.abs(px - lastBlur) < 3 && px != 0) return
        lastBlur = px
        try {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.attributes = window.attributes.also { it.blurBehindRadius = px.coerceAtLeast(1) }
        } catch (_: Throwable) {}
    }

    private fun showGesture(p: PeerLink) {
        body.removeAllViews()
        body.add(heading("Hold up your hand"), bottom = 4)
        body.add(caption("Open your hand, then close it to send to ${p.peerName}. A fist bump toward the other device works too."), bottom = 14)
        ensureRing()?.showTop()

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
            Ui.post {
                if (sending) return@post
                when (s) {
                    "OPEN" -> ring?.setHandOpen(true)
                    "NONE" -> ring?.setHandOpen(false)
                    "CLOSED", "PUSH" -> startSending(p, true)
                }
            }
        }))
        web = wv
        frame.addView(wv, FrameLayout.LayoutParams(-1, -1))
        val perf = when (Prefs.int("air_latency", 0)) { 1 -> "high"; 2 -> "low"; else -> "balanced" }
        wv.loadUrl(AirWeb.url("share.html", "perf=$perf"))
        body.add(frame, h = 230.dpi, bottom = 14)

        val row = hbox()
        row.add(GlassButton(this, "Cancel") { finish() }, w = 0, weight = 1f, right = 10)
        row.add(GlassButton(this, "Send now", primary = true) { startSending(p, false) }, w = 0, weight = 1f)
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

    private fun startSending(p: PeerLink, fromGesture: Boolean) {
        if (sending) return
        sending = true
        web?.let { it.evaluateJavascript("uniStop()", null); (it.parent as? FrameLayout)?.removeView(it); it.destroy() }
        web = null
        val r = ensureRing()
        if (r != null) {
            // the ring takes over: panel slides away, ring bursts (gesture) and glides to the middle
            TransferOverlay.senderRingActive = true
            dismissOnScrim = false
            r.title = "Sending to ${p.peerName}"
            r.subtitle = summary()
            r.onFinished = { finish() }
            panel.animate().translationY(panel.height + 80f.dp).alpha(0f).setDuration(320).start()
            if (fromGesture) r.fire() else { r.showTop(); r.post { r.fire() } }
            val hide = GlassButton(this, "Hide") { moveTaskToBack(true) }
            val lp = FrameLayout.LayoutParams(140.dpi, -2, android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL)
            lp.bottomMargin = 48.dpi
            root.addView(hide, lp)
            root.setOnTouchListener { _, _ -> true }
        } else {
            body.removeAllViews()
        }
        val title = heading("Sending to ${p.peerName}")
        val sub = caption(summary())
        val bar = GlassProgress(this)
        val status = caption("Waiting for ${p.peerName}…")
        if (r == null) {
            body.add(title, bottom = 4)
            body.add(sub, bottom = 16)
            body.add(bar, bottom = 10)
            body.add(status, bottom = 16)
            body.add(GlassButton(this, "Hide") { moveTaskToBack(true) })
        }

        val l = object : FileTransfer.Listener {
            override fun onTransfer(t: TransferState) {
                if (!t.outgoing || t.purpose != FileTransfer.PURPOSE_SAVE) return
                if (t.peerName != p.peerName || t.id !in mine && mine.size >= files.size) return
                mine[t.id] = t
                val total = mine.values.sumOf { it.size.coerceAtLeast(1L) }
                val done = mine.values.sumOf { it.done }
                val frac = done.toFloat() / total
                bar.progress = frac
                r?.setProgress(frac)
                val finished = mine.values.count { it.finished }
                val failed = mine.values.any { it.failed }
                status.text = if (failed) "Couldn't finish — is the other device awake?" else "${formatBytes(done)} of ${formatBytes(total)}"
                if (r != null) r.subtitle = if (failed) "Couldn't finish" else "${formatBytes(done)} of ${formatBytes(total)}"
                if (failed) {
                    if (r != null) r.finish(false, "Couldn't finish — is ${p.peerName} awake?")
                    else Ui.postDelayed(2500) { finish() }
                    return
                }
                if (mine.size >= files.size && finished == mine.size) {
                    title.text = "Sent"
                    bar.progress = 1f
                    status.text = "Done"
                    if (r != null) r.finish(true, if (files.size == 1) "Sent to ${p.peerName}" else "${files.size} files sent")
                    else Ui.postDelayed(900) { finish() }
                }
            }
        }
        listener = l
        FileTransfer.listeners.add(l)
        FileTransfer.send(files, p)
    }

    override fun onDestroy() {
        if (ring != null) TransferOverlay.senderRingActive = false
        listener?.let { FileTransfer.listeners.remove(it) }
        web?.let { it.destroy() }
        super.onDestroy()
    }
}
