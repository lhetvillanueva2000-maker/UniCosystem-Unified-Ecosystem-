package com.unicosystem.app.core.net

import android.util.Base64
import com.unicosystem.app.core.crypto.Crypto
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * One-time pairing codes.
 *
 * A device only accepts a new device while it is showing a code ("Add a device"): a 7-character
 * code with capitals, small letters, numbers and symbols, plus a QR code that carries a much longer
 * secret. Both stop working after [TTL_MS] (3 minutes), after one successful pairing, or after
 * [MAX_TRIES] wrong tries. With no code on screen every pairing attempt is refused without even
 * asking, so nobody on the same Wi-Fi or in Bluetooth range can pair with (or control) your device.
 *
 * Proof: the joining device never sends the code. Both sides stretch it with PBKDF2 (salted with
 * the host's id) and prove they know it with an HMAC over the encrypted session's handshake
 * transcript, the joiner first. A device in the middle has different transcripts on each side, so
 * a proof can't be passed on, and the stretching makes guessing a code offline far too slow for
 * a 3-minute code.
 */
object PairCodes {
    const val TTL_MS = 180_000L
    const val MAX_TRIES = 5
    const val CODE_LEN = 7
    const val KIND_CODE = 1
    const val KIND_QR = 2
    /** How long a joining device keeps looking for the device that shows the code. */
    const val JOIN_SEARCH_MS = 60_000L

    // No 0/O, 1/l/I: they are too easy to mix up when typing a code you read off another screen.
    private const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"
    private const val LOWER = "abcdefghijkmnopqrstuvwxyz"
    private const val DIGITS = "23456789"
    private const val SYMBOLS = "#$%&*+=?@!"
    const val ALPHABET = UPPER + LOWER + DIGITS + SYMBOLS
    private const val ITERATIONS = 40_000
    private const val QR_PREFIX = "UNIPAIR2"

    private val rng = SecureRandom()

    // ---- the code itself ---------------------------------------------------------------------

    /** A fresh code: always at least one capital, one small letter, one number and one symbol. */
    fun newCode(r: SecureRandom = rng): String {
        val c = ArrayList<Char>()
        c.add(UPPER[r.nextInt(UPPER.length)])
        c.add(LOWER[r.nextInt(LOWER.length)])
        c.add(DIGITS[r.nextInt(DIGITS.length)])
        c.add(SYMBOLS[r.nextInt(SYMBOLS.length)])
        while (c.size < CODE_LEN) c.add(ALPHABET[r.nextInt(ALPHABET.length)])
        for (i in c.size - 1 downTo 1) { val j = r.nextInt(i + 1); val t = c[i]; c[i] = c[j]; c[j] = t }
        return c.joinToString("")
    }

    fun looksLikeCode(s: String): Boolean = s.length == CODE_LEN && s.all { it in ALPHABET }

    /** The code stretched into a key, salted with the id of the device that shows it. */
    fun key(secret: String, hostId: String): ByteArray {
        val spec = PBEKeySpec(secret.toCharArray(), ("uni-pair-2|" + hostId).toByteArray(), ITERATIONS, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    fun joinerProof(key: ByteArray, transcript: ByteArray): ByteArray = Crypto.hmac(key, "J".toByteArray(), transcript)
    fun hostProof(key: ByteArray, transcript: ByteArray): ByteArray = Crypto.hmac(key, "H".toByteArray(), transcript)

    // ---- this device shows a code (host) -----------------------------------------------------

    class Window(val code: String, val token: String, val until: Long) {
        @Volatile var tries = 0
        @Volatile var lastFailFrom = ""
        val keys = HashMap<Int, ByteArray>()
        val remainingMs: Long get() = (until - System.currentTimeMillis()).coerceAtLeast(0)
    }

    @Volatile var window: Window? = null
        private set
    /** Why the last window closed ("" while one is open): "expired", "paired", "tries", "closed". */
    @Volatile var closedBecause = ""
        private set

    var onChange: (() -> Unit)? = null

    val isOpen: Boolean get() = window?.let { System.currentTimeMillis() < it.until } == true

    fun open(): Window {
        val tok = Base64.encodeToString(Crypto.random(18), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val w = Window(newCode(), tok, System.currentTimeMillis() + TTL_MS)
        window = w
        closedBecause = ""
        onChange?.invoke()
        return w
    }

    fun close(why: String = "closed") {
        if (window == null) return
        window = null
        closedBecause = why
        onChange?.invoke()
    }

    /** Called every second by the hub. */
    fun tick() {
        val w = window ?: return
        if (System.currentTimeMillis() >= w.until) close("expired")
    }

    /**
     * Host side: checks a joiner's proof. Returns the key on success (the window is then used up by
     * [hostPaired]), or null. Every wrong proof counts as a try.
     */
    @Synchronized
    fun hostVerify(myId: String, kind: Int, proof: ByteArray, transcript: ByteArray, from: String): ByteArray? {
        val w = window ?: return null
        if (System.currentTimeMillis() >= w.until) { close("expired"); return null }
        if (w.tries >= MAX_TRIES) return null
        val secret = when (kind) { KIND_CODE -> w.code; KIND_QR -> w.token; else -> null }
        if (secret != null) {
            val k = w.keys.getOrPut(kind) { key(secret, myId) }
            if (Crypto.equalsConstTime(joinerProof(k, transcript), proof)) return k
        }
        w.tries++
        w.lastFailFrom = from
        if (w.tries >= MAX_TRIES) close("tries") else onChange?.invoke()
        return null
    }

    fun hostPaired() = close("paired")

    // ---- this device types / scans a code (joiner) -------------------------------------------

    class Join(val secret: String, val kind: Int, val qr: Qr?, val until: Long) {
        val keys = HashMap<String, ByteArray>()
        /** Devices that said "wrong code". */
        val denied: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
        @Volatile var tried = 0
    }

    @Volatile var join: Join? = null
        private set

    val joining: Boolean get() = join?.let { System.currentTimeMillis() < it.until } == true

    fun startJoin(secret: String, kind: Int, qr: Qr? = null): Join {
        val j = Join(secret, kind, qr, System.currentTimeMillis() + JOIN_SEARCH_MS)
        join = j
        return j
    }

    fun stopJoin() { join = null }

    /** Joiner side: the key and proof for [hostId], or null when not joining (or not that device). */
    @Synchronized
    fun joinFor(hostId: String, transcript: ByteArray): Pair<Int, ByteArray>? {
        val j = join ?: return null
        if (System.currentTimeMillis() >= j.until) { join = null; return null }
        if (j.qr != null && j.qr.id != hostId) return null
        if (hostId in j.denied) return null
        val k = j.keys.getOrPut(hostId) { key(j.secret, hostId) }
        j.tried++
        return j.kind to joinerProof(k, transcript)
    }

    fun joinKey(hostId: String): ByteArray? = join?.keys?.get(hostId)

    // ---- QR ----------------------------------------------------------------------------------

    class Qr(val id: String, val name: String, val token: String, val ips: List<String>, val port: Int)

    fun qrText(w: Window, myId: String, myName: String, port: Int): String {
        val name = myName.replace('|', ' ').take(40)
        return listOf(QR_PREFIX, myId, name, w.token, localIps().joinToString(","), port.toString()).joinToString("|")
    }

    fun parseQr(s: String): Qr? {
        val p = s.trim().split("|")
        if (p.size < 6 || p[0] != QR_PREFIX || p[1].isEmpty() || p[3].length < 16) return null
        val ips = p[4].split(",").map { it.trim() }.filter { it.isNotEmpty() && it.length <= 45 }
        return Qr(p[1], p[2], p[3], ips, p[5].toIntOrNull() ?: Hub.PORT)
    }

    fun localIps(): List<String> {
        val out = ArrayList<String>()
        try {
            val ifs = NetworkInterface.getNetworkInterfaces()
            while (ifs != null && ifs.hasMoreElements()) {
                val ni = ifs.nextElement()
                if (!ni.isUp || ni.isLoopback) continue
                for (a in ni.inetAddresses) if (a is Inet4Address && !a.isLoopbackAddress) a.hostAddress?.let { out.add(it) }
            }
        } catch (_: Throwable) {}
        return out.take(4)
    }
}
