package com.unicosystem.app.core.net

/** Live status a device shares with its peers (battery, capabilities...). */
data class PeerInfo(
    val battery: Int = -1,
    val charging: Boolean = false,
    val screenOn: Boolean = true,
    val shizuku: Boolean = false,
    val sdk: Int = 0,
    val model: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val canHostScreen: Boolean = true
) {
    fun encode(): ByteArray = PacketWriter()
        .int(battery).bool(charging).bool(screenOn).bool(shizuku).int(sdk).str(model).int(width).int(height).bool(canHostScreen)
        .build()

    companion object {
        fun decode(b: ByteArray): PeerInfo = try {
            val r = PacketReader(b)
            PeerInfo(r.int(), r.bool(), r.bool(), r.bool(), r.int(), r.str(), r.int(), r.int(), r.bool())
        } catch (_: Throwable) { PeerInfo() }
    }
}
