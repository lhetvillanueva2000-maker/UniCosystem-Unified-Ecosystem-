package com.unicosystem.app.ui.pair

import android.Manifest
import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.net.BtLinks
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.PairCodes
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassField
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.GlassProgress
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.Segmented
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.label

/**
 * "Add a device". Pairing only works with a one-time code: one device shows a 7-character code and a
 * QR code for 3 minutes, the other types the code or scans the QR. Nothing else can pair.
 */
class PairPage(ctx: Context, private val startOnJoin: Boolean = false) : Page(ctx) {
    private val scaffold = Scaffold(ctx, "Add a device", "Only devices that know the code on your screen can pair. It works once and only for 3 minutes.", back = { host.pop() })
    override val view: View get() = scaffold
    private val seg = Segmented(ctx, listOf("Show a code", "Enter a code"))
    private val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val ticker = Handler(Looper.getMainLooper())
    private var shown = false

    // show
    private var codeRow: LinearLayout? = null
    private var qrView: ImageView? = null
    private var shownCode = ""
    private var progress: GlassProgress? = null
    private var timeLabel: android.widget.TextView? = null
    private var showStatus: android.widget.TextView? = null

    // join
    private var field: GlassField? = null
    private var ipField: GlassField? = null
    private var joinStatus: android.widget.TextView? = null
    private var scanBox: FrameLayout? = null
    private var scanner: QrScanView? = null
    private var pairBtn: GlassButton? = null

    private val listener = object : Hub.Listener {
        override fun onPairWindow() { if (seg.selected == 0) refreshShow() }
        override fun onJoinStatus(text: String, done: Boolean) {
            joinStatus?.text = text
            joinStatus?.setTextColor(if (done) Theme.WARN else Theme.TEXT2)
            if (done) pairBtn?.text = "Pair"
        }
        override fun onPairFinished(name: String, ok: Boolean) {
            if (!ok) return
            showStatus?.text = "Paired with $name ✓"
            showStatus?.setTextColor(Theme.GOOD)
            joinStatus?.text = "Paired with $name ✓"
            joinStatus?.setTextColor(Theme.GOOD)
            ticker.postDelayed({ if (shown) host.pop() }, 1400)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!shown) return
            updateTime()
            ticker.postDelayed(this, 500)
        }
    }

    init {
        scaffold.content.add(seg, bottom = 18)
        scaffold.content.add(body)
        seg.onSelect = { build(it) }
        val first = if (startOnJoin) 1 else 0
        seg.select(first, animate = false)
        build(first)
    }

    override fun onShow() {
        shown = true
        Hub.listeners.add(listener)
        ticker.post(tick)
        if (seg.selected == 0) refreshShow()
        if (scanBox?.visibility == View.VISIBLE) scanner?.let { if (it.hasPermission()) it.start() }
    }

    override fun onHide() {
        shown = false
        Hub.listeners.remove(listener)
        ticker.removeCallbacksAndMessages(null)
        scanner?.stop()
    }

    private fun build(tab: Int) {
        body.removeAllViews()
        scanner?.stop(); scanner = null; scanBox = null
        codeRow = null; qrView = null; shownCode = ""; field = null; joinStatus = null; showStatus = null
        if (tab == 0) buildShow() else buildJoin()
    }

    // ---- this device shows the code ----------------------------------------------------------

    private fun buildShow() {
        if (!PairCodes.isOpen) Hub.openPairing()
        body.add(ctx.label("On your other device open UniCosystem → Connections → Add a device → Enter a code, then type this code or scan the QR.", 14f, Theme.TEXT2), bottom = 16)
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        codeRow = row
        body.add(row, bottom = 18)
        val qrCard = FrameLayout(ctx)
        qrCard.background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = 22f * ctx.resources.displayMetrics.density }
        val iv = ImageView(ctx)
        iv.scaleType = ImageView.ScaleType.FIT_CENTER
        qrCard.setPadding(14.dpi, 14.dpi, 14.dpi, 14.dpi)
        qrCard.addView(iv, FrameLayout.LayoutParams(-1, -1))
        qrView = iv
        val holder = LinearLayout(ctx).apply { gravity = Gravity.CENTER }
        holder.add(qrCard, w = 236.dpi, h = 236.dpi)
        body.add(holder, bottom = 18)
        val p = GlassProgress(ctx)
        progress = p
        body.add(p, bottom = 8)
        val tl = ctx.label("", 13f, Theme.TEXT2, Theme.medium, Gravity.CENTER)
        timeLabel = tl
        body.add(tl, bottom = 10)
        val st = ctx.label("", 13.5f, Theme.TEXT2, Theme.regular, Gravity.CENTER)
        showStatus = st
        body.add(st, bottom = 16)
        val btns = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        btns.add(GlassButton(ctx, "New code") { Hub.openPairing(); refreshShow() }, w = 0, weight = 1f, right = 10)
        btns.add(GlassButton(ctx, "Stop") { PairCodes.close("closed"); refreshShow() }, w = 0, weight = 1f)
        body.add(btns, bottom = 14)
        body.add(ctx.label("Tip: capitals, small letters and symbols all count. Bluetooth pairing works too when there is no shared Wi-Fi.", 12f, Theme.TEXT3), bottom = 8)
        refreshShow()
    }

    private fun refreshShow() {
        val row = codeRow ?: return
        val w = PairCodes.window
        if (w == null) {
            shownCode = ""
            row.removeAllViews()
            row.add(ctx.label("No code on screen", 22f, Theme.TEXT2, Theme.light, Gravity.CENTER), w = -1)
            qrView?.setImageBitmap(null)
            qrView?.visibility = View.INVISIBLE
            showStatus?.text = when (PairCodes.closedBecause) {
                "expired" -> "The code expired. Nobody can pair with this device now. Tap New code to try again."
                "tries" -> "Too many wrong codes, so the code was turned off. Tap New code if that was you."
                "paired" -> showStatus?.text ?: ""
                else -> "Nobody can pair with this device now."
            }
            if (PairCodes.closedBecause != "paired") showStatus?.setTextColor(Theme.TEXT2)
            updateTime()
            return
        }
        if (w.code != shownCode) {
            shownCode = w.code
            row.removeAllViews()
            for (ch in w.code) row.add(tile(ch), left = 3, right = 3)
            qrView?.visibility = View.VISIBLE
            qrView?.setImageBitmap(QrImage.render(PairCodes.qrText(w, Prefs.deviceId, Prefs.deviceName, Hub.PORT), 600))
            showStatus?.text = "Waiting for your other device…"
            showStatus?.setTextColor(Theme.TEXT2)
        }
        if (w.tries > 0) {
            showStatus?.text = "Wrong code from ${w.lastFailFrom.ifEmpty { "a device" }} (${w.tries} of ${PairCodes.MAX_TRIES} tries)"
            showStatus?.setTextColor(Theme.WARN)
        }
        updateTime()
    }

    private fun tile(ch: Char): View {
        val kind = when { ch.isUpperCase() -> "ABC"; ch.isLowerCase() -> "abc"; ch.isDigit() -> "123"; else -> "#&" }
        val col = when { ch.isDigit() -> Theme.accent; !ch.isLetterOrDigit() -> Theme.WARN; else -> Theme.TEXT }
        val p = GlassPanel(ctx).apply { cornerDp = 14f; density = 1.2f }
        val v = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(0, 8.dpi, 0, 6.dpi) }
        v.add(ctx.label(ch.toString(), 26f, col, Theme.mono, Gravity.CENTER), w = -1)
        v.add(ctx.label(kind, 8.5f, Theme.TEXT3, Theme.medium, Gravity.CENTER), w = -1, top = 2)
        p.addView(v, FrameLayout.LayoutParams(-1, -2))
        return p.also { it.layoutParams = LinearLayout.LayoutParams(38.dpi, LinearLayout.LayoutParams.WRAP_CONTENT) }
    }

    private fun updateTime() {
        val w = PairCodes.window
        if (w == null) {
            if (shownCode.isNotEmpty()) refreshShow()
            progress?.progress = 0f
            timeLabel?.text = ""
            return
        }
        val ms = w.remainingMs
        progress?.progress = ms / PairCodes.TTL_MS.toFloat()
        val s = (ms / 1000).toInt()
        timeLabel?.text = "Works for %d:%02d more".format(s / 60, s % 60)
        if (ms <= 0) PairCodes.tick()
    }

    // ---- this device joins -------------------------------------------------------------------

    private fun buildJoin() {
        body.add(ctx.label("On your other device tap Show a code, then type the 7 characters here (capitals and symbols count) or scan its QR code.", 14f, Theme.TEXT2), bottom = 16)
        val f = GlassField(ctx, "Code, e.g. Hb4#kP9", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        f.edit.filters = arrayOf(InputFilter.LengthFilter(PairCodes.CODE_LEN))
        f.edit.typeface = Theme.mono
        f.edit.letterSpacing = 0.2f
        field = f
        body.add(f, bottom = 12)
        val b = GlassButton(ctx, "Pair", primary = true) { joinTyped() }
        pairBtn = b
        body.add(b, bottom = 10)
        body.add(GlassButton(ctx, "Scan QR code") { openScanner() }, bottom = 14)
        val box = FrameLayout(ctx)
        box.visibility = View.GONE
        box.clipToOutline = true
        box.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, 24f * ctx.resources.displayMetrics.density) }
        }
        scanBox = box
        body.add(box, h = 300.dpi, bottom = 14)
        val st = ctx.label("", 13.5f, Theme.TEXT2, Theme.regular, Gravity.CENTER)
        joinStatus = st
        body.add(st, bottom = 16)
        val ip = GlassField(ctx, "Other device's IP address (only if it isn't found)", "", InputType.TYPE_CLASS_PHONE)
        ipField = ip
        body.add(ip, bottom = 10)
        val bt = when {
            !BtLinks.enabled -> "Bluetooth pairing is off in Settings."
            !BtLinks.permitted(ctx) -> "Allow \"Nearby devices\" in Settings → Bluetooth connection to also pair over Bluetooth."
            !BtLinks.bluetoothOn(ctx) -> "Turn Bluetooth on to also find devices without Wi-Fi."
            else -> "Looks on Wi-Fi and Bluetooth."
        }
        body.add(ctx.label(bt, 12f, Theme.TEXT3), bottom = 8)
    }

    private fun joinTyped() {
        val code = field?.edit?.text?.toString()?.trim() ?: ""
        if (code.length != PairCodes.CODE_LEN) { joinStatus?.text = "The code has ${PairCodes.CODE_LEN} characters"; joinStatus?.setTextColor(Theme.WARN); return }
        Hub.joinWithCode(code, PairCodes.KIND_CODE)
        ipField?.text?.takeIf { it.isNotEmpty() }?.let { Hub.connect(it, Hub.PORT, "join-ip:$it") }
        pairBtn?.text = "Looking…"
        (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)?.hideSoftInputFromWindow(field?.edit?.windowToken, 0)
    }

    private fun openScanner() {
        val box = scanBox ?: return
        if (scanner == null) {
            val s = QrScanView(ctx) { text -> onScanned(text) }
            scanner = s
            box.addView(s, FrameLayout.LayoutParams(-1, -1))
        }
        box.visibility = View.VISIBLE
        val s = scanner!!
        if (!s.hasPermission()) {
            (ctx as? Activity)?.requestPermissions(arrayOf(Manifest.permission.CAMERA), 61)
            joinStatus?.text = "Allow the camera to scan the QR code"
            return
        }
        joinStatus?.text = "Point the camera at the QR code on your other device"
        joinStatus?.setTextColor(Theme.TEXT2)
        s.start()
    }

    private fun onScanned(text: String) {
        val qr = PairCodes.parseQr(text)
        if (qr == null) {
            joinStatus?.text = "That isn't a UniCosystem pairing code"
            joinStatus?.setTextColor(Theme.WARN)
            ticker.postDelayed({ if (shown) scanner?.start() }, 1200)
            return
        }
        scanner?.stop()
        scanBox?.visibility = View.GONE
        joinStatus?.text = "Pairing with ${qr.name}…"
        pairBtn?.text = "Looking…"
        Hub.joinWithCode(qr.token, PairCodes.KIND_QR, qr)
    }
}
