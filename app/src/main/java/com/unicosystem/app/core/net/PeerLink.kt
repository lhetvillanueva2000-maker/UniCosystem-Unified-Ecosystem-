package com.unicosystem.app.core.net

import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.crypto.Crypto
import com.unicosystem.app.core.crypto.SecureChannel
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

interface LinkCallbacks {
    fun onEstablished(link: PeerLink)
    fun onClosed(link: PeerLink, wasEstablished: Boolean)
    fun onMessage(link: PeerLink, type: Int, body: ByteArray)
    /** A pairing with a one-time code finished ([ok]) or was refused. */
    fun onPairFinished(link: PeerLink, ok: Boolean)
    /** Host side: someone tried a wrong code. */
    fun onPairRefused(link: PeerLink) {}
    /** Joiner side: the other device said the code is wrong. */
    fun onCodeRejected(link: PeerLink) {}
    /** Our stored pairing was not accepted by the other device (it forgot us). */
    fun onAuthRejected(link: PeerLink) {}
}

/**
 * One connection to another device, over Wi-Fi (TCP) or Bluetooth (see [Wire]).
 *
 * Handshake: plaintext HELLO (ephemeral EC key + nonce) -> ECDH + HKDF -> everything after that is
 * AES-GCM sealed. Then either an HMAC proof with the stored pairing secret (known device) or a
 * first-time pairing with a one-time code shown on the other device ([PairCodes]). A device that
 * has neither is dropped: unpaired devices can't send anything but a pairing proof.
 */
class PeerLink(val wire: Wire, val initiator: Boolean, private val cb: LinkCallbacks) {
    private class Out(val type: Int, val body: ByteArray, val droppable: Boolean)

    @Volatile var peerId: String = ""
    @Volatile var peerName: String = ""
    @Volatile var established = false
    @Volatile var rttMs: Long = -1
    @Volatile var info: PeerInfo = PeerInfo()
    val remoteIp: String = wire.address
    /** True when this link runs over Bluetooth only (slower; some features won't be smooth). */
    val viaBluetooth: Boolean get() = wire.bluetooth
    private val startedAt = System.currentTimeMillis()
    @Volatile private var lastRx = System.currentTimeMillis()
    val txBytes = AtomicLong()
    val rxBytes = AtomicLong()

    private val closed = AtomicBoolean(false)
    /** Three send lanes, see [Msg.priority]. The writer always empties lane 0 first. */
    private val lanes = Array(3) { ConcurrentLinkedQueue<Out>() }
    private val laneSize = Array(3) { java.util.concurrent.atomic.AtomicInteger() }
    private val ready = Semaphore(0)
    private var channel: SecureChannel? = null
    private var transcript = ByteArray(0)
    /** Joiner side: waiting for PAIR_OK after sending a code proof. */
    @Volatile private var codeSent = false

    /** Everything waiting to be written. */
    val queued: Int get() = laneSize[0].get() + laneSize[1].get() + laneSize[2].get()
    /** Waiting in one lane (0 = control, 1 = media, 2 = bulk). */
    fun queuedAt(lane: Int): Int = laneSize[lane.coerceIn(0, 2)].get()

    fun start() {
        Thread({ runLink() }, "uni-link-" + remoteIp).also { it.isDaemon = true }.start()
    }

    private fun enqueue(o: Out) {
        val lane = Msg.priority(o.type)
        lanes[lane].offer(o)
        laneSize[lane].incrementAndGet()
        ready.release()
    }

    private fun nextOut(): Out? {
        for (i in 0..2) {
            val o = lanes[i].poll()
            if (o != null) { laneSize[i].decrementAndGet(); return o }
        }
        return null
    }

    fun send(type: Int, body: ByteArray = ByteArray(0)) {
        if (!closed.get()) enqueue(Out(type, body, false))
    }

    /** For realtime media: dropped when its lane is congested so latency never builds up. */
    fun sendDroppable(type: Int, body: ByteArray, maxQueue: Int = 4): Boolean {
        if (closed.get()) return false
        if (queuedAt(Msg.priority(type)) >= maxQueue) return false
        enqueue(Out(type, body, true))
        return true
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        wire.close()
        for (i in 0..2) { lanes[i].clear(); laneSize[i].set(0) }
        ready.release(64)
        cb.onClosed(this, established)
    }

    val isClosed: Boolean get() = closed.get()

    // ---------------------------------------------------------------------------------------

    private fun buildHello(pub: ByteArray, nonce: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        val o = DataOutputStream(bos)
        o.writeInt(MAGIC)
        o.writeByte(2)
        o.writeUTF(Prefs.deviceId)
        o.writeUTF(Prefs.deviceName)
        o.writeShort(pub.size)
        o.write(pub)
        o.write(nonce)
        return bos.toByteArray()
    }

    private fun runLink() {
        var inp: DataInputStream? = null
        try {
            wire.tune()
            // Until a device proves who it is it gets a short leash: 20 s to say anything.
            wire.readTimeout(20_000)
            inp = DataInputStream(BufferedInputStream(wire.input, 128 * 1024))
            val out = DataOutputStream(BufferedOutputStream(wire.output, 128 * 1024))

            val kp = Crypto.newKeyPair()
            val hello = buildHello(kp.public.encoded, Crypto.random(16))
            out.writeShort(hello.size)
            out.write(hello)
            out.flush()

            val n = inp.readUnsignedShort()
            if (n < 20 || n > 1024) throw IllegalStateException("bad hello")
            val peerHello = ByteArray(n)
            inp.readFully(peerHello)
            val hi = DataInputStream(ByteArrayInputStream(peerHello))
            if (hi.readInt() != MAGIC) throw IllegalStateException("not a UniCosystem peer")
            hi.readUnsignedByte()
            peerId = hi.readUTF()
            peerName = hi.readUTF()
            val pubLen = hi.readUnsignedShort()
            val peerPub = ByteArray(pubLen)
            hi.readFully(peerPub)
            if (peerId.isEmpty() || peerId == Prefs.deviceId) throw IllegalStateException("self / empty id")

            val shared = Crypto.agree(kp.private, Crypto.parsePublic(peerPub))
            transcript = if (initiator) Crypto.sha256(hello, peerHello) else Crypto.sha256(peerHello, hello)
            val keys = Crypto.hkdf(shared, transcript, "uni-keys".toByteArray(), 64)
            val k1 = keys.copyOfRange(0, 32)
            val k2 = keys.copyOfRange(32, 64)
            channel = if (initiator) SecureChannel(k1, k2) else SecureChannel(k2, k1)

            Thread({ writerLoop(out) }, "uni-write-" + remoteIp).also { it.isDaemon = true }.start()

            if (initiator) {
                val secret = Pairing.secretFor(peerId)
                if (secret != null) send(Msg.AUTH, Crypto.hmac(secret, "I".toByteArray(), transcript))
                else if (!sendCodeProof()) {
                    Diag.log("link", "$peerName isn't paired with this device: pair with a code first")
                    close()
                    return
                }
            }

            while (!closed.get()) {
                val len = inp.readInt()
                if (len < 17 || len > MAX_FRAME) throw IllegalStateException("bad frame length $len")
                // before pairing / proof only small control messages are possible: never buffer a big frame for a stranger
                if (!established && len > PRE_AUTH_FRAME) throw IllegalStateException("frame too big before auth ($len)")
                val buf = ByteArray(len)
                inp.readFully(buf)
                rxBytes.addAndGet(len.toLong() + 4)
                lastRx = System.currentTimeMillis()
                val plain = channel!!.open(buf) ?: throw IllegalStateException("authentication failure")
                if (plain.isEmpty()) continue
                val type = plain[0].toInt() and 0xFF
                val body = if (plain.size > 1) plain.copyOfRange(1, plain.size) else ByteArray(0)
                handle(type, body)
            }
        } catch (t: Throwable) {
            if (!closed.get()) Diag.log("link", "closed ${peerName.ifEmpty { remoteIp }}: ${t.javaClass.simpleName} ${t.message ?: ""}")
        } finally {
            close()
        }
    }

    private fun writerLoop(out: DataOutputStream) {
        try {
            while (!closed.get()) {
                // keep-alive every 4 s, or 8 s with the screen off (the other side waits 20 s)
                if (!ready.tryAcquire(com.unicosystem.app.core.PowerRules.pingEvery(com.unicosystem.app.core.Power.screenOn), TimeUnit.SECONDS)) {
                    val now = System.currentTimeMillis()
                    // A device that hasn't proven who it is within 45 s is dropped, and a link that
                    // went quiet (Bluetooth has no read timeout) is closed so it can reconnect.
                    if (!established && now - startedAt > 45_000) { Diag.log("link", "handshake timed out ${peerName.ifEmpty { remoteIp }}"); close(); break }
                    if (established && now - lastRx > 25_000) { Diag.log("link", "${peerName} went quiet"); close(); break }
                    if (established) writeFrame(out, Msg.PING, PacketWriter().long(now).build())
                    continue
                }
                val o = nextOut() ?: continue
                writeFrame(out, o.type, o.body)
                // Flush early when nothing else is waiting so small messages never sit in the buffer,
                // and always flush input / control right away.
                if (queued == 0 || Msg.priority(o.type) == 0) out.flush()
            }
        } catch (t: Throwable) {
            if (!closed.get()) Diag.log("link", "write failed: ${t.message}")
        } finally {
            close()
        }
    }

    private fun writeFrame(out: DataOutputStream, type: Int, body: ByteArray) {
        val plain = ByteArray(1 + body.size)
        plain[0] = type.toByte()
        System.arraycopy(body, 0, plain, 1, body.size)
        val sealed = channel!!.seal(plain)
        out.writeInt(sealed.size)
        out.write(sealed)
        txBytes.addAndGet(sealed.size.toLong() + 4)
        if (type == Msg.PING || type == Msg.PONG || type == Msg.AUTH || type == Msg.PAIR_CODE || type == Msg.PAIR_OK || type == Msg.PAIR_DENY) out.flush()
    }

    // ---------------------------------------------------------------------------------------

    /** Joiner side: proves we know the code the other device is showing. False when not joining. */
    private fun sendCodeProof(): Boolean {
        val p = PairCodes.joinFor(peerId, transcript) ?: return false
        codeSent = true
        send(Msg.PAIR_CODE, PacketWriter().byte(p.first).bytes(p.second).build())
        return true
    }

    private fun refuse() {
        send(Msg.PAIR_DENY)
        Thread({ try { Thread.sleep(400) } catch (_: Throwable) {}; close() }, "uni-refuse").also { it.isDaemon = true }.start()
    }

    private fun markEstablished() {
        if (established) return
        established = true
        wire.readTimeout(25_000)
        cb.onEstablished(this)
    }

    private fun handle(type: Int, body: ByteArray) {
        when (type) {
            Msg.PING -> send(Msg.PONG, body)
            Msg.PONG -> {
                try { rttMs = System.currentTimeMillis() - PacketReader(body).long() } catch (_: Throwable) {}
            }
            Msg.AUTH -> {
                val secret = Pairing.secretFor(peerId)
                if (secret == null) {
                    if (!initiator) send(Msg.AUTH_FAIL) else close()
                    return
                }
                if (!initiator) {
                    val expect = Crypto.hmac(secret, "I".toByteArray(), transcript)
                    if (!Crypto.equalsConstTime(expect, body)) {
                        // An old pairing that no longer matches: let it re-pair with the code on screen.
                        if (PairCodes.isOpen) { send(Msg.AUTH_FAIL); return }
                        Diag.log("link", "bad proof from $peerName"); close(); return
                    }
                    send(Msg.AUTH, Crypto.hmac(secret, "R".toByteArray(), transcript))
                    markEstablished()
                } else {
                    val expect = Crypto.hmac(secret, "R".toByteArray(), transcript)
                    if (!Crypto.equalsConstTime(expect, body)) { Diag.log("link", "bad proof from $peerName"); close(); return }
                    markEstablished()
                }
            }
            Msg.AUTH_FAIL -> {
                if (initiator && !established) {
                    // They don't know us any more. Only re-pair if the user is pairing with a code
                    // right now; never throw away our own pairing because someone said so.
                    if (!sendCodeProof()) { cb.onAuthRejected(this); close() }
                }
            }
            Msg.PAIR_CODE -> {
                if (initiator || established) return
                val r = PacketReader(body)
                val kind = r.byte()
                val proof = r.bytes()
                val key = PairCodes.hostVerify(Prefs.deviceId, kind, proof, transcript, peerName)
                if (key == null) {
                    Diag.log("link", "refused pairing from ${peerName.ifEmpty { remoteIp }}: no code on screen or wrong code")
                    cb.onPairRefused(this)
                    refuse()
                    return
                }
                val secret = Crypto.random(32)
                Pairing.save(peerId, peerName, secret)
                PairCodes.hostPaired()
                send(Msg.PAIR_OK, PacketWriter().bytes(PairCodes.hostProof(key, transcript)).bytes(secret).build())
                markEstablished()
                cb.onPairFinished(this, true)
            }
            Msg.PAIR_OK -> {
                if (!initiator || established || !codeSent) return
                val key = PairCodes.joinKey(peerId) ?: run { close(); return }
                val r = PacketReader(body)
                val proof = r.bytes()
                val secret = r.bytes()
                if (!Crypto.equalsConstTime(PairCodes.hostProof(key, transcript), proof) || secret.size != 32) {
                    Diag.log("link", "$peerName didn't prove it showed the code"); close(); return
                }
                Pairing.save(peerId, peerName, secret)
                PairCodes.stopJoin()
                codeSent = false
                markEstablished()
                cb.onPairFinished(this, true)
            }
            Msg.PAIR_DENY -> {
                if (initiator && codeSent && !established) {
                    PairCodes.join?.denied?.add(peerId)
                    cb.onCodeRejected(this)
                    close()
                }
            }
            else -> if (established) cb.onMessage(this, type, body)
        }
    }

    companion object {
        const val MAGIC = 0x554E4931
        const val MAX_FRAME = 12 * 1024 * 1024
        /** The biggest frame accepted from a device that hasn't proven who it is yet. */
        const val PRE_AUTH_FRAME = 16 * 1024
        /** 1 MB socket buffers keep a burst of video frames from stalling on Wi-Fi. */
        const val SOCKET_BUFFER = 1024 * 1024
    }
}
