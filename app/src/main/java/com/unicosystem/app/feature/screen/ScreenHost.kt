package com.unicosystem.app.feature.screen

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Notif
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.Msg
import com.unicosystem.app.core.net.PacketReader
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.core.shizuku.Priv

/** Coordinates a screen-share request: consent -> MediaProjection permission -> capture service. */
object ScreenHost {
    class Request(val link: PeerLink, val fps: Int, val shortSide: Int, val mbps: Int, val control: Boolean, val auto: Boolean = false)

    private lateinit var app: Context
    private var started = false
    @Volatile var pending: Request? = null
        private set
    @Volatile var controlAllowed = false
        private set

    fun start(ctx: Context) {
        if (started) return
        started = true
        app = ctx.applicationContext
        Hub.on(Msg.SCREEN_REQ) { l, b -> onRequest(l, b) }
        Hub.on(Msg.SCREEN_KEYREQ) { l, _ -> if (ScreenState.hostingPeer == l.peerId) ScreenCaptureService.instance?.requestKey() }
        Hub.on(Msg.INPUT) { l, b ->
            if (ScreenState.hostingPeer == l.peerId && controlAllowed) InputInjector.handle(app, b)
        }
        // Viewer closed its window. (SCREEN_STOP is only ever host -> viewer: before v2 both sides
        // registered a SCREEN_STOP handler and the viewer's replaced the host's, so the X button
        // never stopped the share.)
        Hub.on(Msg.SCREEN_CLOSE) { l, _ ->
            if (ScreenState.hostingPeer == l.peerId) ScreenCaptureService.stop(app)
            else if (pending?.link?.peerId == l.peerId) { pending = null; Notif.cancel(app, Notif.ID_ALERT_BASE + 1) }
        }
        Hub.on(Msg.SCREEN_FEEDBACK) { l, b ->
            if (ScreenState.hostingPeer == l.peerId) ScreenCaptureService.instance?.onFeedback(b)
        }
        Hub.on(Msg.SCREEN_LIMIT) { l, b ->
            if (ScreenState.hostingPeer == l.peerId) {
                val r = PacketReader(b)
                ScreenCaptureService.instance?.onViewerLimit(r.int(), r.int())
            }
        }
    }

    private fun onRequest(link: PeerLink, body: ByteArray) {
        val r = PacketReader(body)
        val fps = r.int()
        val short = r.int()
        val mbps = r.int()
        val control = r.bool()
        if (ScreenState.hostingPeer == link.peerId) {
            // Same viewer asked again (its window was re-opened): resend the setup and a keyframe.
            ScreenCaptureService.instance?.resync()
            return
        }
        val pol = com.unicosystem.app.feature.remote.Features.policy("screen")
        if (!Prefs.moduleOn(Prefs.Module.SCREEN, true) || ScreenState.hostingPeer != null || pol == com.unicosystem.app.feature.remote.Policy.NEVER) {
            link.send(Msg.SCREEN_DENY)
            return
        }
        val auto = AlwaysAccept.on
        pending = Request(link, fps.coerceIn(15, 120), short.coerceIn(480, 2160), mbps.coerceIn(2, 60), control, auto)
        Diag.log("screen", "request from ${link.peerName}" + if (auto) " (always accept)" else "")
        if (auto) AlwaysAccept.autoStart(app) else promptUser()
    }

    private fun promptUser() {
        val i = Intent(app, ScreenGrantActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(app, 7, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notif.builder(app, Notif.CH_ALERT)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Screen share request")
            .setContentText("${pending?.link?.peerName ?: "A device"} wants to see your screen")
            .setContentIntent(pi)
            .setFullScreenIntent(pi, true)
            .setAutoCancel(true)
            .setCategory("call")
            .build()
        Notif.notify(app, Notif.ID_ALERT_BASE + 1, n)
        Ui.post {
            try { app.startActivity(i) } catch (_: Throwable) {
                if (Priv.isReady) Priv.execAsync("am start -n ${app.packageName}/${ScreenGrantActivity::class.java.name}")
            }
        }
    }

    fun deny() {
        pending?.link?.send(Msg.SCREEN_DENY)
        pending = null
        Notif.cancel(app, Notif.ID_ALERT_BASE + 1)
    }

    /** Called once the user granted the system screen-capture permission. */
    fun approve(resultCode: Int, data: Intent) {
        val p = pending ?: return
        pending = null
        Notif.cancel(app, Notif.ID_ALERT_BASE + 1)
        controlAllowed = p.control && Prefs.bool("scr_allow_control", true)
        if (p.auto) AlwaysAccept.notifyStarted(app, p.link.peerName, controlAllowed)
        val i = Intent(app, ScreenCaptureService::class.java)
            .setAction(ScreenCaptureService.ACTION_START)
            .putExtra(ScreenCaptureService.EXTRA_CODE, resultCode)
            .putExtra(ScreenCaptureService.EXTRA_DATA, data)
            .putExtra(ScreenCaptureService.EXTRA_PEER, p.link.peerId)
            .putExtra(ScreenCaptureService.EXTRA_FPS, p.fps)
            .putExtra(ScreenCaptureService.EXTRA_SHORT, p.shortSide)
            .putExtra(ScreenCaptureService.EXTRA_MBPS, p.mbps)
        app.startForegroundService(i)
    }
}
