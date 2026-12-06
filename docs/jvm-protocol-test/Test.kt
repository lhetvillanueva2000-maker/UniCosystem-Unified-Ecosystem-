import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.crypto.Crypto
import com.unicosystem.app.core.crypto.SecureChannel
import com.unicosystem.app.core.net.LinkCallbacks
import com.unicosystem.app.core.net.Pairing
import com.unicosystem.app.core.net.PeerLink
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

var failures = 0
fun check(name: String, ok: Boolean) { println((if (ok) "PASS " else "FAIL ") + name); if (!ok) failures++ }

class Cb(val me: String) : LinkCallbacks {
    @Volatile var established: PeerLink? = null
    val estLatch = CountDownLatch(1)
    @Volatile var code: String? = null
    @Volatile var prompts = 0
    val got = java.util.concurrent.LinkedBlockingQueue<Pair<Int, ByteArray>>()
    @Volatile var autoAccept = true
    override fun onEstablished(link: PeerLink) { established = link; estLatch.countDown() }
    override fun onClosed(link: PeerLink, wasEstablished: Boolean) {}
    override fun onMessage(link: PeerLink, type: Int, body: ByteArray) { got.put(type to body) }
    override fun onPairPrompt(link: PeerLink, code: String, incoming: Boolean) {
        this.code = code; prompts++
        if (autoAccept) Thread { Thread.sleep(150); link.answerPair(true) }.start()
    }
    override fun onPairFinished(link: PeerLink, ok: Boolean) {}
}

fun setDevice(id: String, name: String) { Prefs.idLocal.set(id); Prefs.nameLocal.set(name) }

fun connectPair(server: ServerSocket, aCb: Cb, bCb: Cb): Pair<PeerLink, PeerLink> {
    val bRef = AtomicReference<PeerLink>()
    val acceptT = Thread {
        setDevice("device-B", "Tablet")
        val s = server.accept()
        val l = PeerLink(s, false, bCb); bRef.set(l); l.start()
    }
    acceptT.start()
    setDevice("device-A", "Phone")
    val aLink = PeerLink(Socket("127.0.0.1", server.localPort), true, aCb)
    aLink.start()
    acceptT.join()
    return aLink to bRef.get()
}

fun main() {
    println("== Crypto unit checks")
    val k1 = ByteArray(32) { 1 }; val k2 = ByteArray(32) { 2 }
    val tx = SecureChannel(k1, k2); val rx = SecureChannel(k2, k1)
    val sealed = tx.seal("hello".toByteArray())
    check("AES-GCM round trip", String(rx.open(sealed)!!) == "hello")
    check("replay of the same frame is rejected", rx.open(sealed) == null)
    val tx2 = SecureChannel(k1, k2); val rx2 = SecureChannel(k2, k1)
    val s2 = tx2.seal("data".toByteArray()); s2[3] = (s2[3].toInt() xor 1).toByte()
    check("tampered frame is rejected", rx2.open(s2) == null)
    val kp1 = Crypto.newKeyPair(); val kp2 = Crypto.newKeyPair()
    val sh1 = Crypto.agree(kp1.private, kp2.public); val sh2 = Crypto.agree(kp2.private, kp1.public)
    check("ECDH both sides derive the same secret", sh1.contentEquals(sh2))
    check("HKDF deterministic", Crypto.hkdf(sh1, ByteArray(4), "x".toByteArray(), 64).contentEquals(Crypto.hkdf(sh2, ByteArray(4), "x".toByteArray(), 64)))

    println("== Phase 1: first-time pairing with numeric comparison")
    val server = ServerSocket(0)
    var aCb = Cb("A"); var bCb = Cb("B")
    var (aLink, bLink) = connectPair(server, aCb, bCb)
    check("both sides established", aCb.estLatch.await(8, TimeUnit.SECONDS) && bCb.estLatch.await(8, TimeUnit.SECONDS))
    check("both users were shown the SAME 6-digit code", aCb.code != null && aCb.code == bCb.code && aCb.code!!.length == 6)
    check("A sees B's identity", aLink.peerId == "device-B" && aLink.peerName == "Tablet")
    check("B sees A's identity", bLink.peerId == "device-A" && bLink.peerName == "Phone")
    check("pairing secrets stored and identical", Pairing.store["device-A"]!!["device-B"]!!.contentEquals(Pairing.store["device-B"]!!["device-A"]!!))

    println("== Phase 1b: encrypted data both ways (3 MB + small)")
    val big = ByteArray(3 * 1024 * 1024) { (it * 31).toByte() }
    aLink.send(0x77, big)
    val m = bCb.got.poll(10, TimeUnit.SECONDS)
    check("3 MB message arrives intact", m != null && m.first == 0x77 && m.second.contentEquals(big))
    bLink.send(0x78, "pong".toByteArray())
    val r = aCb.got.poll(5, TimeUnit.SECONDS)
    check("reply arrives", r != null && r.first == 0x78 && String(r.second) == "pong")
    check("droppable send works when queue empty", aLink.sendDroppable(0x79, byteArrayOf(1, 2, 3)))
    check("droppable arrives", bCb.got.poll(5, TimeUnit.SECONDS)?.first == 0x79)
    Thread.sleep(300)
    aLink.close(); bLink.close(); Thread.sleep(300)

    println("== Phase 2: reconnect uses the stored secret, no prompt")
    aCb = Cb("A"); bCb = Cb("B")
    val pair2 = connectPair(server, aCb, bCb); aLink = pair2.first; bLink = pair2.second
    check("re-established", aCb.estLatch.await(8, TimeUnit.SECONDS) && bCb.estLatch.await(8, TimeUnit.SECONDS))
    check("no pairing prompt this time", aCb.prompts == 0 && bCb.prompts == 0)
    aLink.send(0x70, "again".toByteArray())
    check("data flows after secret auth", String(bCb.got.poll(5, TimeUnit.SECONDS)?.second ?: ByteArray(0)) == "again")
    aLink.close(); bLink.close(); Thread.sleep(300)

    println("== Phase 3: B forgot A -> A must fall back to pairing")
    Pairing.store["device-B"]!!.remove("device-A")
    aCb = Cb("A"); bCb = Cb("B")
    val pair3 = connectPair(server, aCb, bCb); aLink = pair3.first; bLink = pair3.second
    check("re-paired after one side forgot", aCb.estLatch.await(10, TimeUnit.SECONDS) && bCb.estLatch.await(10, TimeUnit.SECONDS))
    check("prompt shown again on both sides with matching code", aCb.prompts == 1 && bCb.prompts == 1 && aCb.code == bCb.code)
    aLink.close(); bLink.close(); Thread.sleep(300)

    println("== Phase 4: user cancels the pairing")
    Pairing.store["device-A"]!!.clear(); Pairing.store["device-B"]!!.clear()
    aCb = Cb("A"); bCb = Cb("B"); bCb.autoAccept = false
    val pair4 = connectPair(server, aCb, bCb); aLink = pair4.first; bLink = pair4.second
    Thread.sleep(1200)
    bLink.answerPair(false)
    Thread.sleep(1200)
    check("nothing established when declined", aCb.established == null && bCb.established == null)
    check("no secret stored when declined", !Pairing.store["device-A"]!!.containsKey("device-B") && !Pairing.store["device-B"]!!.containsKey("device-A"))
    println(if (failures == 0) "\nALL TESTS PASSED" else "\n$failures FAILURES")
    System.exit(failures)
}
