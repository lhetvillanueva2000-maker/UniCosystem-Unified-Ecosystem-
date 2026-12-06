package com.unicosystem.app.core.net

import android.bluetooth.BluetoothSocket
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket

/**
 * The pipe under a [PeerLink]: a Wi-Fi TCP socket or a Bluetooth channel. Everything above it
 * (handshake, encryption, pairing, messages) is the same for both.
 */
abstract class Wire {
    abstract val input: InputStream
    abstract val output: OutputStream
    /** Shown to the user: an IP address, or "Bluetooth". */
    abstract val address: String
    abstract val bluetooth: Boolean
    abstract fun close()
    /** Called once before the handshake. */
    open fun tune() {}
    /** Read timeout where the pipe supports one (TCP). Bluetooth relies on the link's own watchdog. */
    open fun readTimeout(ms: Int) {}
}

class TcpWire(val socket: Socket) : Wire() {
    override val input: InputStream get() = socket.getInputStream()
    override val output: OutputStream get() = socket.getOutputStream()
    override val address: String = socket.inetAddress?.hostAddress ?: ""
    override val bluetooth = false
    override fun close() { try { socket.close() } catch (_: Throwable) {} }
    override fun tune() {
        socket.tcpNoDelay = true
        socket.soTimeout = 120_000
        try { socket.sendBufferSize = PeerLink.SOCKET_BUFFER; socket.receiveBufferSize = PeerLink.SOCKET_BUFFER } catch (_: Throwable) {}
        try { socket.trafficClass = 0x10 } catch (_: Throwable) {}
    }
    override fun readTimeout(ms: Int) { try { socket.soTimeout = ms } catch (_: Throwable) {} }
}

class BtWire(val socket: BluetoothSocket) : Wire() {
    override val input: InputStream get() = socket.inputStream
    override val output: OutputStream get() = socket.outputStream
    override val address: String = "Bluetooth"
    override val bluetooth = true
    override fun close() { try { socket.close() } catch (_: Throwable) {} }
}
