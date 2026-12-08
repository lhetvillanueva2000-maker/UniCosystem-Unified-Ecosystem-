package com.unicosystem.app.feature.remote

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.unicosystem.app.core.Notif
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.net.PeerLink
import com.unicosystem.app.ui.OverlayActivity
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.body
import com.unicosystem.app.ui.kit.caption
import com.unicosystem.app.ui.kit.heading
import com.unicosystem.app.ui.kit.hbox
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * "Allow / Always / Deny" window shown when a feature's policy is ASK. Opens directly when the app
 * may draw over other apps, otherwise through a high-priority notification. Unanswered requests
 * are denied after 40 seconds.
 */
class ConsentActivity : OverlayActivity() {
    private class Ask(val peer: String, val feature: Feature, val action: String, val cb: (Boolean) -> Unit) {
        @Volatile var done = false
    }

    companion object {
        private val asks = ConcurrentHashMap<Int, Ask>()
        private val ids = AtomicInteger(1)
        private const val TIMEOUT_MS = 40_000L
        private const val NOTIF_BASE = 3300

        fun ask(ctx: Context, link: PeerLink, f: Feature, action: String, cb: (Boolean) -> Unit) {
            val id = ids.getAndIncrement()
            asks[id] = Ask(link.peerName, f, action, cb)
            val i = Intent(ctx, ConsentActivity::class.java).putExtra("id", id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            var shown = false
            if (Perms.canOverlay(ctx)) shown = try { ctx.startActivity(i); true } catch (_: Throwable) { false }
            val pi = PendingIntent.getActivity(ctx, NOTIF_BASE + id % 100, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = Notif.builder(ctx, Notif.CH_ALERT)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("${link.peerName} wants to use ${f.title}")
                .setContentText("Tap to allow or deny")
                .setContentIntent(pi).setAutoCancel(true)
                .setCategory(android.app.Notification.CATEGORY_CALL)
                .setTimeoutAfter(TIMEOUT_MS)
            if (!shown) n.setFullScreenIntent(pi, true)
            Notif.notify(ctx, NOTIF_BASE + id % 100, n.build())
            Ui.postDelayed(TIMEOUT_MS) { answer(ctx, id, false) }
        }

        private fun answer(ctx: Context, id: Int, ok: Boolean) {
            val a = asks.remove(id) ?: return
            if (a.done) return
            a.done = true
            Notif.cancel(ctx, NOTIF_BASE + id % 100)
            a.cb(ok)
        }

        fun describe(action: String, f: Feature): String = when (f.id) {
            "remote_camera" -> "see a live picture from this device's camera"
            "screen" -> "see this screen"
            "remote_screenshot" -> "take a screenshot of this screen"
            "intercom" -> "talk through this device's speaker"
            "apps" -> if (action == "launch") "open an app on this device" else "see the list of apps on this device"
            "open_link" -> "open a link or text on this device"
            "touchpad" -> "move a cursor and tap on this device"
            "remote_keyboard" -> "type on this device"
            else -> "use ${f.title} ($action)"
        }
    }

    private var id = 0

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        dismissOnScrim = false
        guardTaps()
        id = intent.getIntExtra("id", 0)
        val a = asks[id]
        if (a == null) { finish(); return }
        val head = hbox()
        head.add(IconView(this, a.feature.icon, Theme.TEXT, 24f, animated = true), right = 10)
        head.add(heading("Allow ${a.feature.title}?"), w = 0, weight = 1f)
        body.add(head, bottom = 8)
        body.add(body("${a.peer} wants to ${describe(a.action, a.feature)}."), bottom = 6)
        body.add(caption("Only your paired devices can ask. \"Allow\" covers this device and feature for 10 minutes. Change it any time in Tools."), bottom = 18)
        val row = hbox()
        row.add(GlassButton(this, "Deny") { answer(this, id, false); finish() }, w = 0, weight = 1f, right = 8)
        row.add(GlassButton(this, "Allow", primary = true) { answer(this, id, true); finish() }, w = 0, weight = 1f)
        body.add(row, bottom = 8)
        body.add(GlassButton(this, "Always allow (all my devices)") {
            Features.setPolicy(a.feature.id, Policy.ALLOW); answer(this, id, true); finish()
        })
        // close by itself when the request expires
        Ui.postDelayed(TIMEOUT_MS + 500) { if (!isFinishing) finish() }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        answer(this, id, false)
        @Suppress("DEPRECATION") super.onBackPressed()
    }
}
