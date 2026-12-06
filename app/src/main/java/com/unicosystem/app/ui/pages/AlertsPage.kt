package com.unicosystem.app.ui.pages

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Outline
import android.text.InputType
import android.text.format.DateUtils
import android.util.Base64
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.Pairing
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.feature.notifs.NotifCenter
import com.unicosystem.app.feature.remote.Remote
import com.unicosystem.app.ui.DeviceIcons
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassField
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.GlassProgress
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.Page
import com.unicosystem.app.ui.kit.Scaffold
import com.unicosystem.app.ui.kit.SheetLayer
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.caption
import com.unicosystem.app.ui.kit.hbox
import com.unicosystem.app.ui.kit.label
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * The Alerts tab: one row per device you own. Tap a device to see everything in its notification
 * shade, and reply, open, snooze or dismiss from here.
 */
class AlertsPage(ctx: Context) : Page(ctx) {
    private val scaffold = Scaffold(ctx, "Alerts", "Notifications from all your devices. Pick a device to see its notifications.")
    override val view: View get() = scaffold
    private val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val counts = HashMap<String, String>()
    private var shown = false
    private val hubL = object : Hub.Listener { override fun onPeersChanged() { Ui.post { if (shown) render() } } }
    private var unlisten: (() -> Unit)? = null
    private val tick = object : Runnable {
        override fun run() { if (!shown) return; refreshCounts(); Ui.main.postDelayed(this, 6000) }
    }

    init {
        scaffold.content.add(list)
        scaffold.content.add(caption("Swipe a notification sideways to dismiss it. Each device needs Notification access for UniCosystem turned on so the others can see its notifications."), top = 14, bottom = 8)
    }

    override fun onShow() {
        shown = true
        Hub.listeners.add(hubL)
        unlisten = NotifCenter.listen { Ui.post { if (shown) { counts[""] = localCount(); render() } } }
        counts[""] = localCount()
        render()
        Ui.main.removeCallbacks(tick)
        Ui.main.post(tick)
    }

    override fun onHide() {
        shown = false
        Hub.listeners.remove(hubL)
        unlisten?.invoke(); unlisten = null
        Ui.main.removeCallbacks(tick)
    }

    private fun localCount(): String = when {
        !Perms.notificationListenerOn(ctx) -> "Notification access is off · tap to turn it on"
        !NotifCenter.available() -> "Connecting to notifications…"
        else -> plural(NotifCenter.count(ctx))
    }

    private fun plural(n: Int) = when (n) { 0 -> "No notifications"; 1 -> "1 notification"; else -> "$n notifications" }

    private fun refreshCounts() {
        for (p in Hub.peers()) {
            Remote.request(p, "notif_center", "count", timeoutMs = 8000) { r ->
                val n = r.data.optInt("n", -1)
                counts[p.peerId] = when {
                    !r.ok -> r.message.ifEmpty { "Couldn't ask" }
                    n < 0 -> "Notification access is off there"
                    else -> plural(n)
                }
                if (shown) render()
            }
        }
    }

    private fun render() {
        list.removeAllViews()
        val me = GlassRow(ctx, if (DeviceIcons.isTablet(ctx)) Icon.TABLET else Icon.PHONE, "${Prefs.deviceName} (this device)", counts[""] ?: "", ctx.chevron())
        me.pressable = true
        me.setOnClickListener {
            if (!Perms.notificationListenerOn(ctx)) Perms.openNotificationListener(ctx)
            else host.push(DeviceAlertsPage(ctx, null, Prefs.deviceName))
        }
        list.add(me, bottom = 8)
        val peers = Hub.peers()
        for (p in peers) {
            val r = GlassRow(ctx, DeviceIcons.iconFor(p.info), p.peerName, (counts[p.peerId] ?: "Asking…") + if (p.viaBluetooth) " · Bluetooth" else "", ctx.chevron())
            r.pressable = true
            r.setOnClickListener { host.push(DeviceAlertsPage(ctx, p, p.peerName)) }
            list.add(r, bottom = 8)
        }
        val offline = Pairing.list().filter { d -> peers.none { it.peerId == d.id } }
        for (d in offline) {
            val r = GlassRow(ctx, Icon.PHONE, d.name, "Not connected right now")
            r.alpha = 0.55f
            list.add(r, bottom = 8)
        }
        if (peers.isEmpty() && offline.isEmpty()) list.add(caption("Link another device in Devices to see its notifications here."), top = 4)
    }
}

/** Small trailing chevron for tappable rows. */
internal fun Context.chevron(): View = IconView(this, Icon.CHEVRON, Theme.TEXT3, 16f).also { it.layoutParams = LinearLayout.LayoutParams(18.dpi, 18.dpi) }

/**
 * Everything in one device's notification shade. [link] is null for this device. The list refreshes
 * every couple of seconds while it is open (only changes are sent).
 */
class DeviceAlertsPage(ctx: Context, private val link: PeerLink?, private val name: String) : Page(ctx) {
    private val scaffold = Scaffold(ctx, name, if (link == null) "This device's notifications" else "Notifications on $name", back = { host.pop() })
    override val view: View get() = scaffold
    private val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val status = ctx.caption("Loading…")
    private var items = ArrayList<JSONObject>()
    private var version = -1L
    private var shown = false
    private var busy = false
    private var unlisten: (() -> Unit)? = null
    private val deviceKey = link?.peerId ?: ""
    private val tick = object : Runnable {
        override fun run() { if (!shown) return; load(); Ui.main.postDelayed(this, 2500) }
    }

    companion object {
        /** App icons per device, so each is sent only once. */
        private val icons = ConcurrentHashMap<String, Bitmap>()
    }

    init {
        val c = scaffold.content
        val row = hbox()
        row.add(GlassButton(ctx, "Clear all") { confirmClear() }, w = 0, weight = 1f, right = 8)
        row.add(GlassButton(ctx, "Refresh") { version = -1; load() }, w = 0, weight = 1f)
        c.add(row, bottom = 10)
        c.add(status, bottom = 10)
        c.add(list)
    }

    override fun onShow() {
        shown = true
        if (link == null) unlisten = NotifCenter.listen { Ui.post { if (shown) load() } }
        Ui.main.removeCallbacks(tick)
        Ui.main.post(tick)
    }

    override fun onHide() {
        shown = false
        unlisten?.invoke(); unlisten = null
        Ui.main.removeCallbacks(tick)
    }

    // ---- talking to the device -----------------------------------------------------------------

    private fun call(action: String, args: JSONObject = JSONObject(), cb: (Remote.Result) -> Unit) {
        if (link == null) {
            // this device: do the work off the main thread (icons and avatars take a moment)
            Thread({
                val r = NotifCenter.handle(ctx.applicationContext, action, args, Prefs.deviceName)
                Ui.post { cb(r) }
            }, "uni-notifs").also { it.isDaemon = true }.start()
        } else {
            if (link.isClosed) { cb(Remote.Result(Remote.UNAVAILABLE, "$name is no longer connected")); return }
            Remote.request(link, "notif_center", action, args, timeoutMs = 12_000, cb = cb)
        }
    }

    private fun load() {
        if (busy) return
        busy = true
        val have = JSONArray()
        for (k in icons.keys) if (k.startsWith("$deviceKey|")) have.put(k.substringAfter('|'))
        call("list", JSONObject().put("since", version).put("have", have)) { r ->
            busy = false
            if (!shown) return@call
            if (!r.ok) { status.text = r.message.ifEmpty { "Couldn't load" }; return@call }
            val d = r.data
            version = d.optLong("v", -1)
            if (d.optBoolean("same")) return@call
            d.optJSONObject("icons")?.let { ic ->
                for (k in ic.keys()) bitmap(ic.optString(k))?.let { icons["$deviceKey|$k"] = it }
            }
            val a = d.optJSONArray("items") ?: JSONArray()
            items = ArrayList((0 until a.length()).mapNotNull { a.optJSONObject(it) })
            render()
        }
    }

    private fun bitmap(b64: String): Bitmap? = try {
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    } catch (_: Throwable) { null }

    private fun act(action: String, n: JSONObject, extra: JSONObject = JSONObject(), after: (() -> Unit)? = null) {
        extra.put("key", n.optString("key"))
        call(action, extra) { r ->
            host.toast(r.message.ifEmpty { if (r.ok) "Done" else "Didn't work" })
            if (r.ok) { after?.invoke(); version = -1; load() }
        }
    }

    // ---- list ----------------------------------------------------------------------------------

    private fun render() {
        list.removeAllViews()
        val clearable = items.count { !it.optBoolean("ongoing") }
        status.text = when {
            items.isEmpty() -> "No notifications on $name."
            clearable == items.size -> "${items.size} notification${if (items.size == 1) "" else "s"}"
            else -> "$clearable notification${if (clearable == 1) "" else "s"} · ${items.size - clearable} ongoing"
        }
        var lastOngoing: Boolean? = null
        for (n in items) {
            val ongoing = n.optBoolean("ongoing")
            if (ongoing && lastOngoing == false) list.add(ctx.sectionLabelText("Ongoing"), top = 8, bottom = 8)
            lastOngoing = ongoing
            val card = card(n)
            if (n.optBoolean("clear")) list.add(SwipeAway(ctx, card) { act("dismiss", n) }, bottom = 10)
            else list.add(card, bottom = 10)
        }
    }

    private fun card(n: JSONObject): View {
        val p = GlassPanel(ctx).apply { cornerDp = 22f; pressable = true }
        val col = vbox()
        col.setPadding(14.dpi, 12.dpi, 14.dpi, 12.dpi)
        // header: app icon · app name · sub text · time
        val head = hbox()
        val ic = ImageView(ctx)
        val bmp = icons["$deviceKey|${n.optString("pkg")}"]
        if (bmp != null) ic.setImageBitmap(bmp) else ic.setImageDrawable(null)
        head.add(ic, w = 18.dpi, h = 18.dpi, right = 8)
        val meta = listOf(n.optString("app"), n.optString("sub"), ago(n.optLong("time"))).filter { it.isNotBlank() }.joinToString(" · ")
        head.add(label(meta, 12f, Theme.TEXT3), w = 0, weight = 1f)
        col.add(head, bottom = 8)
        // body + avatar
        val bodyRow = ctx.hbox(center = false)
        val txt = vbox()
        val title = n.optString("title")
        if (title.isNotBlank()) txt.add(label(title, 15f, Theme.TEXT, Theme.medium).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, bottom = 3)
        val lines = n.optJSONArray("lines")
        if (lines != null && lines.length() > 0) {
            for (i in maxOf(0, lines.length() - 4) until lines.length())
                txt.add(label(lines.optString(i), 13.5f, Theme.TEXT2).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, bottom = 2)
        } else if (n.optString("text").isNotBlank()) {
            txt.add(label(n.optString("text"), 13.5f, Theme.TEXT2).apply { maxLines = 4; ellipsize = android.text.TextUtils.TruncateAt.END })
        }
        bodyRow.add(txt, w = 0, weight = 1f)
        n.optString("avatar").takeIf { it.isNotEmpty() }?.let { bitmap(it) }?.let { b ->
            val av = ImageView(ctx).apply {
                setImageBitmap(b); scaleType = ImageView.ScaleType.CENTER_CROP
                outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setOval(0, 0, v.width, v.height) } }
                clipToOutline = true
            }
            bodyRow.add(av, w = 40.dpi, h = 40.dpi, left = 10)
        }
        col.add(bodyRow)
        if (n.has("progress")) col.add(GlassProgress(ctx).apply { progress = n.optDouble("progress", 0.0).toFloat() }, top = 10)
        // quick buttons
        val quick = hbox()
        if (n.has("reply")) quick.add(pill(n.optString("reply", "Reply"), true) { replySheet(n) }, right = 6)
        n.optJSONArray("actions")?.let { a ->
            for (i in 0 until minOf(a.length(), 2)) {
                val o = a.optJSONObject(i) ?: continue
                quick.add(pill(o.optString("t"), false) { act("action", n, JSONObject().put("i", o.optInt("i"))) }, right = 6)
            }
        }
        if (quick.childCount > 0) col.add(android.widget.HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(quick) }, top = 10)
        p.addView(col, FrameLayout.LayoutParams(-1, -2))
        p.setOnClickListener { detailSheet(n) }
        return p
    }

    private fun pill(text: String, primary: Boolean, onClick: () -> Unit): View {
        val p = GlassPanel(ctx).apply { cornerDp = 15f; pressable = true; density = 1.1f; if (primary) tint = Theme.accent }
        p.addView(label(text, 13f, Theme.TEXT, Theme.medium, Gravity.CENTER).apply { setPadding(14.dpi, 0, 14.dpi, 0); maxLines = 1 },
            FrameLayout.LayoutParams(-2, 32.dpi, Gravity.CENTER))
        p.setOnClickListener { onClick() }
        return p
    }

    private fun ago(t: Long): String = if (t <= 0) "" else
        DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()

    // ---- sheets --------------------------------------------------------------------------------

    private fun detailSheet(n: JSONObject) {
        val s = SheetLayer.body(ctx)
        s.add(caption(listOf(n.optString("app"), ago(n.optLong("time")), "on $name").filter { it.isNotBlank() }.joinToString(" · ")), bottom = 6)
        if (n.optString("title").isNotBlank()) s.add(heading(n.optString("title")), bottom = 6)
        val lines = n.optJSONArray("lines")
        if (lines != null && lines.length() > 0) for (i in 0 until lines.length()) s.add(body(lines.optString(i)), bottom = 4)
        else if (n.optString("text").isNotBlank()) s.add(body(n.optString("text")), bottom = 4)
        s.add(View(ctx), h = 10.dpi)
        fun row(icon: Icon, t: String, run: () -> Unit) {
            val r = GlassRow(ctx, icon, t)
            r.pressable = true
            r.setOnClickListener { host.sheets.dismiss(); Ui.post(run) }
            s.add(r, bottom = 8)
        }
        if (n.has("reply")) row(Icon.SEND, n.optString("reply", "Reply")) { replySheet(n) }
        n.optJSONArray("actions")?.let { a ->
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                row(Icon.CHECK, o.optString("t")) { act("action", n, JSONObject().put("i", o.optInt("i"))) }
            }
        }
        row(Icon.EXPAND, if (link == null) "Open" else "Open on $name") { act("open", n) }
        if (!n.optBoolean("ongoing")) {
            row(Icon.TIMER, "Snooze for 1 hour") { act("snooze", n, JSONObject().put("min", 60)) }
            row(Icon.TIMER, "Snooze until tomorrow") { act("snooze", n, JSONObject().put("min", 12 * 60)) }
        }
        if (n.optBoolean("clear")) row(Icon.TRASH, "Dismiss") { act("dismiss", n) }
        host.sheets.show(s)
    }

    private fun replySheet(n: JSONObject) {
        val s = SheetLayer.body(ctx)
        s.add(heading(n.optString("reply", "Reply")), bottom = 4)
        s.add(caption("${n.optString("app")} · ${n.optString("title")} · sent from $name"), bottom = 12)
        val f = GlassField(ctx, "Message", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        f.edit.isSingleLine = false
        f.edit.maxLines = 5
        f.edit.minHeight = 52.dpi
        s.add(f, bottom = 12)
        s.add(GlassButton(ctx, "Send", primary = true) {
            val t = f.text
            if (t.isEmpty()) { host.toast("Type a reply first"); return@GlassButton }
            host.sheets.dismiss()
            act("reply", n, JSONObject().put("text", t))
        })
        host.sheets.show(s)
        Ui.main.postDelayed({
            f.edit.requestFocus()
            ctx.getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.showSoftInput(f.edit, 0)
        }, 250)
    }

    private fun confirmClear() {
        val s = SheetLayer.body(ctx)
        s.add(heading("Clear all notifications on $name?"), bottom = 6)
        s.add(caption("Ongoing ones (music, downloads, running apps) stay."), bottom = 14)
        s.add(GlassButton(ctx, "Clear all", primary = true) {
            host.sheets.dismiss()
            call("dismiss_all") { r -> host.toast(r.message.ifEmpty { "Done" }); version = -1; load() }
        }, bottom = 8)
        s.add(GlassButton(ctx, "Cancel") { host.sheets.dismiss() })
        host.sheets.show(s)
    }
}

private fun Context.sectionLabelText(t: String) = label(t.uppercase(), 11f, Theme.TEXT3, Theme.medium).apply { letterSpacing = 0.12f }

/**
 * Wraps a card so it can be swiped sideways to dismiss it. Vertical drags still scroll the page;
 * taps still reach the card.
 */
class SwipeAway(ctx: Context, private val child: View, private val onGone: () -> Unit) : FrameLayout(ctx) {
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var swiping = false
    private var vt: VelocityTracker? = null

    init {
        addView(child, LayoutParams(-1, -2))
        clipChildren = false
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX; downY = e.rawY; swiping = false
                vt?.recycle(); vt = VelocityTracker.obtain(); vt?.addMovement(e)
            }
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(e)
                val dx = e.rawX - downX; val dy = e.rawY - downY
                if (abs(dx) > slop && abs(dx) > abs(dy) * 1.4f) {
                    swiping = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
        }
        return false
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!swiping) return e.actionMasked == MotionEvent.ACTION_DOWN
        vt?.addMovement(e)
        val dx = e.rawX - downX
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                child.translationX = dx
                child.alpha = (1f - abs(dx) / (width * 0.9f)).coerceIn(0.15f, 1f)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                vt?.computeCurrentVelocity(1000)
                val v = vt?.xVelocity ?: 0f
                vt?.recycle(); vt = null
                swiping = false
                val fling = abs(v) > 900f.dp && (v > 0) == (dx > 0)
                if (e.actionMasked == MotionEvent.ACTION_UP && (abs(dx) > width * 0.38f || fling)) dismiss(if (dx > 0) 1 else -1)
                else child.animate().translationX(0f).alpha(1f).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
            }
        }
        return true
    }

    private fun dismiss(dir: Int) {
        child.animate().translationX(dir * width.toFloat()).alpha(0f).setDuration(180).withEndAction {
            val h0 = height
            val lp = layoutParams
            ValueAnimator.ofInt(h0, 0).apply {
                duration = 200
                addUpdateListener { lp.height = it.animatedValue as Int; layoutParams = lp }
                start()
            }
            onGone()
        }.start()
    }
}
