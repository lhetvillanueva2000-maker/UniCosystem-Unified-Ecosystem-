package com.unicosystem.app.core.net

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.shizuku.Priv
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

data class Discovered(val id: String, val name: String, val ip: String, val port: Int, val lastSeen: Long)

data class PendingPair(val link: PeerLink, val code: String, val incoming: Boolean)

/**
 * The ecosystem hub: owns the listening socket, discovery beacons, every live link and the
 * message routing table. Features register a handler per message type with [on].
 */
object Hub : LinkCallbacks {
    const val PORT = 47820
    const val BEACON_PORT = 47821

    interface Listener {
        fun onPeersChanged() {}
        fun onPairPrompt(p: PendingPair) {}
        fun onPairFinished(name: String, ok: Boolean) {}
    }

    private lateinit var app: Context
    @Volatile var running = false
        private set

    val discovered = ConcurrentHashMap<String, Discovered>()
    val links = ConcurrentHashMap<String, PeerLink>()
    private val pending = CopyOnWriteArrayList<PeerLink>()
    private val connecting = ConcurrentHashMap.newKeySet<String>()
    /** Several features may listen to the same message type (e.g. host and viewer both handle screen
     *  messages), so every type keeps a list of handlers and all of them are called. */
    private val handlers = ConcurrentHashMap<Int, CopyOnWriteArrayList<(PeerLink, ByteArray) -> Unit>>()
    val listeners = CopyOnWriteArrayList<Listener>()
    @Volatile var pendingPair: PendingPair? = null
        private set

    private var server: ServerSocket? = null
    private var beaconRx: DatagramSocket? = null
    private var scheduler: ScheduledExecutorService? = null
    private var mcLock: WifiManager.MulticastLock? = null
    private var tick = 0
    private val firstSeen = ConcurrentHashMap<String, Long>()

    fun on(type: Int, handler: (PeerLink, ByteArray) -> Unit) {
        handlers.getOrPut(type) { CopyOnWriteArrayList() }.add(handler)
    }

    fun off(type: Int, handler: (PeerLink, ByteArray) -> Unit) { handlers[type]?.remove(handler) }

    fun peers(): List<PeerLink> = links.values.filter { it.established }.sortedBy { it.peerName }

    fun link(id: String): PeerLink? = links[id]?.takeIf { it.established && !it.isClosed }

    fun broadcast(type: Int, body: ByteArray) { for (l in peers()) l.send(type, body) }

    // ---- lifecycle ------------------------------------------------------------------------

    @Synchronized
    fun start(ctx: Context) {
        if (running) return
        app = ctx.applicationContext
        running = true
        try {
            val wm = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
            mcLock = wm.createMulticastLock("uni-beacon").also { it.setReferenceCounted(false); it.acquire() }
        } catch (t: Throwable) { Diag.err("hub", "multicast lock", t) }
        startServer()
        startBeaconRx()
        scheduler = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "uni-hub").also { it.isDaemon = true } }
        scheduler!!.scheduleWithFixedDelay({ try { onTick() } catch (t: Throwable) { Diag.err("hub", "tick", t) } }, 500, 1000, TimeUnit.MILLISECONDS)
        Diag.log("hub", "started as ${Prefs.deviceName} on port $PORT")
    }

    @Synchronized
    fun stop() {
        if (!running) return
        running = false
        try { server?.close() } catch (_: Throwable) {}
        try { beaconRx?.close() } catch (_: Throwable) {}
        scheduler?.shutdownNow()
        try { mcLock?.release() } catch (_: Throwable) {}
        for (l in links.values) l.close()
        for (l in pending) l.close()
        links.clear(); pending.clear(); discovered.clear()
        notifyPeers()
        Diag.log("hub", "stopped")
    }

    // ---- server / client ------------------------------------------------------------------

    private fun startServer() {
        Thread({
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                try { ss.receiveBufferSize = PeerLink.SOCKET_BUFFER } catch (_: Throwable) {}
                ss.bind(InetSocketAddress(PORT))
                server = ss
                while (running) {
                    val s = ss.accept()
                    val l = PeerLink(s, false, this)
                    pending.add(l)
                    l.start()
                }
            } catch (t: Throwable) {
                if (running) Diag.err("hub", "server stopped", t)
            }
        }, "uni-accept").also { it.isDaemon = true }.start()
    }

    fun connect(ip: String, port: Int = PORT, keyId: String = ip) {
        if (!running) return
        if (!connecting.add(keyId)) return
        Thread({
            try {
                val s = Socket()
                try { s.sendBufferSize = PeerLink.SOCKET_BUFFER; s.receiveBufferSize = PeerLink.SOCKET_BUFFER } catch (_: Throwable) {}
                s.connect(InetSocketAddress(ip, port), 4000)
                val l = PeerLink(s, true, this)
                pending.add(l)
                l.start()
            } catch (t: Throwable) {
                Diag.log("hub", "connect $ip failed: ${t.message}")
            } finally {
                Ui.postDelayed(2500) { connecting.remove(keyId) }
            }
        }, "uni-connect").also { it.isDaemon = true }.start()
    }

    fun disconnect(id: String) {
        links[id]?.close()
    }

    // ---- discovery beacons ----------------------------------------------------------------

    private fun startBeaconRx() {
        Thread({
            try {
                val sock = DatagramSocket(null)
                sock.reuseAddress = true
                sock.broadcast = true
                sock.bind(InetSocketAddress(BEACON_PORT))
                beaconRx = sock
                val buf = ByteArray(512)
                while (running) {
                    val p = DatagramPacket(buf, buf.size)
                    sock.receive(p)
                    parseBeacon(String(p.data, 0, p.length, Charsets.UTF_8), p.address.hostAddress ?: continue)
                }
            } catch (t: Throwable) {
                if (running) Diag.err("hub", "beacon rx stopped", t)
            }
        }, "uni-beacon-rx").also { it.isDaemon = true }.start()
    }

    private fun parseBeacon(msg: String, ip: String) {
        val p = msg.split("|")
        if (p.size < 4 || p[0] != "UNI1") return
        val id = p[1]
        if (id == Prefs.deviceId) return
        val port = p[3].toIntOrNull() ?: return
        val isNew = !discovered.containsKey(id)
        discovered[id] = Discovered(id, p[2], ip, port, System.currentTimeMillis())
        if (isNew) {
            firstSeen[id] = System.currentTimeMillis()
            Pairing.touch(id, p[2], ip)
            notifyPeers()
        }
    }

    private fun sendBeacon() {
        val msg = "UNI1|${Prefs.deviceId}|${Prefs.deviceName.replace('|', ' ')}|$PORT".toByteArray(Charsets.UTF_8)
        val targets = HashSet<InetAddress>()
        try {
            targets.add(InetAddress.getByName("255.255.255.255"))
            val ifs = NetworkInterface.getNetworkInterfaces()
            while (ifs != null && ifs.hasMoreElements()) {
                val ni = ifs.nextElement()
                if (!ni.isUp || ni.isLoopback) continue
                for (ia in ni.interfaceAddresses) ia.broadcast?.let { targets.add(it) }
            }
        } catch (_: Throwable) {}
        val sock = beaconRx ?: return
        for (t in targets) {
            try { sock.send(DatagramPacket(msg, msg.size, t, BEACON_PORT)) } catch (_: Throwable) {}
        }
    }

    // ---- periodic work ------------------------------------------------------------------

    private fun onTick() {
        tick++
        val now = System.currentTimeMillis()
        if (tick % 2 == 0) sendBeacon()

        var changed = false
        val it = discovered.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (now - e.value.lastSeen > 12_000) { it.remove(); changed = true }
        }
        if (changed) notifyPeers()

        if (tick % 3 == 0 && Prefs.bool("autoConnect", true)) {
            for (d in discovered.values) {
                if (!Pairing.isPaired(d.id) || links.containsKey(d.id)) continue
                val iAmSmaller = Prefs.deviceId < d.id
                val waited = now - (firstSeen[d.id] ?: now)
                if (iAmSmaller || waited > 7000) connect(d.ip, d.port, d.id)
            }
        }
        if (tick % 15 == 0) broadcast(Msg.STATE, localInfo().encode())
    }

    fun localInfo(): PeerInfo {
        val ctx = app
        var level = -1
        var charging = false
        try {
            val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (i != null) {
                val l = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val s = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                if (l >= 0 && s > 0) level = l * 100 / s
                val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
            }
        } catch (_: Throwable) {}
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        val dm = ctx.resources.displayMetrics
        return PeerInfo(
            battery = level, charging = charging, screenOn = pm.isInteractive,
            shizuku = Priv.isReady, sdk = Build.VERSION.SDK_INT, model = Build.MODEL ?: "",
            width = dm.widthPixels, height = dm.heightPixels,
            canHostScreen = Prefs.moduleOn(Prefs.Module.SCREEN, true)
        )
    }

    fun pushState() { if (running) broadcast(Msg.STATE, localInfo().encode()) }

    fun notifyPeers() {
        Ui.post { for (l in listeners) l.onPeersChanged() }
    }

    // ---- LinkCallbacks --------------------------------------------------------------------

    override fun onEstablished(link: PeerLink) {
        pending.remove(link)
        val old = links[link.peerId]
        if (old != null && old !== link && !old.isClosed && old.established) {
            // Both sides dialled at once: keep the link started by the device with the smaller id.
            val newPreferred = (if (link.initiator) Prefs.deviceId else link.peerId) < (if (link.initiator) link.peerId else Prefs.deviceId)
            if (!newPreferred) { link.close(); return }
            old.close()
        }
        links[link.peerId] = link
        Pairing.touch(link.peerId, link.peerName, link.remoteIp)
        link.send(Msg.STATE, localInfo().encode())
        Diag.log("hub", "linked with ${link.peerName} (${link.remoteIp})")
        notifyPeers()
    }

    override fun onClosed(link: PeerLink, wasEstablished: Boolean) {
        pending.remove(link)
        if (links[link.peerId] === link) links.remove(link.peerId)
        if (pendingPair?.link === link) pendingPair = null
        notifyPeers()
    }

    override fun onMessage(link: PeerLink, type: Int, body: ByteArray) {
        if (type == Msg.STATE) {
            link.info = PeerInfo.decode(body)
            notifyPeers()
            return
        }
        val list = handlers[type] ?: return
        for (h in list) {
            try { h(link, body) } catch (t: Throwable) { Diag.err("hub", "handler 0x${Integer.toHexString(type)}", t) }
        }
    }

    override fun onPairPrompt(link: PeerLink, code: String, incoming: Boolean) {
        val p = PendingPair(link, code, incoming)
        pendingPair = p
        Ui.post { for (l in listeners) l.onPairPrompt(p) }
    }

    override fun onPairFinished(link: PeerLink, ok: Boolean) {
        if (pendingPair?.link === link) pendingPair = null
        val name = link.peerName
        Ui.post { for (l in listeners) l.onPairFinished(name, ok) }
    }
}
