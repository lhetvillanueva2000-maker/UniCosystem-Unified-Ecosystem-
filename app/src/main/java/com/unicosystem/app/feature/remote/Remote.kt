package com.unicosystem.app.feature.remote

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.Msg
import com.unicosystem.app.core.net.PacketReader
import com.unicosystem.app.core.net.PacketWriter
import com.unicosystem.app.core.net.PeerLink
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Remote command bus. Any paired device can ask this one to do something (CTL_REQ) and gets one
 * answer (CTL_RESP). Fire-and-forget notices travel as EVENT. Everything rides the existing
 * encrypted, authenticated PeerLink, so only devices that were paired (one-time 7-character code or QR) can
 * talk to it, and each feature still has its own ALLOW / ASK / NEVER policy on the receiving side.
 *
 * CTL_REQ : int id, str feature, str action, str json-args
 * CTL_RESP: int id, int code, str message, str json-data
 * EVENT   : str kind, str json
 */
object Remote {
    const val OK = 0
    const val DENIED = 1
    const val UNAVAILABLE = 2
    const val ERROR = 3
    const val TIMEOUT = 4

    class Result(val code: Int, val message: String, val data: JSONObject = JSONObject()) {
        val ok: Boolean get() = code == OK
    }

    /** Host-side handler: do [action] with [args] and call [reply] exactly once. */
    fun interface Handler2 { fun handle(ctx: Context, link: PeerLink, action: String, args: JSONObject, reply: (Result) -> Unit) }

    fun interface EventListener { fun onEvent(link: PeerLink, kind: String, data: JSONObject) }

    private lateinit var app: Context
    @Volatile private var started = false
    private val seq = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, (Result) -> Unit>()
    private val handlers = ConcurrentHashMap<String, Handler2>()
    val eventListeners = java.util.concurrent.CopyOnWriteArrayList<EventListener>()
    private val worker: Handler by lazy { Handler(HandlerThread("uni-remote").also { it.start() }.looper) }

    /** Remote capabilities (feature -> Support ordinal) per peer, from the last "caps" request. */
    val caps = ConcurrentHashMap<String, Map<String, Support>>()

    fun start(ctx: Context) {
        app = ctx.applicationContext
        if (started) return
        started = true
        Hub.on(Msg.CTL_REQ) { link, body -> onRequest(link, body) }
        Hub.on(Msg.CTL_RESP) { _, body -> onResponse(body) }
        Hub.on(Msg.EVENT) { link, body -> onEvent(link, body) }
        Hub.on(Msg.CAM_FRAME) { link, body -> RemoteCamera.onFrameMsg(link, body) }
        Hub.on(Msg.AUDIO_FRAME) { link, body -> Intercom.onFrame(link, body) }
        Hub.listeners.add(object : Hub.Listener {
            override fun onPeersChanged() {
                // drop sessions of devices that left
                val ids = Hub.peers().map { it.peerId }.toSet()
                caps.keys.retainAll(ids)
                RemoteCamera.hostLink?.let { if (it.peerId !in ids) RemoteCamera.hostStop(app) }
            }
        })
        Handlers.registerAll(app)
        com.unicosystem.app.feature.files.AirDrop.start(app)
        Diag.log("remote", "command bus ready (${handlers.size} features)")
    }

    fun register(feature: String, h: Handler2) { handlers[feature] = h }

    /** The command bus is up (UniCosystem's connection is running). */
    fun ready(): Boolean = ::app.isInitialized && handlers.isNotEmpty()

    // ---- requester side ------------------------------------------------------------------

    /** Asks [link] to run [feature]/[action]. [cb] runs on the main thread. */
    fun request(link: PeerLink, feature: String, action: String, args: JSONObject = JSONObject(), timeoutMs: Long = 15_000, cb: (Result) -> Unit = {}) {
        val id = seq.getAndIncrement()
        // the widget's Smart mode learns which actions you use on which device
        runCatching { com.unicosystem.app.feature.shortcuts.WidgetItems.bumpRemote(feature, action, link.peerId) }
        pending[id] = { r -> Ui.post { cb(r) } }
        try {
            link.send(Msg.CTL_REQ, PacketWriter().int(id).str(feature).str(action).str(args.toString()).build())
        } catch (t: Throwable) {
            pending.remove(id)?.invoke(Result(ERROR, "Couldn't reach ${link.peerName}"))
            return
        }
        worker.postDelayed({ pending.remove(id)?.invoke(Result(TIMEOUT, "${link.peerName} didn't answer")) }, timeoutMs)
    }

    /**
     * Runs [feature]/[action] on this device itself, as if another device had asked (shortcuts,
     * widgets and tiles use it for "This device" steps). It is you asking, so no consent prompt.
     */
    fun runLocal(feature: String, action: String, args: JSONObject = JSONObject(), cb: (Result) -> Unit = {}) {
        val h = handlers[feature]
        if (h == null) { Ui.post { cb(Result(UNAVAILABLE, "This device can't do that")) }; return }
        val self = selfLink()
        var answered = false
        val once: (Result) -> Unit = { r -> if (!answered) { answered = true; Ui.post { cb(r) } } }
        Ui.post {
            try { h.handle(app, self, action, args, once) } catch (t: Throwable) {
                Diag.err("remote", "local $feature/$action", t)
                once(Result(ERROR, t.message ?: "Failed"))
            }
        }
        worker.postDelayed({ once(Result(TIMEOUT, "It took too long")) }, 20_000)
    }

    /** A link to nobody: messages a handler sends "back" go nowhere. */
    private fun selfLink(): PeerLink {
        val w = object : com.unicosystem.app.core.net.Wire() {
            override val input = java.io.ByteArrayInputStream(ByteArray(0))
            override val output: java.io.OutputStream = object : java.io.OutputStream() { override fun write(b: Int) {} }
            override val address = "this device"
            override val bluetooth = false
            override fun close() {}
        }
        val l = PeerLink(w, false, object : com.unicosystem.app.core.net.LinkCallbacks {
            override fun onEstablished(link: PeerLink) {}
            override fun onClosed(link: PeerLink, wasEstablished: Boolean) {}
            override fun onMessage(link: PeerLink, type: Int, body: ByteArray) {}
            override fun onPairFinished(link: PeerLink, ok: Boolean) {}
        })
        l.peerId = Prefs.deviceId
        l.peerName = "a shortcut"
        l.close()
        return l
    }

    /** Shortcut: request + toast-friendly message. */
    fun requestSimple(link: PeerLink, feature: String, action: String, args: JSONObject = JSONObject(), say: (String) -> Unit) {
        request(link, feature, action, args) { r -> say(if (r.ok) r.message.ifEmpty { "Done" } else r.message) }
    }

    fun event(link: PeerLink, kind: String, data: JSONObject = JSONObject()) {
        try { link.send(Msg.EVENT, PacketWriter().str(kind).str(data.toString()).build()) } catch (_: Throwable) {}
    }

    fun broadcastEvent(kind: String, data: JSONObject = JSONObject()) {
        for (l in Hub.peers()) event(l, kind, data)
    }

    /** Loads what [link] supports (cached in [caps]). */
    fun loadCaps(link: PeerLink, done: () -> Unit = {}) {
        request(link, "caps", "get", timeoutMs = 6000) { r ->
            if (r.ok) {
                val m = HashMap<String, Support>()
                for (k in r.data.keys()) m[k] = Support.of(r.data.optInt(k, 3))
                caps[link.peerId] = m
            }
            done()
        }
    }

    // ---- host side -----------------------------------------------------------------------

    private fun onRequest(link: PeerLink, body: ByteArray) {
        val r = PacketReader(body)
        val id = r.int()
        val feature = r.str()
        val action = r.str()
        val args = try { JSONObject(r.str()) } catch (_: Throwable) { JSONObject() }
        val reply: (Result) -> Unit = { res ->
            try { link.send(Msg.CTL_RESP, PacketWriter().int(id).int(res.code).str(res.message).str(res.data.toString()).build()) } catch (_: Throwable) {}
        }
        if (feature == "caps") { reply(Result(OK, "", capsJson())); return }
        val f = Features.byId(feature)
        val h = handlers[feature]
        if (f == null || h == null) { reply(Result(UNAVAILABLE, "${Prefs.deviceName} doesn't know '$feature' (update UniCosystem there)")); return }
        if (!Prefs.moduleOn(Prefs.Module.REMOTE, true) || !Features.enabled(feature)) {
            reply(Result(UNAVAILABLE, "${f.title} is switched off on ${Prefs.deviceName}")); return
        }
        // stopping something, or a feature this peer was allowed a moment ago, never asks again
        val grantKey = link.peerId + "/" + feature
        val quiet = action in QUIET_ACTIONS || (grants[grantKey] ?: 0L) > System.currentTimeMillis()
        val pol = Features.policy(feature)
        when (if (quiet && pol != Policy.NEVER) Policy.ALLOW else pol) {
            Policy.NEVER -> reply(Result(DENIED, "${Prefs.deviceName} doesn't allow ${f.title}"))
            Policy.ALLOW -> run(h, link, action, args, reply)
            Policy.ASK -> ConsentActivity.ask(app, link, f, action) { allowed ->
                if (allowed) {
                    grants[grantKey] = System.currentTimeMillis() + GRANT_MS
                    run(h, link, action, args, reply)
                } else reply(Result(DENIED, "${Prefs.deviceName} said no"))
            }
        }
    }

    /** Actions that only stop / continue something that was already allowed. */
    private val QUIET_ACTIONS = setOf("stop", "keepalive", "end")
    /** "Allow" in the consent window covers the same device + feature for this long. */
    private const val GRANT_MS = 10 * 60_000L
    private val grants = ConcurrentHashMap<String, Long>()

    private fun run(h: Handler2, link: PeerLink, action: String, args: JSONObject, reply: (Result) -> Unit) {
        var answered = false
        val once: (Result) -> Unit = { res -> if (!answered) { answered = true; reply(res) } }
        Ui.post {
            try { h.handle(app, link, action, args, once) } catch (t: Throwable) {
                Diag.err("remote", "handler", t)
                once(Result(ERROR, t.message ?: "Failed"))
            }
        }
    }

    private fun capsJson(): JSONObject {
        val o = JSONObject()
        for (f in Features.all) {
            val s = if (!Features.enabled(f.id) || (f.remote && Features.policy(f.id) == Policy.NEVER)) Support.UNAVAILABLE
            else Features.status(app, f.id).support
            o.put(f.id, s.ordinal)
        }
        return o
    }

    private fun onResponse(body: ByteArray) {
        val r = PacketReader(body)
        val id = r.int()
        val code = r.int()
        val msg = r.str()
        val data = try { JSONObject(r.str()) } catch (_: Throwable) { JSONObject() }
        pending.remove(id)?.invoke(Result(code, msg, data))
    }

    private fun onEvent(link: PeerLink, body: ByteArray) {
        val r = PacketReader(body)
        val kind = r.str()
        val data = try { JSONObject(r.str()) } catch (_: Throwable) { JSONObject() }
        Ui.post {
            Handlers.onEvent(app, link, kind, data)
            for (l in eventListeners) try { l.onEvent(link, kind, data) } catch (_: Throwable) {}
        }
    }

    // ---- convenience used by pages ---------------------------------------------------------

    fun findDevice(ctx: Context, link: PeerLink, say: (String) -> Unit) {
        say("Ringing ${link.peerName}…")
        request(link, "find", "ring") { r -> say(if (r.ok) "${link.peerName} is ringing" else r.message) }
    }
}
