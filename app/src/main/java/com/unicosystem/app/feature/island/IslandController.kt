package com.unicosystem.app.feature.island

import android.Manifest
import android.app.Notification
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.view.Gravity
import android.view.WindowManager
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.dpRaw
import com.unicosystem.app.core.shizuku.Priv
import com.unicosystem.app.service.UniAccessibilityService

private val Number.dp: Float get() = this.dpRaw

/**
 * Island engine (v2.1). Owns the overlay window (plus the glass window under it for the frosted and
 * liquid looks) and every source of island cards: media, calls (phone, calling apps and calls
 * relayed from another device), navigation, timers and stopwatches from any app, alarms, charging,
 * flashlight, ring / vibrate / silent, unlock, notifications with their buttons, progress
 * notifications, Bluetooth, timers, sliders, app shortcuts and the ecosystem's own events.
 *
 * The window is an accessibility overlay when UniCosystem's accessibility service is on (it can then
 * sit above the status bar, right around the camera), otherwise a normal app overlay.
 */
object IslandController : IslandView.Host {
    private lateinit var app: Context
    private val handler = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var view: IslandView? = null
    private var lp: WindowManager.LayoutParams? = null
    private var started = false
    /** True while the built-in island is running. */
    val isStarted: Boolean get() = started
    private var windowExpanded = false
    private var usingA11yWindow = false
    private var glass: IslandGlass? = null
    private var hiddenByShade = false
    private val lastMain = android.graphics.RectF()
    private var lastRadius = 0f
    private var torchId: String? = null
    private var lastRinger = -1
    private val a11yListener: () -> Unit = { handler.post { engineChanged() } }

    private val cards = LinkedHashMap<String, IslandCard>()
    private var index = 0
    private val snoozed = HashMap<String, Long>()

    private var mediaMgr: MediaSessionManager? = null
    private var mediaController: MediaController? = null
    private var lastCallName = ""
    private var callState = TelephonyManager.CALL_STATE_IDLE

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_POWER_CONNECTED -> chargingCard(true)
                Intent.ACTION_POWER_DISCONNECTED -> removeCard("charging")
                Intent.ACTION_BATTERY_CHANGED -> if (cards.containsKey("charging")) chargingCard(false)
                BluetoothDevice.ACTION_ACL_CONNECTED -> btCard(i, true)
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> btCard(i, false)
                Intent.ACTION_USER_PRESENT -> unlockCard()
                android.media.AudioManager.RINGER_MODE_CHANGED_ACTION -> if (!isInitialStickyBroadcast) ringerCard(i.getIntExtra(android.media.AudioManager.EXTRA_RINGER_MODE, -1))
            }
        }
    }

    // ---- lifecycle ---------------------------------------------------------------------------

    fun start(ctx: Context) {
        app = ctx.applicationContext
        // a separate island app is installed and switched on: hand everything to it instead
        val ext = if (IslandConfig.enabled) ExternalIsland.chosen(app) else null
        if (ext != null) {
            stop()
            ExternalIsland.relayTo = ext
            Diag.log("island", "handing island events to $ext")
            return
        }
        ExternalIsland.relayTo = null
        if (!IslandConfig.enabled || !Perms.canOverlay(app)) { stop(); return }
        if (started) { refresh(); return }
        started = true
        wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED); addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED); addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(Intent.ACTION_USER_PRESENT); addAction(android.media.AudioManager.RINGER_MODE_CHANGED_ACTION)
        }
        app.registerReceiver(receiver, f)
        try { (app.getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager).registerTorchCallback(torchCb, handler) } catch (_: Throwable) {}
        UniAccessibilityService.listeners.add(a11yListener)
        registerCallState()
        UniNotificationListener.instance?.let { onListenerReady(it) }
        handler.post(tick)
        refresh()
        Diag.log("island", "started")
    }

    fun stop() {
        ExternalIsland.relayTo = null
        if (!started) return
        started = false
        handler.removeCallbacksAndMessages(null)
        try { app.unregisterReceiver(receiver) } catch (_: Throwable) {}
        UniAccessibilityService.listeners.remove(a11yListener)
        try { (app.getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager).unregisterTorchCallback(torchCb) } catch (_: Throwable) {}
        detach()
        cards.clear()
        mediaController?.unregisterCallback(mediaCb)
        mediaController = null
    }

    /** Rebuilds the windows (the look changed: the glass window comes or goes). */
    fun rebuild() {
        if (!started) return
        handler.post { detach(); refresh() }
    }

    /** Re-reads settings (size, position, idle pill). */
    fun refresh() {
        if (!started) return
        ensureView()
        updateWindow(windowExpanded)
        syncView()
    }

    private fun ensureView() {
        if (view != null) return
        if (cards.isEmpty() && !IslandConfig.idleVisible) return
        val svc = UniAccessibilityService.instance
        usingA11yWindow = svc != null
        val wctx: Context = svc ?: app
        wm = wctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val type = if (usingA11yWindow) WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY else WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        val v = IslandView(wctx)
        v.host = this
        v.backed = addGlass(wctx, type)
        val p = WindowManager.LayoutParams(
            300.dp.toInt(), 80.dp.toInt(),
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        )
        p.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        p.title = "UniIsland"
        try {
            wm?.addView(v, p)
            view = v
            lp = p
        } catch (t: Throwable) {
            Diag.err("island", "addView", t)
            if (usingA11yWindow) { // fall back to a normal overlay
                usingA11yWindow = false
                wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                p.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                glass?.hide(); glass = null
                val v2 = IslandView(app); v2.host = this
                v2.backed = addGlass(app, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
                try { wm?.addView(v2, p); view = v2; lp = p } catch (_: Throwable) {}
            }
        }
    }

    /** The glass looks: a blur window that must be added before (under) the island window. */
    private fun addGlass(ctx: Context, type: Int): Boolean {
        glass?.hide(); glass = null
        if (!IslandConfig.glass) return false
        val g = IslandGlass(ctx, type) { handler.post { glass = null; view?.backed = false } }
        if (!g.show()) return false
        glass = g
        return true
    }

    private fun placeGlass(main: android.graphics.RectF, radius: Float) {
        val g = glass ?: return
        val p = lp ?: return
        val v = view ?: return
        val vw = if (v.width > 0) v.width else p.width
        val dx = p.x + (main.centerX() - vw / 2f).toInt()
        g.place(dx, p.y + main.top.toInt(), main.width().toInt(), main.height().toInt(), radius, !hiddenByShade && main.width() > 2f)
    }

    /** Lets the accessibility service hide the island while the notification shade is open. */
    fun setShadeOpen(open: Boolean) {
        if (!started || !::app.isInitialized) return
        handler.post {
            val want = open && IslandConfig.hideWithShade
            if (want == hiddenByShade) return@post
            hiddenByShade = want
            view?.animate()?.alpha(if (want) 0f else 1f)?.setDuration(160)?.start()
            updateWindow(windowExpanded)
        }
    }

    /** The accessibility service connected or went away: rebuild the window with the best type. */
    fun engineChanged() {
        if (!started) return
        val want = UniAccessibilityService.available
        if (view != null && want == usingA11yWindow) return
        detach()
        refresh()
    }

    /**
     * Sizes and places the idle capsule around the front camera using the display cutout.
     * Returns false when the phone reports no cutout (then the user adjusts it by hand).
     */
    fun alignToCamera(ctx: Context): Boolean {
        return try {
            val w = (ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager)
            val cut = w.maximumWindowMetrics.windowInsets.displayCutout ?: return false
            val r = cut.boundingRectTop.takeIf { !it.isEmpty } ?: cut.boundingRects.firstOrNull() ?: return false
            val d = ctx.resources.displayMetrics.density
            val screenW = w.maximumWindowMetrics.bounds.width()
            val hole = maxOf(r.width(), r.height()) / d
            val h = (hole + 12f).coerceIn(24f, 44f)
            IslandConfig.heightDp = h.toInt()
            IslandConfig.widthDp = if (IslandConfig.coverShape == 0) (h * 2.6f).toInt().coerceAtLeast(r.width() / d.toInt() + 24) else h.toInt()
            IslandConfig.offsetYDp = ((r.centerY() / d) - h / 2f).toInt().coerceAtLeast(0)
            IslandConfig.offsetXDp = ((r.centerX() - screenW / 2f) / d).toInt()
            handler.post { view?.refreshConfig(); updateWindow(windowExpanded) }
            true
        } catch (t: Throwable) { Diag.err("island", "align", t); false }
    }

    private fun detach() {
        view?.let { try { wm?.removeView(it) } catch (_: Throwable) {} }
        glass?.hide(); glass = null
        view = null
        lp = null
        windowExpanded = false
    }

    private fun updateWindow(expanded: Boolean) {
        val p = lp ?: return
        val v = view ?: return
        windowExpanded = expanded
        // keep the window just big enough for the capsule so touches next to it reach the app below
        val wNow = if (expanded) v.expandedW() else v.collapsedSpan()
        val hNow = if (expanded) 176f.dp else IslandConfig.heightDp.dp
        p.width = (wNow + 20f.dp).toInt()
        p.height = (hNow + 14f.dp).toInt()
        p.x = IslandConfig.offsetXDp.dp.toInt()
        p.y = IslandConfig.offsetYDp.dp.toInt()
        p.flags = if (hiddenByShade) p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        try { wm?.updateViewLayout(v, p) } catch (_: Throwable) {}
        if (lastMain.width() > 0f) handler.post { placeGlass(lastMain, lastRadius) }
    }

    // ---- card bookkeeping --------------------------------------------------------------------

    private fun sorted(): List<IslandCard> {
        val now = System.currentTimeMillis()
        return cards.values.filter { (snoozed[it.id] ?: 0L) < now }.sortedWith(compareByDescending<IslandCard> { it.priority }.thenByDescending { it.startedAt })
    }

    fun post(card: IslandCard) {
        if (!started && ExternalIsland.on && ::app.isInitialized) { ExternalIsland.relay(app, card); return }
        handler.post {
            if (!started) return@post
            if (card.tint == 0) card.tint = tintOf(card.art ?: card.icon)
            cards[card.id] = card
            snoozed.remove(card.id)
            index = 0
            ensureView()
            syncView()
            updateWindow(windowExpanded)
        }
    }

    fun removeCard(id: String) {
        if (!started && ExternalIsland.on && ::app.isInitialized) { ExternalIsland.cancel(app, id); return }
        handler.post {
            cards.remove(id)
            syncView()
            if (view?.expanded != true) handler.postDelayed({ if (view?.expanded != true) updateWindow(false) }, 450)
        }
    }

    private fun syncView() {
        val list = sorted()
        if (index >= list.size) index = 0
        val v = view
        if (v == null) { if (list.isNotEmpty()) { ensureView(); updateWindow(false) }; if (view == null) return }
        val vv = view ?: return
        vv.cardCount = list.size
        vv.cardIndex = index
        val cur = list.getOrNull(index)
        vv.card = cur
        val sec = list.firstOrNull { it !== cur && it.kind in liveKinds }
        if (vv.second?.id != sec?.id) { vv.second = sec; handler.post { updateWindow(windowExpanded) } } else vv.second = sec
        if (list.isEmpty()) {
            if (vv.expanded) vv.setExpanded(false)
            if (!IslandConfig.idleVisible) handler.postDelayed({ if (sorted().isEmpty() && !IslandConfig.idleVisible) detach() }, 600)
        }
        vv.invalidate()
    }

    private val tick = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            var changed = false
            val it = cards.values.iterator()
            while (it.hasNext()) {
                val c = it.next()
                if (c.expiresAt in 1 until now) { it.remove(); changed = true }
            }
            // screen off: nobody sees the island, so only expire cards, and wake less often
            val on = com.unicosystem.app.core.Power.screenOn
            if (on) updateMediaProgress()
            if (changed) syncView() else if (on) view?.invalidate()
            handler.postDelayed(this, if (on) 1000L else 5000L)
        }
    }

    fun eco(title: String, subtitle: String = "", onTap: (() -> Unit)? = null) {
        if ((!started && !ExternalIsland.on) || !IslandConfig.showEco) return
        val now = System.currentTimeMillis()
        post(IslandCard("eco", CardKind.ECO, CardPriority.ECO, title, subtitle, startedAt = now, expiresAt = now + 5500, onTap = onTap))
    }

    fun test(title: String = "UniCosystem", subtitle: String = "Your Dynamic Island is working") {
        if (!::app.isInitialized) return
        if (!started) { start(app) }
        if (!started && !ExternalIsland.on) return
        val now = System.currentTimeMillis()
        post(IslandCard("test", CardKind.TEST, CardPriority.ECO + 5, title, subtitle, startedAt = now, expiresAt = now + 6000))
    }

    /** Activities that stay on screen (these can sit in the bubble next to the island). */
    private val liveKinds = setOf(CardKind.MEDIA, CardKind.CALL, CardKind.TIMER, CardKind.CHRONO, CardKind.NAV,
        CardKind.PROGRESS, CardKind.CHARGING, CardKind.TORCH, CardKind.BATTERY)

    /**
     * Battery of your other devices: while one of them is low and not charging it stays on the island
     * (in the bubble next to another activity, or on its own). [others] is a short summary of every
     * linked device's battery, shown when the card is opened.
     */
    fun peerBattery(peerId: String, name: String, pct: Int, charging: Boolean, others: String) {
        if (!started && !ExternalIsland.on) return
        val id = "pb:$peerId"
        if (!IslandConfig.showPeerBattery || pct < 0 || charging || pct > IslandConfig.peerBatteryLow) {
            if (cards.containsKey(id) || relayedBattery.remove(id)) removeCard(id); return
        }
        if (!started) {
            // handed to another island app: only post when the number changes
            if (relayedBatteryPct[id] == pct) return
            relayedBatteryPct[id] = pct; relayedBattery.add(id)
            post(IslandCard(id, CardKind.BATTERY, CardPriority.BATTERY, "$pct%", "$name battery low", progress = pct / 100f, number = pct,
                startedAt = System.currentTimeMillis()).also { it.extra = others })
            return
        }
        val c = cards[id] ?: IslandCard(id, CardKind.BATTERY, CardPriority.BATTERY, "$pct%", startedAt = System.currentTimeMillis())
        val changed = c.number != pct || !cards.containsKey(id)
        c.title = "$pct%"
        c.subtitle = "$name battery low"
        c.extra = others
        c.number = pct
        c.progress = pct / 100f
        if (changed) post(c) else handler.post { view?.invalidate() }
    }

    fun clearPeerBattery(peerId: String) {
        relayedBatteryPct.remove("pb:$peerId")
        if (cards.containsKey("pb:$peerId") || relayedBattery.remove("pb:$peerId")) removeCard("pb:$peerId")
    }
    private val relayedBattery = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    private val relayedBatteryPct = java.util.concurrent.ConcurrentHashMap<String, Int>()

    // ---- IslandView.Host ---------------------------------------------------------------------

    override fun onShape(main: android.graphics.RectF, radius: Float, bubble: android.graphics.RectF?, settled: Boolean) {
        lastMain.set(main); lastRadius = radius
        placeGlass(main, radius)
    }

    override fun onBubble() {
        val v = view ?: return
        val sec = v.second ?: return
        val list = sorted()
        val i = list.indexOfFirst { it.id == sec.id }
        if (i < 0) return
        index = i
        syncView()
        updateWindow(true)
        handler.post { v.setExpanded(true); scheduleAutoCollapse() }
    }

    override fun onExpandedChanged(expanded: Boolean) {
        if (expanded) { updateWindow(true) }
        else handler.postDelayed({ if (view?.expanded != true) updateWindow(false) }, 520)
    }

    override fun onCycle(dir: Int) {
        val list = sorted()
        if (list.size < 2) return
        index = (index + dir + list.size) % list.size
        view?.cardIndex = index
        view?.card = list[index]
    }

    override fun onGesture(kind: String) {
        val v = view ?: return
        val c = v.card
        val action = when (kind) {
            "tap" -> IslandConfig.onTap
            "double" -> IslandConfig.onDouble
            "long" -> IslandConfig.onLong
            "down" -> IslandConfig.onSwipeDown
            else -> IslandConfig.onSwipeUp
        }
        if (kind == "tap" && c?.kind == CardKind.TORCH) { setTorch(false); return }
        if (kind == "tap" && (c?.kind == CardKind.UNLOCK || c?.kind == CardKind.RINGER)) { cards.remove(c.id); syncView(); return }
        when (action) {
            IslandConfig.G_EXPAND -> {
                if (c == null) return
                if (!v.expanded) { updateWindow(true); handler.post { v.setExpanded(true) } } else v.setExpanded(false)
                if (v.expanded) scheduleAutoCollapse()
            }
            IslandConfig.G_OPEN -> if (c != null) openSource(c)
            IslandConfig.G_PLAYPAUSE -> mediaController?.let { mc ->
                if (mc.playbackState?.state == PlaybackState.STATE_PLAYING) mc.transportControls.pause() else mc.transportControls.play()
            }
            IslandConfig.G_DISMISS -> {
                if (c == null) return
                v.setExpanded(false)
                if (c.kind == CardKind.MEDIA || c.kind == CardKind.CHARGING || c.kind == CardKind.TIMER) snoozed[c.id] = System.currentTimeMillis() + 90_000
                else cards.remove(c.id)
                syncView()
            }
            IslandConfig.G_VOLUME -> showSlider("volume")
            IslandConfig.G_BRIGHTNESS -> showSlider("brightness")
            IslandConfig.G_SHORTCUTS -> showShortcuts()
            IslandConfig.G_SCROLLTOP -> {
                val ok = UniAccessibilityService.instance?.scrollToTop() ?: false
                if (!ok) eco("Scroll to top", "Turn on UniCosystem's accessibility service")
            }
        }
    }

    private fun scheduleAutoCollapse() {
        handler.removeCallbacks(autoCollapse)
        val s = IslandConfig.autoHideSec
        if (s > 0) handler.postDelayed(autoCollapse, s * 2500L)
    }

    private val autoCollapse = Runnable { view?.setExpanded(false) }

    private fun openSource(c: IslandCard) {
        try {
            val t = c.onTap
            if (t != null) { t(); return }
            val pi = c.intent
            if (pi != null) { pi.send(); return }
            if (c.pkg.isNotEmpty()) {
                app.packageManager.getLaunchIntentForPackage(c.pkg)?.let { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); app.startActivity(it) }
            }
        } catch (t: Throwable) { Diag.err("island", "open source", t) }
    }

    override fun onAction(card: IslandCard, action: String) {
        when (action) {
            "prev" -> mediaController?.transportControls?.skipToPrevious()
            "next" -> mediaController?.transportControls?.skipToNext()
            "toggle" -> {
                val mc = mediaController ?: return
                if (mc.playbackState?.state == PlaybackState.STATE_PLAYING) mc.transportControls.pause() else mc.transportControls.play()
            }
            "accept", "decline", "end" -> {
                if (card.remotePeer.isNotEmpty()) {
                    val link = com.unicosystem.app.core.net.Hub.link(card.remotePeer)
                    if (link != null) com.unicosystem.app.feature.remote.Remote.request(link, "call_relay", if (action == "accept") "answer" else "end")
                    removeCard(card.id)
                } else try {
                    val tm = app.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
                    if (Perms.answerCalls(app)) { if (action == "accept") tm.acceptRingingCall() else tm.endCall() }
                } catch (_: Throwable) {}
            }
            "cancel" -> if (card.kind == CardKind.TIMER) { com.unicosystem.app.feature.remote.Timers.cancel(app, broadcast = true); view?.setExpanded(false) }
            "add" -> if (card.kind == CardKind.TIMER) {
                val left = ((card.endAt - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
                com.unicosystem.app.feature.remote.Timers.start(app, left + 60, card.title, com.unicosystem.app.core.Prefs.deviceName, broadcast = true)
            }
            "torch_off" -> { setTorch(false); view?.setExpanded(false) }
            else -> if (action.startsWith("na:")) {
                val a = card.actions.getOrNull(action.substring(3).toIntOrNull() ?: -1)
                try { a?.intent?.send() } catch (t: Throwable) { Diag.err("island", "notification action", t) }
                view?.setExpanded(false)
            } else if (action.startsWith("app:")) {
                val pkg = action.substring(4)
                try { app.packageManager.getLaunchIntentForPackage(pkg)?.let { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); app.startActivity(it) } } catch (_: Throwable) {}
                view?.setExpanded(false)
                removeCard("shortcuts")
            }
        }
        handler.postDelayed({ updateMediaCard() }, 250)
        if (view?.expanded == true) scheduleAutoCollapse()
    }

    // ---- notifications -----------------------------------------------------------------------

    fun onNotificationPosted(ctx: Context, sbn: StatusBarNotification) {
        if (!started) return
        val n = sbn.notification
        if (sbn.packageName == ctx.packageName) return
        val cat = n.category
        if (cat == Notification.CATEGORY_TRANSPORT) return
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""

        val actions = actionsOf(n)
        if (cat == Notification.CATEGORY_CALL && IslandConfig.showCalls) {
            if (title.isNotEmpty()) { lastCallName = title; handler.post { updateCallCard() } }
            // calls from calling apps (WhatsApp, Messenger, Meet...) while the phone itself is idle
            if (callState == TelephonyManager.CALL_STATE_IDLE && sbn.packageName != "com.android.dialer" && sbn.packageName != "com.samsung.android.incallui" && sbn.packageName != "com.google.android.dialer") {
                val id = "voip:" + sbn.key
                val ringing = actions.any { a -> a.label.contains("answer", true) || a.label.contains("accept", true) }
                val c = cards[id] ?: IslandCard(id, CardKind.CALL, CardPriority.CALL, title.ifEmpty { appLabel(ctx, sbn.packageName) }, startedAt = System.currentTimeMillis())
                if (c.ringing && !ringing) c.startedAt = System.currentTimeMillis()
                c.title = title.ifEmpty { appLabel(ctx, sbn.packageName) }
                c.subtitle = if (ringing) "${appLabel(ctx, sbn.packageName)} call" else text
                c.ringing = ringing; c.actions = actions; c.pkg = sbn.packageName; c.intent = n.contentIntent
                c.icon = c.icon ?: drawableToBitmap(n.getLargeIcon()?.loadDrawable(ctx), 96, tint = false)
                post(c)
            }
            return
        }
        // turn-by-turn navigation (Maps, Waze...)
        if (IslandConfig.showNav && (cat == "navigation" || (sbn.packageName in navApps && n.flags and Notification.FLAG_ONGOING_EVENT != 0))) {
            if (title.isEmpty() && text.isEmpty()) return
            val id = "nav:" + sbn.packageName
            val c = cards[id] ?: IslandCard(id, CardKind.NAV, CardPriority.NAV, title, startedAt = System.currentTimeMillis())
            c.title = title; c.subtitle = text
            c.extra = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString() ?: ""
            c.art = drawableToBitmap(n.getLargeIcon()?.loadDrawable(ctx), 96, tint = false)
            c.pkg = sbn.packageName; c.intent = n.contentIntent
            post(c)
            return
        }
        // timers and stopwatches from any app (a running chronometer in the notification)
        if (IslandConfig.showTimers && extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false) && n.`when` > 0 &&
            (cat == "stopwatch" || cat == Notification.CATEGORY_ALARM || n.flags and Notification.FLAG_ONGOING_EVENT != 0)) {
            val id = "ch:" + sbn.key
            val c = cards[id] ?: IslandCard(id, CardKind.CHRONO, CardPriority.CHRONO, title, startedAt = System.currentTimeMillis())
            c.title = title.ifEmpty { appLabel(ctx, sbn.packageName) }; c.subtitle = text
            c.endAt = n.`when`
            c.chrono = if (extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false)) 1 else 2
            c.actions = actions; c.pkg = sbn.packageName; c.intent = n.contentIntent
            c.icon = c.icon ?: appIcon(ctx, sbn.packageName)
            post(c)
            return
        }
        // a ringing alarm or timer: show it with its own buttons (Dismiss, Snooze...)
        if (cat == Notification.CATEGORY_ALARM && actions.isNotEmpty()) {
            val now = System.currentTimeMillis()
            post(IslandCard("al:" + sbn.key, CardKind.NOTIF, CardPriority.ALARM, title.ifEmpty { "Alarm" }, text,
                icon = appIcon(ctx, sbn.packageName), startedAt = now, pkg = sbn.packageName, intent = n.contentIntent, actions = actions))
            handler.post { updateWindow(true); handler.post { view?.setExpanded(true) } }
            return
        }
        // progress notifications (downloads, uploads, installs...)
        val pMax = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        if (IslandConfig.showProgress && pMax > 0 && !extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)) {
            val pv = extras.getInt(Notification.EXTRA_PROGRESS, 0)
            val id = "p:" + sbn.key
            val now = System.currentTimeMillis()
            val c = cards[id] ?: IslandCard(id, CardKind.PROGRESS, CardPriority.PROGRESS, title.ifEmpty { appLabel(ctx, sbn.packageName) }, text,
                icon = drawableToBitmap(n.smallIcon?.loadDrawable(ctx), 72), startedAt = now, pkg = sbn.packageName, intent = n.contentIntent)
            c.title = title.ifEmpty { appLabel(ctx, sbn.packageName) }; c.subtitle = text
            c.progress = (pv.toFloat() / pMax).coerceIn(0f, 1f)
            c.expiresAt = if (pv >= pMax) now + 3000 else 0L
            post(c)
            return
        }
        if (!IslandConfig.showNotifs) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return
        if (title.isEmpty() && text.isEmpty()) return
        if (IslandConfig.appMode == 1 && !IslandConfig.apps.contains(sbn.packageName)) return

        val icon = drawableToBitmap(n.getLargeIcon()?.loadDrawable(ctx) ?: n.smallIcon?.loadDrawable(ctx), 96)
        val now = System.currentTimeMillis()
        val card = IslandCard(
            "n:" + sbn.key, CardKind.NOTIF, CardPriority.NOTIF, title.ifEmpty { appLabel(ctx, sbn.packageName) }, text,
            icon = icon, startedAt = now, expiresAt = now + IslandConfig.autoHideSec.coerceAtLeast(2) * 1000L,
            pkg = sbn.packageName, intent = n.contentIntent, actions = actions
        )
        post(card)
    }

    fun onNotificationRemoved(sbn: StatusBarNotification) {
        for (id in listOf("n:", "p:", "voip:", "ch:", "al:").map { it + sbn.key } + ("nav:" + sbn.packageName)) if (cards.containsKey(id)) removeCard(id)
    }

    private val navApps = setOf("com.google.android.apps.maps", "com.waze", "com.here.app.maps", "com.sygic.aura",
        "net.osmand", "net.osmand.plus", "ru.yandex.yandexnavi", "com.mapswithme.maps.pro", "app.organicmaps")

    /** Up to three buttons of a notification (skipping reply boxes that need typed text). */
    private fun actionsOf(n: Notification): List<CardAction> {
        val list = n.actions ?: return emptyList()
        return list.filter { it.title != null && it.remoteInputs.isNullOrEmpty() }.take(3).map { CardAction(it.title.toString(), it.actionIntent) }
    }

    private fun appIcon(ctx: Context, pkg: String): Bitmap? = try {
        drawableToBitmap(ctx.packageManager.getApplicationIcon(pkg), 96, tint = false)
    } catch (_: Throwable) { null }

    // ---- flashlight / ringer / unlock ----------------------------------------------------------

    private val torchCb = object : android.hardware.camera2.CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (!IslandConfig.showTorch) return
            if (enabled) {
                torchId = cameraId
                post(IslandCard("torch", CardKind.TORCH, CardPriority.TORCH, "Flashlight", startedAt = System.currentTimeMillis()))
            } else if (torchId == null || torchId == cameraId) removeCard("torch")
        }
    }

    private fun setTorch(on: Boolean) {
        try {
            val cm = app.getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
            val id = torchId ?: cm.cameraIdList.firstOrNull() ?: return
            cm.setTorchMode(id, on)
        } catch (t: Throwable) { Diag.err("island", "torch", t) }
    }

    private fun ringerCard(mode: Int) {
        if (!started || !IslandConfig.showRinger || mode < 0 || mode == lastRinger) { lastRinger = mode; return }
        lastRinger = mode
        val now = System.currentTimeMillis()
        val title = when (mode) { 0 -> "Silent"; 1 -> "Vibrate"; else -> "Ring" }
        post(IslandCard("ringer", CardKind.RINGER, CardPriority.RINGER, title, number = mode, startedAt = now, expiresAt = now + 2200))
    }

    private fun unlockCard() {
        if (!started || !IslandConfig.showUnlock) return
        val now = System.currentTimeMillis()
        post(IslandCard("unlock", CardKind.UNLOCK, CardPriority.UNLOCK, "Unlocked", startedAt = now, expiresAt = now + 1500))
    }

    // ---- v2 cards ------------------------------------------------------------------------------

    fun startTimer(label: String, endAt: Long) {
        if (!started || !IslandConfig.showTimers) return
        val now = System.currentTimeMillis()
        val c = cards["timer"] ?: IslandCard("timer", CardKind.TIMER, CardPriority.TIMER, label, startedAt = now)
        if (c.endAt != endAt) c.startedAt = now
        c.title = label; c.endAt = endAt
        post(c)
    }

    fun stopTimer() { if (::app.isInitialized) removeCard("timer") }

    private var sliderStream = android.media.AudioManager.STREAM_MUSIC

    /** Shows a volume or brightness slider right in the capsule (expanded). */
    fun showSlider(kind: String) {
        if (!started) return
        val now = System.currentTimeMillis()
        val c = IslandCard("slider", CardKind.SLIDER, CardPriority.SLIDER, kind, startedAt = now, expiresAt = now + 4000)
        c.slider = kind
        if (kind == "brightness") {
            c.value = try { android.provider.Settings.System.getInt(app.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f } catch (_: Throwable) { 0.5f }
            if (!canBrightness()) c.subtitle = "Allow 'Modify system settings' in UniCosystem → Tools"
        } else {
            val am = app.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            sliderStream = if (am.mode == android.media.AudioManager.MODE_IN_CALL) android.media.AudioManager.STREAM_VOICE_CALL else android.media.AudioManager.STREAM_MUSIC
            c.value = am.getStreamVolume(sliderStream).toFloat() / am.getStreamMaxVolume(sliderStream).coerceAtLeast(1)
        }
        post(c)
        handler.post { updateWindow(true); handler.post { view?.setExpanded(true) } }
    }

    private fun canBrightness() = (try { android.provider.Settings.System.canWrite(app) } catch (_: Throwable) { false }) || Priv.isReady

    override fun onSlider(card: IslandCard, value: Float, done: Boolean) {
        card.expiresAt = System.currentTimeMillis() + 3500
        if (card.slider == "brightness") {
            val v = (value * 255).toInt().coerceIn(1, 255)
            try {
                if (android.provider.Settings.System.canWrite(app)) {
                    android.provider.Settings.System.putInt(app.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE, 0)
                    android.provider.Settings.System.putInt(app.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, v)
                } else if (Priv.isReady && done) Priv.execAsync("settings put system screen_brightness_mode 0; settings put system screen_brightness $v")
            } catch (_: Throwable) {}
        } else {
            val am = app.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            val max = am.getStreamMaxVolume(sliderStream)
            try { am.setStreamVolume(sliderStream, Math.round(value * max), 0) } catch (_: Throwable) {}
        }
        if (done) scheduleCollapseFor(card.id, 2500)
    }

    private fun scheduleCollapseFor(id: String, ms: Long) {
        handler.postDelayed({ if (view?.card?.id == id) view?.setExpanded(false) }, ms)
    }

    /** Row of the user's shortcut apps in the capsule. */
    fun showShortcuts() {
        if (!started) return
        val pm = app.packageManager
        val list = IslandConfig.shortcutApps.mapNotNull { pkg ->
            try {
                val ai = pm.getApplicationInfo(pkg, 0)
                Shortcut(pkg, pm.getApplicationLabel(ai).toString(), drawableToBitmap(pm.getApplicationIcon(ai), 96, tint = false))
            } catch (_: Throwable) { null }
        }
        val now = System.currentTimeMillis()
        val c = IslandCard("shortcuts", CardKind.SHORTCUTS, CardPriority.SHORTCUTS, "Shortcuts", startedAt = now, expiresAt = now + 7000)
        c.shortcuts = list
        post(c)
        handler.post { updateWindow(true); handler.post { view?.setExpanded(true) } }
    }

    /** Generic progress card (used for file transfers). [fraction] < 0 removes it. */
    fun progress(id: String, title: String, subtitle: String, fraction: Float) {
        if (!started && ExternalIsland.on) {
            if (fraction < 0f) removeCard("x:$id")
            else post(IslandCard("x:$id", CardKind.PROGRESS, CardPriority.PROGRESS + 2, title, subtitle, progress = fraction.coerceIn(0f, 1f),
                startedAt = System.currentTimeMillis(), expiresAt = if (fraction >= 1f) System.currentTimeMillis() + 2500 else 0L))
            return
        }
        if (!started) return
        if (fraction < 0f) { removeCard("x:$id"); return }
        val c = cards["x:$id"] ?: IslandCard("x:$id", CardKind.PROGRESS, CardPriority.PROGRESS + 2, title, subtitle, startedAt = System.currentTimeMillis())
        c.title = title; c.subtitle = subtitle; c.progress = fraction.coerceIn(0f, 1f)
        c.expiresAt = if (fraction >= 1f) System.currentTimeMillis() + 2500 else 0L
        if (cards.containsKey(c.id)) handler.post { view?.invalidate() } else post(c)
    }

    /** A notification mirrored from another device. */
    fun notify(appName: String, title: String, fromDevice: String) {
        if (!started || !IslandConfig.showNotifs) return
        val now = System.currentTimeMillis()
        post(IslandCard("m:$fromDevice", CardKind.NOTIF, CardPriority.NOTIF, title, "$appName · $fromDevice", startedAt = now,
            expiresAt = now + IslandConfig.autoHideSec.coerceAtLeast(2) * 1000L))
    }

    /** A call ringing on another device (answer / hang up are sent there). */
    fun remoteCall(peerId: String, deviceName: String, ringing: Boolean) {
        if (!started || !IslandConfig.showCalls) return
        val id = "rc:$peerId"
        if (!ringing) { removeCard(id); return }
        val c = IslandCard(id, CardKind.CALL, CardPriority.CALL, "Call on $deviceName", "Incoming call", startedAt = System.currentTimeMillis(), ringing = true, remotePeer = peerId)
        c.expiresAt = System.currentTimeMillis() + 60_000
        post(c)
    }

    /** Average colour of a picture, made a little more vivid; used to tint the capsule outline. */
    private fun tintOf(b: Bitmap?): Int {
        if (b == null) return 0
        return try {
            val s = Bitmap.createScaledBitmap(if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b, 12, 12, true)
            var r = 0L; var g = 0L; var bl = 0L; var n = 0L
            for (y in 0 until 12) for (x in 0 until 12) {
                val p = s.getPixel(x, y)
                if (android.graphics.Color.alpha(p) < 128) continue
                val hsv = FloatArray(3); android.graphics.Color.colorToHSV(p, hsv)
                val wgt = (1 + hsv[1] * 4).toLong()
                r += android.graphics.Color.red(p) * wgt; g += android.graphics.Color.green(p) * wgt; bl += android.graphics.Color.blue(p) * wgt; n += wgt
            }
            if (n == 0L) return 0
            val hsv = FloatArray(3)
            android.graphics.Color.RGBToHSV((r / n).toInt(), (g / n).toInt(), (bl / n).toInt(), hsv)
            hsv[1] = (hsv[1] * 1.4f).coerceIn(0.35f, 1f); hsv[2] = hsv[2].coerceIn(0.75f, 1f)
            android.graphics.Color.HSVToColor(hsv)
        } catch (_: Throwable) { 0 }
    }

    private fun appLabel(ctx: Context, pkg: String): String = try {
        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) { pkg }

    private fun drawableToBitmap(d: Drawable?, size: Int, tint: Boolean = true): Bitmap? {
        if (d == null) return null
        if (d is BitmapDrawable && d.bitmap != null) return d.bitmap
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        d.setBounds(0, 0, size, size)
        if (tint) d.setTint(0xFFFFFFFF.toInt())
        d.draw(c)
        return b
    }

    // ---- media -------------------------------------------------------------------------------

    private val mediaCb = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) { updateMediaCard() }
        override fun onMetadataChanged(metadata: MediaMetadata?) { updateMediaCard() }
        override fun onSessionDestroyed() { handler.post { pickController(); updateMediaCard() } }
    }

    fun onListenerReady(l: UniNotificationListener) {
        if (!started) return
        handler.post {
            try {
                val mm = app.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
                mediaMgr = mm
                val cn = ComponentName(app, UniNotificationListener::class.java)
                mm.addOnActiveSessionsChangedListener({ handler.post { pickController(); updateMediaCard() } }, cn, handler)
                pickController()
                updateMediaCard()
            } catch (t: Throwable) { Diag.err("island", "media sessions", t) }
        }
    }

    private fun pickController() {
        try {
            val mm = mediaMgr ?: return
            val list = mm.getActiveSessions(ComponentName(app, UniNotificationListener::class.java))
            val best = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull()
            if (best?.sessionToken != mediaController?.sessionToken) {
                mediaController?.unregisterCallback(mediaCb)
                mediaController = best
                best?.registerCallback(mediaCb, handler)
            }
        } catch (_: Throwable) {}
    }

    private fun updateMediaCard() {
        if (!started || !IslandConfig.showMedia) { cards.remove("media"); syncView(); return }
        val mc = mediaController
        val st = mc?.playbackState
        val md = mc?.metadata
        if (mc == null || md == null || st == null || st.state == PlaybackState.STATE_STOPPED || st.state == PlaybackState.STATE_NONE) {
            if (cards.remove("media") != null) syncView()
            return
        }
        val title = md.getString(MediaMetadata.METADATA_KEY_TITLE) ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: "Playing"
        val artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: ""
        val art = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val playing = st.state == PlaybackState.STATE_PLAYING
        val dur = md.getLong(MediaMetadata.METADATA_KEY_DURATION)
        val existing = cards["media"]
        val c = existing ?: IslandCard("media", CardKind.MEDIA, CardPriority.MEDIA, title, artist, startedAt = System.currentTimeMillis())
        val wasPlaying = existing?.playing ?: false
        val changedTrack = existing != null && existing.title != title
        if (c.art !== art) c.tint = tintOf(art)
        c.title = title; c.subtitle = artist; c.art = art; c.playing = playing
        c.pkg = mc.packageName ?: ""
        c.progress = if (dur > 0) (currentPosition(st).toFloat() / dur).coerceIn(0f, 1f) else -1f
        if (existing == null || (playing && !wasPlaying) || changedTrack) { c.startedAt = System.currentTimeMillis(); snoozed.remove("media") }
        cards["media"] = c
        ensureView(); updateWindow(windowExpanded)
        syncView()
    }

    private fun currentPosition(st: PlaybackState): Long {
        if (st.state != PlaybackState.STATE_PLAYING) return st.position
        val delta = SystemClock.elapsedRealtime() - st.lastPositionUpdateTime
        return st.position + (delta * st.playbackSpeed).toLong()
    }

    private fun updateMediaProgress() {
        val c = cards["media"] ?: return
        val mc = mediaController ?: return
        val st = mc.playbackState ?: return
        val dur = mc.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        if (dur > 0) c.progress = (currentPosition(st).toFloat() / dur).coerceIn(0f, 1f)
    }

    // ---- charging / bluetooth / calls --------------------------------------------------------

    private fun chargingCard(plugged: Boolean) {
        if (!IslandConfig.showCharging) return
        val i = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
        val l = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
        val s = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val pct = if (s > 0) l * 100 / s else l
        val now = System.currentTimeMillis()
        val c = cards["charging"] ?: IslandCard("charging", CardKind.CHARGING, CardPriority.CHARGING, "$pct%", "Charging", startedAt = now)
        c.title = "$pct%"
        c.subtitle = if (pct >= 100) "Fully charged" else "Charging"
        c.progress = pct / 100f
        if (plugged) { c.startedAt = now; c.expiresAt = now + 8000 }
        post(c)
    }

    private fun btCard(i: Intent, connected: Boolean) {
        if (!IslandConfig.showBluetooth || !connected) return
        var name = "Bluetooth device"
        try {
            if (Build.VERSION.SDK_INT < 31 || app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
                @Suppress("DEPRECATION")
                val d: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                else i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                d?.name?.let { name = it }
            }
        } catch (_: Throwable) {}
        val now = System.currentTimeMillis()
        post(IslandCard("bt", CardKind.BLUETOOTH, CardPriority.BLUETOOTH, name, "Connected", startedAt = now, expiresAt = now + 4500))
    }

    private fun registerCallState() {
        if (!Perms.phoneState(app)) return
        try {
            val tm = app.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
            if (Build.VERSION.SDK_INT >= 31) {
                tm.registerTelephonyCallback(app.mainExecutor, object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(state: Int) { callState = state; handler.post { updateCallCard() } }
                })
            } else {
                @Suppress("DEPRECATION")
                tm.listen(object : PhoneStateListener() {
                    @Deprecated("old API") override fun onCallStateChanged(state: Int, phoneNumber: String?) { callState = state; handler.post { updateCallCard() } }
                }, PhoneStateListener.LISTEN_CALL_STATE)
            }
        } catch (t: Throwable) { Diag.err("island", "call state", t) }
    }

    private fun updateCallCard() {
        if (!IslandConfig.showCalls) return
        when (callState) {
            TelephonyManager.CALL_STATE_RINGING -> {
                val c = cards["call"] ?: IslandCard("call", CardKind.CALL, CardPriority.CALL, lastCallName.ifEmpty { "Phone" }, startedAt = System.currentTimeMillis())
                c.title = lastCallName.ifEmpty { "Phone" }; c.ringing = true; c.startedAt = System.currentTimeMillis()
                post(c)
            }
            TelephonyManager.CALL_STATE_OFFHOOK -> {
                val c = cards["call"] ?: IslandCard("call", CardKind.CALL, CardPriority.CALL, lastCallName.ifEmpty { "Phone" }, startedAt = System.currentTimeMillis())
                if (c.ringing) c.startedAt = System.currentTimeMillis()
                c.ringing = false
                c.title = lastCallName.ifEmpty { "Phone" }
                post(c)
            }
            else -> { lastCallName = ""; removeCard("call") }
        }
    }

    @Suppress("unused")
    private fun accessibilityAvailable() = UniAccessibilityService.available
}
