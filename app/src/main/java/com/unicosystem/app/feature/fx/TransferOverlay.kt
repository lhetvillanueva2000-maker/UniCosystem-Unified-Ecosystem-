package com.unicosystem.app.feature.fx

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.dpi
import com.unicosystem.app.core.formatBytes
import com.unicosystem.app.feature.files.FileTransfer
import com.unicosystem.app.feature.files.TransferState
import com.unicosystem.app.feature.island.IslandController
import com.unicosystem.app.ui.kit.GlassButton
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min

/**
 * Shows file transfers: a progress card on the island for every transfer, and for incoming files
 * the full-screen transfer ring (blurred background, ring in the middle, sparkles).
 */
object TransferOverlay {
    /** Incoming files of the current "batch", by transfer id. */
    private val batch = LinkedHashMap<Long, TransferState>()
    private var batchPeer = ""
    @Volatile var activity: TransferRingActivity? = null
    private var lastIsland = 0L
    /** The user closed the ring for this batch: keep it closed (the island still shows progress). */
    @Volatile var hidden = false
    /** Set by ShareActivity while it shows its own ring for outgoing files. */
    @Volatile var senderRingActive = false

    fun onTransfer(ctx: Context, t: TransferState) {
        island(t)
        if (t.outgoing || t.purpose != FileTransfer.PURPOSE_SAVE || !Prefs.transferRing) return
        // a new file after the last batch ended starts a new batch
        if (t.id !in batch && batch.isNotEmpty() && batch.values.all { it.finished }) { batch.clear(); hidden = false }
        if (batch.isEmpty()) batchPeer = t.peerName
        batch[t.id] = t
        val a = activity
        if (a != null) { a.update(); return }
        if (batch.values.all { it.finished }) { batch.clear(); hidden = false; return }
        if (!hidden && !t.finished && (Perms.canOverlay(ctx) || com.unicosystem.app.App.inForeground)) {
            try {
                ctx.startActivity(Intent(ctx, TransferRingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            } catch (_: Throwable) {}
        }
    }

    private fun island(t: TransferState) {
        val now = System.currentTimeMillis()
        if (!t.finished && now - lastIsland < 300) return
        lastIsland = now
        val f = when { t.failed -> -1f; t.finished -> 1f; t.size > 0 -> t.done.toFloat() / t.size; else -> 0f }
        val title = if (t.outgoing) "To ${t.peerName}" else "From ${t.peerName}"
        val sub = if (t.failed) "Failed" else if (t.finished) "Done · ${t.name}" else "${t.name} · ${(f * 100).toInt()}%"
        IslandController.progress("t${t.id}", title, sub, f)
    }

    class Sum(val files: Int, val done: Long, val total: Long, val finished: Boolean, val failed: Boolean, val peer: String, val first: TransferState?)

    fun sum(): Sum {
        val v = batch.values.toList()
        val total = v.sumOf { it.size.coerceAtLeast(1L) }
        return Sum(v.size, v.sumOf { it.done }, total, v.isNotEmpty() && v.all { it.finished }, v.any { it.failed }, batchPeer, v.firstOrNull())
    }

    fun clearBatch() { batch.clear(); hidden = false }
}

/** The receiving side of the ring: see-through activity with a blurred background. */
class TransferRingActivity : Activity() {
    private lateinit var ring: RingFxView
    private lateinit var actions: LinearLayout
    private lateinit var preview: ReceivedPreviewView
    private var ended = false
    @Volatile private var thumb: android.graphics.Bitmap? = null
    @Volatile private var blurred: android.graphics.Bitmap? = null
    @Volatile private var thumbDone = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.setDecorFitsSystemWindows(false)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        if (Build.VERSION.SDK_INT >= 31) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.attributes = window.attributes.also { it.blurBehindRadius = 1 }
        }
        val root = FrameLayout(this)
        ring = RingFxView(this)
        ring.onBlur = { k -> blur(k) }
        ring.onFinished = { if (!isFinishing) finish() }
        root.addView(ring, FrameLayout.LayoutParams(-1, -1))
        actions = LinearLayout(this).apply { gravity = Gravity.CENTER; visibility = View.GONE }
        val lp = FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        lp.bottomMargin = 64.dpi
        root.addView(actions, lp)
        preview = ReceivedPreviewView(this)
        preview.onBlur = { k -> blur(k) }
        root.addView(preview, FrameLayout.LayoutParams(-1, -1))
        // tap anywhere to hide; the transfer goes on and the island keeps showing it
        root.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_UP) { if (!ended) TransferOverlay.hidden = true; finish() }; true }
        setContentView(root)
        TransferOverlay.activity = this
        ring.post { ring.startProgress(); update() }
    }

    private var lastBlur = -1
    private fun blur(k: Float) {
        if (Build.VERSION.SDK_INT < 31) return
        val px = (k * 36f.dp).toInt()
        if (kotlin.math.abs(px - lastBlur) < 3 && px != 0) return
        lastBlur = px
        try { window.attributes = window.attributes.also { it.blurBehindRadius = px.coerceAtLeast(1) } } catch (_: Throwable) {}
    }

    fun update() {
        Ui.post {
            if (isFinishing || ended) return@post
            val s = TransferOverlay.sum()
            ring.title = "From ${s.peer}"
            ring.subtitle = if (s.files == 1) "${s.first?.name ?: ""} · ${formatBytes(s.total)}" else "${s.files} files · ${formatBytes(s.total)}"
            ring.setProgress(if (s.total > 0) s.done.toFloat() / s.total else 0f)
            if (s.finished) {
                ended = true
                val first = s.first
                ring.finish(!s.failed, if (s.failed) "Couldn't finish" else if (s.files == 1) "Saved to Downloads" else "${s.files} files saved")
                val open = if (!s.failed && first != null && s.files == 1) FileTransfer.openIntent(first) else null
                if (open != null && first != null && Prefs.receivedPreview) {
                    startPreview(first, open, s.peer, s.total)
                } else if (!s.failed && first != null && s.files == 1) {
                    if (open != null) {
                        actions.removeAllViews()
                        actions.addView(GlassButton(this, "Open", primary = true) { try { startActivity(open) } catch (_: Throwable) {}; finish() }, LinearLayout.LayoutParams(140.dpi, -2))
                        actions.visibility = View.VISIBLE
                        actions.alpha = 0f; actions.animate().alpha(1f).setDuration(250).start()
                        ring.onFinished = null
                        Ui.postDelayed(4000) { if (!isFinishing) finish() }
                    }
                }
                TransferOverlay.clearBatch()
            }
        }
    }

    /** The finished ring turns into a card holding the file (see [ReceivedPreviewView]). */
    private fun startPreview(t: TransferState, open: Intent, peer: String, size: Long) {
        val uri = t.resultUri ?: return
        val mime = Thumbs.mimeOf(t.name, t.mime)
        ring.keepBackdrop = true
        ring.onFinished = null
        val dm = resources.displayMetrics
        val maxPx = min(1080, max(dm.widthPixels, dm.heightPixels))
        thread(name = "uni-thumb", isDaemon = true) {
            val b = if (mime.startsWith("image/") || mime.startsWith("video/")) Thumbs.load(this, uri, mime, maxPx) else null
            blurred = b?.let { Thumbs.blurredCopy(it) }
            thumb = b
            thumbDone = true
        }
        preview.onOpen = { try { startActivity(open) } catch (_: Throwable) {}; finish() }
        preview.onDone = { if (!isFinishing) finish() }
        val sub = "From $peer · ${formatBytes(size)}"
        ring.handOff = { x, y, r ->
            // give a large picture a moment to load, then go (with a file-type card if it isn't there)
            var waited = 0
            fun go() {
                if (isFinishing) return
                if (!thumbDone && waited < 700) { waited += 100; Ui.postDelayed(100) { go() }; return }
                ring.onBlur = null   // the preview owns the blur from here
                preview.play(thumb, blurred, t.name, sub, x, y, r)
            }
            Ui.post { go() }   // not from inside the ring's draw pass
        }
    }

    override fun onDestroy() {
        if (TransferOverlay.activity === this) TransferOverlay.activity = null
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(0, android.R.anim.fade_out)
    }
}
