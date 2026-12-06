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
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

interface LinkCallbacks {
    fun onEstablished(link: PeerLink)
    fun onClosed(link: PeerLink, wasEstablished: Boolean)
    fun onMessage(link: PeerLink, type: Int, body: ByteArray)
    fun onPairPrompt(link: PeerLink, code: String, incoming: Boolean)
    fun onPairFinished(link: PeerLink, ok: Boolean)
}

/**
 * One TCP connection to another device.
 *
 * Handshake: plaintext HELLO (ephemeral EC key + nonce) -> ECDH + HKDF -> everything after that is
 * AES-GCM sealed. Then either an HMAC proof with the stored pairing secret (known device) or a
 * first-time pairing where both users compare the same 6-digit code (like Bluetooth numeric compare).
 */
class PeerLink(val socket: Socket, val initiator: Boolean, private val cb: LinkCallbacks) {
    private class Out(val type: Int, val body: ByteArray, val droppable: Boolean)

    @Volatile var peerId: String = ""
    @Volatile var peerName: String = ""
    @Volatile var established = false
    @Volatile var rttMs: Long = -1
    @Volatile var info: PeerInfo = PeerInfo()
    val remoteIp: String = socket.inetAddress?.hostAddress ?: ""
    val txBytes = AtomicLong()
    val rxBytes = AtomicLong()

    private val closed = AtomicBoolean(false)
    private val queue = LinkedBlockingQueue<Out>()
    private var channel: SecureChannel? = null
    private var transcript = ByteArray(0)
    private var code = ""

    private var localAccepted = false
    private var remoteAccepted = false
    private var pairing = false
    private var secretIssued = false

    val queued: Int get() = queue.size

    fun start() {
        Thread({ runLink() }, "uni-link-" + remoteIp).also { it.isDaemon = true }.start()
    }

    fun send(type: Int, body: ByteArray = ByteArray(0)) {
        if (!closed.get()) queue.offer(Out(type, body, false))
    }

    /** For realtime media: dropped when the link is congested so latency never builds up. */
    fun sendDroppable(type: Int, body: ByteArray, maxQueue: Int = 4): Boolean {
        if (closed.get()) return false
        if (queue.size >= maxQueue) return false
        queue.offer(Out(type, body, true))
        return true
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        try { socket.close() } catch (_: Throwable) {}
        queue.clear()
        cb.onClosed(this, established)
    }

    val isClosed: Boolean get() = closed.get()

    // ---------------------------------------------------------------------------------------

    private fun buildHello(pub: ByteArray, nonce: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        val o = DataOutputStream(bos)
        o.writeInt(MAGIC)
        o.writeByte(1)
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
            socket.tcpNoDelay = true
            socket.soTimeout = 120_000
            try { socket.trafficClass = 0x10 } catch (_: Throwable) {}
            inp = DataInputStream(BufferedInputStream(socket.getInputStream(), 128 * 1024))
            val out = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), 128 * 1024))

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
            code = Crypto.shortAuthString(transcript)

            Thread({ writerLoop(out) }, "uni-write-" + remoteIp).also { it.isDaemon = true }.start()

            if (initiator) {
                val secret = Pairing.secretFor(peerId)
                if (secret != null) send(Msg.AUTH, Crypto.hmac(secret, "I".toByteArray(), transcript))
                else beginPairing()
            }

            while (!closed.get()) {
                val len = inp.readInt()
                if (len < 17 || len > MAX_FRAME) throw IllegalStateException("bad frame length $len")
                val buf = ByteArray(len)
                inp.readFully(buf)
                rxBytes.addAndGet(len.toLong() + 4)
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
                val o = queue.poll(4, TimeUnit.SECONDS)
                if (o == null) {
                    if (established) writeFrame(out, Msg.PING, PacketWriter().long(System.currentTimeMillis()).build())
                    continue
                }
                writeFrame(out, o.type, o.body)
                // Flush early when nothing else is waiting so small messages never sit in the buffer.
                if (queue.isEmpty()) out.flush()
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
        if (type == Msg.PING || type == Msg.PONG || type == Msg.AUTH || type == Msg.PAIR_REQ) out.flush()
    }

    // ---------------------------------------------------------------------------------------

    private fun beginPairing() {
        pairing = true
        if (initiator) send(Msg.PAIR_REQ)
        cb.onPairPrompt(this, code, !initiator)
    }

    /** Called from the UI after the user compared the codes. */
    fun answerPair(accept: Boolean) {
        if (!pairing) return
        if (!accept) {
            send(Msg.PAIR_DENY)
            cb.onPairFinished(this, false)
            Thread({ try { Thread.sleep(300) } catch (_: Throwable) {}; close() }).start()
            return
        }
        localAccepted = true
        send(Msg.PAIR_ACCEPT)
        maybeFinishPairing()
    }

    private fun maybeFinishPairing() {
        if (!initiator && localAccepted && remoteAccepted && !secretIssued) {
            secretIssued = true
            val secret = Crypto.random(32)
            Pairing.save(peerId, peerName, secret)
            send(Msg.PAIR_SECRET, secret)
            pairing = false
            markEstablished()
            cb.onPairFinished(this, true)
        }
    }

    private fun markEstablished() {
        if (established) return
        established = true
        try { socket.soTimeout = 25_000 } catch (_: Throwable) {}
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
                    if (!Crypto.equalsConstTime(expect, body)) { Diag.log("link", "bad proof from $peerName"); close(); return }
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
                    Pairing.forget(peerId)
                    beginPairing()
                }
            }
            Msg.PAIR_REQ -> if (!initiator && !established && !pairing) beginPairing()
            Msg.PAIR_ACCEPT -> {
                if (pairing) { remoteAccepted = true; maybeFinishPairing() }
            }
            Msg.PAIR_DENY -> {
                if (pairing) { cb.onPairFinished(this, false); close() }
            }
            Msg.PAIR_SECRET -> {
                if (initiator && pairing && localAccepted && body.size == 32) {
                    Pairing.save(peerId, peerName, body)
                    pairing = false
                    markEstablished()
                    cb.onPairFinished(this, true)
                }
            }
            else -> if (established) cb.onMessage(this, type, body)
        }
    }

    companion object {
        const val MAGIC = 0x554E4931
        const val MAX_FRAME = 12 * 1024 * 1024
    }
}
