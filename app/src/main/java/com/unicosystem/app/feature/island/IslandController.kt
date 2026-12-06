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
import com.unicosystem.app.core.dp
import com.unicosystem.app.service.UniAccessibilityService

/**
 * Owns the overlay window and every source of island cards (media, calls, charging, notifications,
 * Bluetooth and the ecosystem's own events).
 */
object IslandController : IslandView.Host {
    private lateinit var app: Context
    private val handler = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var view: IslandView? = null
    private var lp: WindowManager.LayoutParams? = null
    private var started = false
    private var windowExpanded = false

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
            }
        }
    }

    // ---- lifecycle ---------------------------------------------------------------------------

    fun start(ctx: Context) {
        app = ctx.applicationContext
        if (!IslandConfig.enabled || !Perms.canOverlay(app)) { stop(); return }
        if (started) { refresh(); return }
        started = true
        wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED); addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED); addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        app.registerReceiver(receiver, f)
        registerCallState()
        UniNotificationListener.instance?.let { onListenerReady(it) }
        handler.post(tick)
        refresh()
        Diag.log("island", "started")
    }

    fun stop() {
        if (!started) return
        started = false
        handler.removeCallbacksAndMessages(null)
        try { app.unregisterReceiver(receiver) } catch (_: Throwable) {}
        detach()
        cards.clear()
        mediaController?.unregisterCallback(mediaCb)
        mediaController = null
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
        val v = IslandView(app)
        v.host = this
        val p = WindowManager.LayoutParams(
            300.dp.toInt(), 80.dp.toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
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
        } catch (t: Throwable) { Diag.err("island", "addView", t) }
    }

    private fun detach() {
        view?.let { try { wm?.removeView(it) } catch (_: Throwable) {} }
        view = null
        lp = null
        windowExpanded = false
    }

    private fun updateWindow(expanded: Boolean) {
        val p = lp ?: return
        val v = view ?: return
        windowExpanded = expanded
        val dm = app.resources.displayMetrics
        val ew = minOf(IslandConfig.expandedWidthDp.dp, dm.widthPixels - 8f.dp)
        val cWidth = maxOf(IslandConfig.widthDp.dp + 90f.dp, 260f.dp)
        p.width = ((if (expanded) ew else cWidth) + 16f.dp).toInt()
        p.height = ((if (expanded) 176f.dp else IslandConfig.heightDp.dp) + 16f.dp).toInt()
        p.x = IslandConfig.offsetXDp.dp.toInt()
        p.y = IslandConfig.offsetYDp.dp.toInt()
        try { wm?.updateViewLayout(v, p) } catch (_: Throwable) {}
    }

    // ---- card bookkeeping --------------------------------------------------------------------

    private fun sorted(): List<IslandCard> {
        val now = System.currentTimeMillis()
        return cards.values.filter { (snoozed[it.id] ?: 0L) < now }.sortedWith(compareByDescending<IslandCard> { it.priority }.thenByDescending { it.startedAt })
    }

    fun post(card: IslandCard) {
        handler.post {
            if (!started) return@post
            cards[card.id] = card
            snoozed.remove(card.id)
            index = 0
            ensureView()
            updateWindow(windowExpanded)
            syncView()
        }
    }

    fun removeCard(id: String) {
        handler.post {
            cards.remove(id)
            syncView()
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
        vv.card = list.getOrNull(index)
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
            updateMediaProgress()
            if (changed) syncView() else view?.invalidate()
            handler.postDelayed(this, 1000)
        }
    }

    fun eco(title: String, subtitle: String = "", onTap: (() -> Unit)? = null) {
        if (!started || !IslandConfig.showEco) return
        val now = System.currentTimeMillis()
        post(IslandCard("eco", CardKind.ECO, CardPriority.ECO, title, subtitle, startedAt = now, expiresAt = now + 5500, onTap = onTap))
    }

    fun test(title: String = "UniCosystem", subtitle: String = "Your Dynamic Island is working") {
        if (!::app.isInitialized) return
        if (!started) { start(app) }
        val now = System.currentTimeMillis()
        post(IslandCard("test", CardKind.TEST, CardPriority.ECO + 5, title, subtitle, startedAt = now, expiresAt = now + 6000))
    }

    // ---- IslandView.Host ---------------------------------------------------------------------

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
            "long" -> IslandConfig.onLong
            else -> IslandConfig.onSwipeUp
        }
        if (c == null) return
        when (action) {
            IslandConfig.G_EXPAND -> {
                if (!v.expanded) { updateWindow(true); handler.post { v.setExpanded(true) } } else v.setExpanded(false)
                if (v.expanded) scheduleAutoCollapse()
            }
            IslandConfig.G_OPEN -> openSource(c)
            IslandConfig.G_PLAYPAUSE -> if (c.kind == CardKind.MEDIA) onAction(c, "toggle")
            IslandConfig.G_DISMISS -> {
                v.setExpanded(false)
                if (c.kind == CardKind.MEDIA || c.kind == CardKind.CHARGING) snoozed[c.id] = System.currentTimeMillis() + 90_000
                else cards.remove(c.id)
                syncView()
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
            "accept" -> try { if (Perms.answerCalls(app)) (app.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).acceptRingingCall() } catch (_: Throwable) {}
            "decline", "end" -> try {
                if (Perms.answerCalls(app)) (app.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).endCall()
            } catch (_: Throwable) {}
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

        if (cat == Notification.CATEGORY_CALL && IslandConfig.showCalls) {
            if (title.isNotEmpty()) { lastCallName = title; handler.post { updateCallCard() } }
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
            pkg = sbn.packageName, intent = n.contentIntent
        )
        post(card)
    }

    fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (cards.containsKey("n:" + sbn.key)) removeCard("n:" + sbn.key)
    }

    private fun appLabel(ctx: Context, pkg: String): String = try {
        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) { pkg }

    private fun drawableToBitmap(d: Drawable?, size: Int): Bitmap? {
        if (d == null) return null
        if (d is BitmapDrawable && d.bitmap != null) return d.bitmap
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        d.setBounds(0, 0, size, size)
        d.setTint(0xFFFFFFFF.toInt())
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
