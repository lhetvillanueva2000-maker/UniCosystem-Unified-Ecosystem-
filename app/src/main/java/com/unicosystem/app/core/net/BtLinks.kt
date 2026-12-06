package com.unicosystem.app.core.net

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.crypto.Crypto
import com.unicosystem.app.core.toHex
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Links over Bluetooth, for when there is no shared Wi-Fi.
 *
 * Each device advertises a tiny Bluetooth Low Energy beacon (our service id, a short hash of its
 * device id, whether it is showing a pairing code, and the number of its listening channel) and
 * listens on an LE "L2CAP" channel, which behaves like a socket. Devices you paired with are found
 * by their hash and connected; the same encrypted handshake as over Wi-Fi runs on top.
 *
 * Bluetooth is much slower than Wi-Fi, so a Wi-Fi link always wins: when one comes up, the
 * Bluetooth link is dropped ([Hub.onEstablished]).
 */
@SuppressLint("MissingPermission")
object BtLinks {
    val SERVICE: UUID = UUID.fromString("7a3d2c10-5e4b-4f1a-9c62-2b8e1f0d4a51")
    private val PSERVICE = ParcelUuid(SERVICE)
    private const val VERSION: Byte = 1

    class Seen(val hash: String, val device: BluetoothDevice, val psm: Int, val pairOpen: Boolean, val at: Long, val rssi: Int)

    /** Devices whose beacon was heard recently, by id hash. */
    val seen = ConcurrentHashMap<String, Seen>()

    private lateinit var app: Context
    @Volatile var running = false
        private set
    @Volatile private var server: BluetoothServerSocket? = null
    @Volatile private var psm = 0
    private var advCb: AdvertiseCallback? = null
    private var advKey = ""
    private var scanCb: ScanCallback? = null
    private var scanFast = false
    private var lastStartTry = 0L
    private var tickN = 0
    private val connecting = ConcurrentHashMap<String, Long>()
    private val firstSeen = ConcurrentHashMap<String, Long>()
    @Volatile var lastError = ""
        private set
    /** Set while the Find page shows a "how close is it" meter: keeps a fast scan running. */
    @Volatile var proximityWanted = false

    var enabled: Boolean
        get() = Prefs.bool("bt_links", true)
        set(v) { Prefs.set("bt_links", v); if (!v) stop() else if (::app.isInitialized) start(app) }

    fun permissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    fun permitted(ctx: Context): Boolean = permissions().all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun adapter(): BluetoothAdapter? = try { app.getSystemService(BluetoothManager::class.java)?.adapter } catch (_: Throwable) { null }

    fun bluetoothOn(ctx: Context): Boolean = try { ctx.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true } catch (_: Throwable) { false }

    fun idHash(id: String): String = Crypto.sha256(("uni-bt|$id").toByteArray()).copyOf(6).toHex()

    // ---- lifecycle ---------------------------------------------------------------------------

    @Synchronized
    fun start(ctx: Context) {
        app = ctx.applicationContext
        if (running || !enabled) return
        lastStartTry = System.currentTimeMillis()
        if (!permitted(app)) { lastError = "Allow \"Nearby devices\" for Bluetooth links"; return }
        val ad = adapter()
        if (ad == null || !ad.isEnabled) { lastError = "Bluetooth is off"; return }
        running = true
        lastError = ""
        Thread({ serve(ad) }, "uni-bt-accept").also { it.isDaemon = true }.start()
        Diag.log("bt", "Bluetooth links on")
    }

    @Synchronized
    fun stop() {
        if (!running) return
        running = false
        try { server?.close() } catch (_: Throwable) {}
        server = null
        psm = 0
        stopAdvert()
        stopScan()
        seen.clear()
        Diag.log("bt", "Bluetooth links off")
    }

    private fun serve(ad: BluetoothAdapter) {
        try {
            val ss = ad.listenUsingInsecureL2capChannel()
            server = ss
            psm = ss.psm
            Ui.post { advertise(true) }
            while (running) {
                val s = ss.accept() ?: continue
                Hub.addLink(PeerLink(BtWire(s), false, Hub))
            }
        } catch (t: Throwable) {
            if (running) {
                lastError = "Bluetooth channel closed"
                Diag.log("bt", "accept stopped: ${t.message}")
                Ui.post { stop() }
            }
        }
    }

    // ---- beacon ------------------------------------------------------------------------------

    private fun payload(open: Boolean): ByteArray {
        val h = Crypto.sha256(("uni-bt|" + Prefs.deviceId).toByteArray())
        val b = ByteArray(10)
        b[0] = VERSION
        b[1] = (if (open) 1 else 0).toByte()
        b[2] = (psm shr 8).toByte(); b[3] = psm.toByte()
        System.arraycopy(h, 0, b, 4, 6)
        return b
    }

    private fun advertise(force: Boolean = false) {
        if (!running || psm == 0) return
        val open = PairCodes.isOpen
        val key = "$psm/$open"
        if (!force && key == advKey) return
        stopAdvert()
        val adv = adapter()?.bluetoothLeAdvertiser ?: return
        try {
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(if (open) AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY else AdvertiseSettings.ADVERTISE_MODE_LOW_POWER)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
                .setConnectable(true)
                .build()
            val data = AdvertiseData.Builder().setIncludeDeviceName(false).addServiceUuid(PSERVICE).build()
            val resp = AdvertiseData.Builder().setIncludeDeviceName(false).addServiceData(PSERVICE, payload(open)).build()
            val cb = object : AdvertiseCallback() {
                override fun onStartFailure(errorCode: Int) { lastError = "Bluetooth beacon failed ($errorCode)"; Diag.log("bt", "advertise failed $errorCode") }
            }
            adv.startAdvertising(settings, data, resp, cb)
            advCb = cb
            advKey = key
        } catch (t: Throwable) { Diag.err("bt", "advertise", t) }
    }

    private fun stopAdvert() {
        val cb = advCb ?: return
        advCb = null
        advKey = ""
        try { adapter()?.bluetoothLeAdvertiser?.stopAdvertising(cb) } catch (_: Throwable) {}
    }

    // ---- scanning ----------------------------------------------------------------------------

    private fun startScan(fast: Boolean) {
        if (scanCb != null && scanFast == fast) return
        stopScan()
        val sc = adapter()?.bluetoothLeScanner ?: return
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) { onResult(result) }
            override fun onBatchScanResults(results: MutableList<ScanResult>) { for (r in results) onResult(r) }
            override fun onScanFailed(errorCode: Int) { Diag.log("bt", "scan failed $errorCode"); scanCb = null }
        }
        try {
            val filter = ScanFilter.Builder().setServiceUuid(PSERVICE).build()
            val settings = ScanSettings.Builder()
                .setScanMode(if (fast) ScanSettings.SCAN_MODE_LOW_LATENCY else ScanSettings.SCAN_MODE_LOW_POWER)
                .build()
            sc.startScan(listOf(filter), settings, cb)
            scanCb = cb
            scanFast = fast
        } catch (t: Throwable) { Diag.err("bt", "scan", t) }
    }

    private fun stopScan() {
        val cb = scanCb ?: return
        scanCb = null
        try { adapter()?.bluetoothLeScanner?.stopScan(cb) } catch (_: Throwable) {}
    }

    private fun onResult(r: ScanResult) {
        val d = r.scanRecord?.getServiceData(PSERVICE) ?: return
        if (d.size < 10 || d[0] != VERSION) return
        val hash = d.copyOfRange(4, 10).toHex()
        if (hash == idHash(Prefs.deviceId)) return
        val p = ((d[2].toInt() and 0xFF) shl 8) or (d[3].toInt() and 0xFF)
        val isNew = !seen.containsKey(hash)
        seen[hash] = Seen(hash, r.device, p, (d[1].toInt() and 1) == 1, System.currentTimeMillis(), r.rssi)
        if (isNew) { firstSeen[hash] = System.currentTimeMillis(); Hub.notifyPeers() }
    }

    // ---- periodic work (called every second by the hub) --------------------------------------

    fun tick(now: Long) {
        if (!::app.isInitialized) return
        tickN++
        if (!enabled) { if (running) stop(); return }
        if (!running) {
            if (now - lastStartTry > 20_000) start(app)
            return
        }
        if (adapter()?.isEnabled != true) { lastError = "Bluetooth is off"; stop(); return }
        advertise()
        seen.entries.removeIf { now - it.value.at > 15_000 }

        val paired = Pairing.list()
        val byHash = paired.associateBy { idHash(it.id) }
        val wanted = PairCodes.joining || proximityWanted || paired.any { Hub.link(it.id) == null }
        if (wanted) startScan(PairCodes.joining || proximityWanted) else stopScan()
        if (tickN % 2 != 0) return

        for (s in seen.values) {
            if (s.psm <= 0) continue
            val dev = byHash[s.hash]
            if (dev != null) {
                if (Hub.links.containsKey(dev.id)) continue
                if (proximityWanted && Hub.link(dev.id) != null) continue
                // Wi-Fi first: only use Bluetooth when Wi-Fi hasn't linked for a while.
                val wifiSeen = Hub.discovered[dev.id]
                val waited = now - (firstSeen[s.hash] ?: now)
                if (wifiSeen != null && waited < 12_000) continue
                if (Prefs.deviceId < dev.id || waited > 7000) connect(s, dev.id)
            } else if (PairCodes.joining && s.pairOpen) {
                connect(s, "bt:" + s.hash)
            }
        }
    }

    private fun connect(s: Seen, key: String) {
        val now = System.currentTimeMillis()
        if (now - (connecting[key] ?: 0L) < 10_000) return
        connecting[key] = now
        Thread({
            try {
                stopScan() // connecting while scanning is slow and flaky on many phones
                val sock = s.device.createInsecureL2capChannel(s.psm)
                sock.connect()
                Hub.addLink(PeerLink(BtWire(sock), true, Hub))
            } catch (t: Throwable) {
                Diag.log("bt", "connect failed: ${t.message}")
            }
        }, "uni-bt-connect").also { it.isDaemon = true }.start()
    }
}
