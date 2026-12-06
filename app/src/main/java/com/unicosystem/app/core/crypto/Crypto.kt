package com.unicosystem.app.core.crypto

import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Crypto primitives used by the ecosystem link:
 *  - ECDH (P-256) ephemeral key agreement, so every session has fresh keys (forward secrecy)
 *  - HKDF-SHA256 to derive one AES-256 key per direction
 *  - AES-256-GCM with a strictly increasing counter nonce (replay / reorder = authentication failure)
 *  - HMAC-SHA256 proofs for paired devices and a "short authentication string" for first-time pairing
 */
object Crypto {
    private val rng = SecureRandom()

    fun random(n: Int): ByteArray {
        val b = ByteArray(n)
        rng.nextBytes(b)
        return b
    }

    fun newKeyPair(): KeyPair {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"), rng)
        return kpg.generateKeyPair()
    }

    fun parsePublic(bytes: ByteArray): PublicKey =
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(bytes))

    fun agree(priv: PrivateKey, pub: PublicKey): ByteArray {
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(priv)
        ka.doPhase(pub, true)
        return ka.generateSecret()
    }

    fun sha256(vararg parts: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        for (p in parts) md.update(p)
        return md.digest()
    }

    fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        for (p in parts) mac.update(p)
        return mac.doFinal()
    }

    fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val prk = hmac(if (salt.isEmpty()) ByteArray(32) else salt, ikm)
        val out = ByteArray(length)
        var t = ByteArray(0)
        var pos = 0
        var counter = 1
        while (pos < length) {
            t = hmac(prk, t, info, byteArrayOf(counter.toByte()))
            val n = minOf(t.size, length - pos)
            System.arraycopy(t, 0, out, pos, n)
            pos += n
            counter++
        }
        return out
    }

    fun equalsConstTime(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    /** 6-digit code both users compare on screen when pairing for the first time. */
    fun shortAuthString(transcript: ByteArray): String {
        val d = hkdf(transcript, ByteArray(0), "uni-sas".toByteArray(), 4)
        val v = (ByteBuffer.wrap(d).int.toLong() and 0xFFFFFFFFL) % 1_000_000L
        return String.format("%06d", v)
    }
}

/**
 * One encrypted, ordered byte channel. [seal] is used by the writer thread, [open] by the reader
 * thread; each direction has its own key and its own counter nonce.
 */
class SecureChannel(sendKey: ByteArray, recvKey: ByteArray) {
    private val sendSpec = SecretKeySpec(sendKey, "AES")
    private val recvSpec = SecretKeySpec(recvKey, "AES")
    private var sendCounter = 0L
    private var recvCounter = 0L
    private val sendCipher = Cipher.getInstance("AES/GCM/NoPadding")
    private val recvCipher = Cipher.getInstance("AES/GCM/NoPadding")

    private fun nonce(counter: Long): ByteArray {
        val n = ByteArray(12)
        ByteBuffer.wrap(n).putInt(4, (counter ushr 32).toInt()).putInt(8, counter.toInt())
        return n
    }

    @Synchronized
    fun seal(plain: ByteArray, off: Int = 0, len: Int = plain.size): ByteArray {
        val c = sendCounter++
        sendCipher.init(Cipher.ENCRYPT_MODE, sendSpec, GCMParameterSpec(128, nonce(c)))
        return sendCipher.doFinal(plain, off, len)
    }

    /** Returns null when the frame fails authentication (tampered, replayed or out of order). */
    @Synchronized
    fun open(cipher: ByteArray, off: Int = 0, len: Int = cipher.size): ByteArray? {
        return try {
            val c = recvCounter
            recvCipher.init(Cipher.DECRYPT_MODE, recvSpec, GCMParameterSpec(128, nonce(c)))
            val out = recvCipher.doFinal(cipher, off, len)
            recvCounter = c + 1
            out
        } catch (_: Exception) {
            null
        }
    }
}
