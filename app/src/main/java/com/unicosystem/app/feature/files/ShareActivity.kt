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
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.formatBytes
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.PeerLink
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
 * Appears in Android's Share sheet for any file (or several), and each linked device appears there
 * as a direct-share target.
 *
 * Grab and catch (v2.1): open your hand, then close it, to grab. The files are held for a minute and
 * offered to your linked devices; on one of them show a closed hand to its camera and open it to
 * catch them (they come over UniCosystem's own transfer). For a phone without UniCosystem, close your
 * hand three more times, then open it: the files go to Android's Quick Share (the other phone must
 * have Quick Share set to Everyone). You can also tap a device or Quick Share.
 *
 * Chosen straight from the Share sheet's device row, it keeps the v2 flow: open hand, close it, and
 * the files fly to that device. Text is sent to the other device's clipboard.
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
        val sc = intent.getStringExtra(Intent.EXTRA_SHORTCUT_ID)
        val direct = if (sc != null && sc.startsWith(AirDrop.SHORTCUT_PREFIX)) Hub.link(sc.removePrefix(AirDrop.SHORTCUT_PREFIX)) else null
        if (direct != null) choose(direct) else showGrab()
    }

    // ---- grab and catch -----------------------------------------------------------------------

    private var dropIdVal = ""
    private var held = false
    private var grabStatus: TextView? = null
    private val holdTimeout = Runnable { releaseHold("Let go. Open and close your hand to grab again.") }

    private val dropHolder = object : AirDrop.Holder {
        override val dropId: String get() = dropIdVal
        override fun onPull(link: PeerLink) {
            if (!held || sending) return
            held = false
            root.removeCallbacks(holdTimeout)
            AirDrop.holder = null
            AirDrop.taken(dropIdVal, link)
            if (text != null) { sendText(link); return }
            startSending(link, true)
        }
    }

    private fun hasCamera(): Boolean = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT) || packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

    private fun showGrab() {
        body.removeAllViews()
        body.add(heading("Grab to share"), bottom = 4)
        body.add(caption(summary()), bottom = 12)
        val gestures = Prefs.bool("files_air", true) && hasCamera()
        if (gestures) {
            if (Perms.camera(this)) addGrabCamera()
            else requestPermissions(arrayOf(Manifest.permission.CAMERA), 53)
        }
        val peers = Hub.peers()
        val st = caption(when {
            !gestures -> "Tap a device below, or Quick Share."
            peers.isEmpty() -> "Open your hand, then close it to grab. No linked device is connected, so then close your hand 3 times and open it to send with Quick Share."
            else -> "Open your hand, then close it to grab. Then show a closed hand to your other device's camera and open it to catch."
        })
        grabStatus = st
        body.add(st, bottom = 12)
        if (peers.isNotEmpty()) {
            body.add(caption("Or send straight to"), bottom = 8)
            for (p in peers) {
                val row = GlassRow(this, DeviceIcons.iconFor(p.info), p.peerName, if (p.info.battery >= 0) "Battery ${p.info.battery}%" else "")
                row.pressable = true
                row.setOnClickListener { sendDirect(p) }
                body.add(row, bottom = 8)
            }
        }
        val row = hbox()
        row.add(GlassButton(this, "Cancel") { finish() }, w = 0, weight = 1f, right = 10)
        row.add(GlassButton(this, "Quick Share", primary = true) { quickShare() }, w = 0, weight = 1f)
        body.add(row, top = 4)
    }

    private fun addGrabCamera() {
        ensureRing()?.showTop()
        val frame = FrameLayout(this)
        frame.clipToOutline = true
        frame.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, 22f.dp) }
        }
        val wv = WebView(this)
        AirWeb.setup(this, wv, AirBridge(shareGestureCb = { s -> Ui.post { onGrabGesture(s) } }))
        web = wv
        frame.addView(wv, FrameLayout.LayoutParams(-1, -1))
        val perf = when (Prefs.int("air_latency", 0)) { 1 -> "high"; 2 -> "low"; else -> "balanced" }
        wv.loadUrl(AirWeb.url("share.html", "perf=$perf&mode=grab&hold=1"))
        body.add(frame, h = 200.dpi, bottom = 12)
        countdown(frame)
    }

    // ---- auto start ---------------------------------------------------------------------------

    /** Links get a little longer to get your hand up than files. */
    private fun isLink(): Boolean {
        val t = text?.trim() ?: return false
        return android.util.Patterns.WEB_URL.matcher(t).find() || t.startsWith("http", ignoreCase = true)
    }

    private var armed = false
    private var countdownView: View? = null

    /**
     * Counts down over the camera (2 s for files, 3 s for links) while the camera and hand tracking
     * warm up underneath, then starts reacting to your hand straight away. Tap it to start at once.
     */
    private fun countdown(frame: FrameLayout) {
        armed = false
        val secs = if (isLink()) 3 else 2
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = android.view.Gravity.CENTER
        box.setBackgroundColor(0xB3050816.toInt())
        val num = label("$secs", 64f, Theme.WHITE, Theme.light, android.view.Gravity.CENTER)
        val cap = label("Hand scanning starts in…", 13f, Theme.TEXT2, Theme.regular, android.view.Gravity.CENTER)
        box.add(num, w = -1)
        box.add(cap, w = -1, top = 6)
        box.add(label("Tap to start now", 11f, Theme.TEXT3, Theme.regular, android.view.Gravity.CENTER), w = -1, top = 10)
        box.setOnClickListener { arm() }
        frame.addView(box, FrameLayout.LayoutParams(-1, -1))
        countdownView = box
        for (i in 0 until secs) {
            root.postDelayed({
                if (armed || isFinishing) return@postDelayed
                num.text = "${secs - i}"
                num.scaleX = 1.35f; num.scaleY = 1.35f; num.alpha = 0.4f
                num.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(320).start()
                if (i > 0) root.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            }, i * 1000L)
        }
        root.postDelayed({ arm() }, secs * 1000L)
    }

    private fun arm() {
        if (armed || isFinishing) return
        armed = true
        val v = countdownView
        countdownView = null
        v?.animate()?.alpha(0f)?.setDuration(220)?.withEndAction { (v.parent as? FrameLayout)?.removeView(v) }?.start()
        web?.evaluateJavascript("window.uniArm && uniArm()", null)
        root.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
    }

    private fun onGrabGesture(s: String) {
        if (sending || isFinishing) return
        when {
            s == "OPEN" -> if (!held) ring?.setHandOpen(true)
            s == "NONE" -> if (!held) ring?.setHandOpen(false)
            s == "GRAB" -> grab()
            s == "RELEASE" -> quickShare()
            s.startsWith("PUMP:") -> {
                val n = s.substring(5).toIntOrNull() ?: 0
                grabStatus?.text = when {
                    n <= 0 -> holdingText()
                    n < 3 -> "Quick Share: $n of 3. Keep closing your hand toward the camera."
                    else -> "Now open your hand to send with Quick Share."
                }
            }
        }
    }

    private fun holdingText(): String {
        val peers = Hub.peers()
        return if (peers.isEmpty()) "Holding. Close your hand 3 times, then open it, to send with Quick Share."
        else "Holding for a minute. On ${peers.joinToString { it.peerName }}: show a closed hand to the camera, then open it. " +
            "Phone without UniCosystem? Close your hand 3 times here, then open it (Quick Share on that phone must be set to Everyone)."
    }

    private fun grab() {
        if (held) return
        held = true
        dropIdVal = java.util.UUID.randomUUID().toString()
        AirDrop.holder = dropHolder
        if (Hub.peers().isNotEmpty()) AirDrop.offer(dropIdVal, summary(), files.size.coerceAtLeast(1))
        ring?.setHandOpen(false)
        grabStatus?.text = holdingText()
        root.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
        root.removeCallbacks(holdTimeout)
        root.postDelayed(holdTimeout, AirDrop.HOLD_MS)
    }

    private fun releaseHold(msg: String) {
        if (!held) return
        held = false
        AirDrop.cancel(dropIdVal)
        if (AirDrop.holder === dropHolder) AirDrop.holder = null
        root.removeCallbacks(holdTimeout)
        grabStatus?.text = msg
        web?.evaluateJavascript("window.uniReset && uniReset()", null)
    }

    private fun sendDirect(p: PeerLink) {
        if (held) releaseHold("")
        if (text != null) { sendText(p); return }
        startSending(p, false)
    }

    private fun sendText(p: PeerLink) {
        val appCtx = applicationContext
        Shared.send(p, text!!, sourcePackage()) { msg -> android.widget.Toast.makeText(appCtx, msg, android.widget.Toast.LENGTH_SHORT).show() }
        android.widget.Toast.makeText(this, if (Shared.firstUrl(text!!) != null) "Link sent to ${p.peerName}" else "Text sent to ${p.peerName}", android.widget.Toast.LENGTH_SHORT).show()
        finish()
    }

    /** The app the share came from (YouTube, a browser…), so the other device can open it in the same app. */
    private fun sourcePackage(): String {
        val p = try { referrer?.takeIf { it.scheme == "android-app" }?.host } catch (_: Throwable) { null } ?: return ""
        return if (p == packageName || p == "android" || p.contains("intentresolver") || p.contains("systemui")) "" else p
    }

    /** Hands the files (or text) to Android's Quick Share, for phones without UniCosystem. */
    private fun quickShare() {
        if (held) releaseHold("")
        val send: Intent
        if (text != null) {
            send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        } else {
            val uris = ArrayList(files.map { it.uri })
            if (uris.isEmpty()) return
            send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
            else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            send.type = commonMime()
            val cd = android.content.ClipData.newRawUri("", uris[0])
            for (k in 1 until uris.size) cd.addItem(android.content.ClipData.Item(uris[k]))
            send.clipData = cd
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        web?.let { it.evaluateJavascript("uniStop()", null) }
        val qs = findQuickShare(send)
        try {
            if (qs != null) startActivity(Intent(send).setComponent(qs))
            else startActivity(Intent.createChooser(send, "Send with Quick Share").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            android.widget.Toast.makeText(this, "On the other phone, Quick Share must be set to Everyone", android.widget.Toast.LENGTH_LONG).show()
        } catch (t: Throwable) {
            android.widget.Toast.makeText(this, "Quick Share isn't available on this phone", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        Ui.postDelayed(1500) { finish() }
    }

    private fun commonMime(): String {
        val m = files.map { it.mime.ifEmpty { "*/*" } }.distinct()
        if (m.size == 1) return m[0]
        val top = m.map { it.substringBefore('/') }.distinct()
        return if (top.size == 1 && top[0] != "*") "${top[0]}/*" else "*/*"
    }

    /** Samsung's or Google's Quick Share, if this phone has one. */
    private fun findQuickShare(send: Intent): android.content.ComponentName? = try {
        val list = packageManager.queryIntentActivities(send, PackageManager.MATCH_DEFAULT_ONLY)
        val pick = list.firstOrNull { it.activityInfo.packageName == "com.samsung.android.app.sharelive" }
            ?: list.firstOrNull { it.activityInfo.packageName == "com.google.android.gms" && it.activityInfo.name.contains("nearby", true) }
            ?: list.firstOrNull { val l = it.loadLabel(packageManager).toString(); l.contains("Quick Share", true) || l.contains("Nearby Share", true) }
        pick?.let { android.content.ComponentName(it.activityInfo.packageName, it.activityInfo.name) }
    } catch (_: Throwable) { null }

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

    // ---- chosen from the Share sheet's device row --------------------------------------------

    private fun choose(p: PeerLink) {
        target = p
        if (text != null) { sendText(p); return }
        val hasCam = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT) || packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
        val useGesture = Prefs.bool("files_air", true) && hasCam
        if (useGesture) {
            if (Perms.camera(this)) showGesture(p) else requestPermissions(arrayOf(Manifest.permission.CAMERA), 52)
        } else startSending(p, false)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        if (code == 53) { if (res.isNotEmpty() && res[0] == PackageManager.PERMISSION_GRANTED && !sending) showGrab(); return }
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
        wv.loadUrl(AirWeb.url("share.html", "perf=$perf&hold=1"))
        body.add(frame, h = 230.dpi, bottom = 14)
        countdown(frame)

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
        if (held) { AirDrop.cancel(dropIdVal); held = false }
        if (AirDrop.holder === dropHolder) AirDrop.holder = null
        root.removeCallbacks(holdTimeout)
        if (ring != null) TransferOverlay.senderRingActive = false
        listener?.let { FileTransfer.listeners.remove(it) }
        web?.let { it.destroy() }
        super.onDestroy()
    }
}
