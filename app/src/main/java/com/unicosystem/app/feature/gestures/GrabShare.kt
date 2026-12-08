package com.unicosystem.app.feature.gestures

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.feature.files.AirDrop
import com.unicosystem.app.feature.files.FileTransfer
import com.unicosystem.app.feature.files.PickedFile
import com.unicosystem.app.feature.files.Shared
import com.unicosystem.app.feature.island.CardKind
import com.unicosystem.app.feature.island.CardPriority
import com.unicosystem.app.feature.island.IslandCard
import com.unicosystem.app.feature.island.IslandController
import com.unicosystem.app.feature.media.NowPlaying
import com.unicosystem.app.service.UniAccessibilityService
import java.io.File

/**
 * The grab gesture when you didn't share anything first (open hand, then close it, anywhere):
 *  - music or a video playing (Spotify, YouTube…) → its link, which opens the same song or video on
 *    the device that catches it;
 *  - nothing playing → a screenshot of what's on screen.
 * It's held for a minute like any grab: catch it on your other device (closed hand, then open), or
 * tap the island to send it to the device you used last.
 */
object GrabShare {
    private sealed class Held(val id: String, val summary: String) {
        class Link(id: String, summary: String, val url: String, val pkg: String) : Held(id, summary)
        class Shot(id: String, summary: String, val file: File) : Held(id, summary)
    }

    @Volatile private var held: Held? = null
    private val expire = Runnable { release("Grab expired") }

    fun grab(ctx: Context) {
        val app = ctx.applicationContext
        com.unicosystem.app.feature.shortcuts.WidgetItems.bump("a:grab")
        if (Hub.peers().isEmpty()) { IslandController.eco("Nothing to send to", "No other device is linked"); return }
        val t = NowPlaying.current(app)
        if (t != null) {
            IslandController.eco("Grabbing ${t.title.take(40)}", t.artist.take(40))
            Thread({
                val l = NowPlaying.link(t)
                val summary = "${t.title}" + (if (t.artist.isNotBlank()) " · ${t.artist}" else "")
                Ui.post { hold(app, Held.Link(newId(), summary.take(120), l.url, t.pkg)) }
            }, "uni-grab").also { it.isDaemon = true }.start()
            return
        }
        val svc = UniAccessibilityService.instance
        if (svc == null) {
            IslandController.eco("Can't take a screenshot", "Turn on UniCosystem in Settings → Accessibility")
            return
        }
        svc.takeShot { bmp ->
            if (bmp == null) { IslandController.eco("Screenshot failed", "Try again"); return@takeShot }
            Thread({
                val f = save(app, bmp)
                bmp.recycle()
                Ui.post {
                    if (f == null) IslandController.eco("Screenshot failed", "Not enough space?")
                    else hold(app, Held.Shot(newId(), "Screenshot", f))
                }
            }, "uni-grab-shot").also { it.isDaemon = true }.start()
        }
    }

    private fun newId() = java.util.UUID.randomUUID().toString()

    private fun save(ctx: Context, bmp: Bitmap): File? = try {
        val dir = File(ctx.cacheDir, "grab").apply { mkdirs() }
        dir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 3600_000L) it.delete() }
        val name = "Screenshot_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date()) + ".png"
        File(dir, name).also { f -> f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    } catch (t: Throwable) { Diag.err("grab", "save screenshot", t); null }

    private val holder = object : AirDrop.Holder {
        override val dropId: String get() = held?.id ?: ""
        override fun onPull(link: PeerLink) { Ui.post { sendTo(link, caught = true) } }
    }

    private fun hold(ctx: Context, h: Held) {
        release(null)
        held = h
        AirDrop.holder = holder
        AirDrop.offer(h.id, h.summary, 1)
        Ui.main.removeCallbacks(expire)
        Ui.main.postDelayed(expire, AirDrop.HOLD_MS)
        // the device you used most recently (pairings remember when each was last seen)
        val target = com.unicosystem.app.core.net.Pairing.list().firstNotNullOfOrNull { Hub.link(it.id) } ?: Hub.peers().firstOrNull()
        val now = System.currentTimeMillis()
        IslandController.post(IslandCard("grab", CardKind.ECO, CardPriority.ECO + 6, "Holding: ${h.summary.take(50)}",
            "Catch it on your other device" + (target?.let { ", or tap to send to ${it.peerName}" } ?: ""),
            startedAt = now, expiresAt = now + AirDrop.HOLD_MS, onTap = { target?.let { sendTo(it, caught = false) } }))
        Diag.log("grab", "holding ${if (h is Held.Link) "link" else "screenshot"}")
    }

    private fun sendTo(link: PeerLink, caught: Boolean) {
        val h = held ?: return
        held = null
        Ui.main.removeCallbacks(expire)
        if (AirDrop.holder === holder) AirDrop.holder = null
        if (caught) AirDrop.taken(h.id, link) else AirDrop.cancel(h.id)
        IslandController.removeCard("grab")
        when (h) {
            is Held.Link -> Shared.send(link, h.url, h.pkg) { msg -> IslandController.eco(link.peerName, msg) }
            is Held.Shot -> {
                FileTransfer.send(listOf(PickedFile(Uri.fromFile(h.file), h.file.name, h.file.length(), "image/png")), link)
                IslandController.eco("Screenshot sent", "to ${link.peerName}")
            }
        }
    }

    private fun release(msg: String?) {
        val h = held ?: return
        held = null
        Ui.main.removeCallbacks(expire)
        AirDrop.cancel(h.id)
        if (AirDrop.holder === holder) AirDrop.holder = null
        IslandController.removeCard("grab")
        if (msg != null) IslandController.eco(msg, h.summary.take(50))
    }
}
