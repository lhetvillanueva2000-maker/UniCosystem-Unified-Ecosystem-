package com.unicosystem.app.core.net

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** Message type ids carried inside the encrypted channel. */
object Msg {
    const val PING = 0x01
    const val PONG = 0x02
    const val STATE = 0x03

    const val CLIP = 0x10

    const val FILE_OFFER = 0x20
    const val FILE_ACCEPT = 0x21
    const val FILE_CHUNK = 0x22
    const val FILE_END = 0x23
    const val FILE_CANCEL = 0x24
    const val FILE_READY = 0x25   // receiver-side gesture "ready" (open hand) acknowledgement

    const val SCREEN_REQ = 0x30
    const val SCREEN_CFG = 0x31
    const val SCREEN_FRAME = 0x32
    const val SCREEN_STOP = 0x33
    const val SCREEN_KEYREQ = 0x34
    const val INPUT = 0x35
    const val SCREEN_DENY = 0x36
    const val SCREEN_FEEDBACK = 0x37  // viewer -> host, once a second: what arrived, what was dropped, backlog
    const val SCREEN_CLOSE = 0x38     // viewer -> host: "I closed the window, stop sharing"
    const val SCREEN_LIMIT = 0x39     // viewer -> host: "my decoder can only show up to w x h"

    const val LS_REQ = 0x40
    const val LS_RESP = 0x41
    const val GET_REQ = 0x42
    const val THUMB_REQ = 0x43
    const val THUMB_RESP = 0x44

    // 0x50, 0x51 and 0x53 were the old "compare the 6 digits" pairing; no longer accepted.
    const val PAIR_DENY = 0x52
    const val AUTH = 0x54
    const val AUTH_FAIL = 0x55
    /** Joiner -> host: byte kind (1 code, 2 QR), bytes proof. Only accepted while a code is on screen. */
    const val PAIR_CODE = 0x56
    /** Host -> joiner: bytes host proof, bytes 32-byte pairing secret. */
    const val PAIR_OK = 0x57

    const val SPEAKER = 0x60

    // remote command bus (v2)
    const val CTL_REQ = 0x61
    const val CTL_RESP = 0x62
    const val EVENT = 0x63
    const val CAM_FRAME = 0x64
    const val AUDIO_FRAME = 0x65

    // v2.2
    /** Floating window sent to another screen: video frames of a virtual display (like SCREEN_FRAME). */
    const val WIN_FRAME = 0x70
    const val WIN_CFG = 0x71
    const val WIN_INPUT = 0x72

    /**
     * Send priority. 0 = input / control (always first), 1 = live media and state,
     * 2 = bulk data. Messages that must stay in order with bulk data (FILE_END after the last
     * FILE_CHUNK) share the bulk lane.
     */
    fun priority(type: Int): Int = when (type) {
        SCREEN_FRAME, SCREEN_CFG, CAM_FRAME, AUDIO_FRAME, STATE, WIN_FRAME, WIN_CFG -> 1
        FILE_CHUNK, FILE_END, FILE_CANCEL, THUMB_RESP, LS_RESP -> 2
        else -> 0
    }
}

/** Helpers to build / parse payloads without boilerplate. */
class PacketWriter {
    private val bos = ByteArrayOutputStream()
    private val out = DataOutputStream(bos)
    fun byte(v: Int) = apply { out.writeByte(v) }
    fun short(v: Int) = apply { out.writeShort(v) }
    fun int(v: Int) = apply { out.writeInt(v) }
    fun long(v: Long) = apply { out.writeLong(v) }
    fun float(v: Float) = apply { out.writeFloat(v) }
    fun bool(v: Boolean) = apply { out.writeBoolean(v) }
    fun str(v: String) = apply {
        val b = v.toByteArray(Charsets.UTF_8)
        out.writeInt(b.size)
        out.write(b)
    }
    fun bytes(v: ByteArray) = apply { out.writeInt(v.size); out.write(v) }
    fun raw(v: ByteArray, off: Int = 0, len: Int = v.size) = apply { out.write(v, off, len) }
    fun build(): ByteArray = bos.toByteArray()
}

class PacketReader(data: ByteArray, off: Int = 0, len: Int = data.size - off) {
    private val inp = DataInputStream(ByteArrayInputStream(data, off, len))
    fun byte(): Int = inp.readUnsignedByte()
    fun short(): Int = inp.readUnsignedShort()
    fun int(): Int = inp.readInt()
    fun long(): Long = inp.readLong()
    fun float(): Float = inp.readFloat()
    fun bool(): Boolean = inp.readBoolean()
    fun str(): String {
        val n = inp.readInt()
        require(n in 0..(8 * 1024 * 1024)) { "bad string length" }
        val b = ByteArray(n)
        inp.readFully(b)
        return String(b, Charsets.UTF_8)
    }
    fun bytes(): ByteArray {
        val n = inp.readInt()
        require(n in 0..(16 * 1024 * 1024)) { "bad blob length" }
        val b = ByteArray(n)
        inp.readFully(b)
        return b
    }
    fun rest(): ByteArray {
        val b = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = inp.read(buf)
            if (n < 0) break
            b.write(buf, 0, n)
        }
        return b.toByteArray()
    }
    fun available(): Int = inp.available()
}
