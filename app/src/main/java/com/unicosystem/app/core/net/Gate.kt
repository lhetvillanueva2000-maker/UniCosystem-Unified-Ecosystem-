package com.unicosystem.app.core.net

import com.unicosystem.app.core.Diag

/**
 * Door policy for incoming connections, before any handshake. UniCosystem listens on the local
 * network, so anyone on the same Wi-Fi can knock. This keeps one noisy (or hostile) device from
 * tying the phone up: a few connections a minute per address, and a cap on handshakes in flight.
 * Paired devices reconnect far less often than this, so they never notice.
 */
object Gate {
    const val MAX_PENDING = 8
    const val PER_ADDRESS_PER_MINUTE = 12
    private const val WINDOW_MS = 60_000L
    private const val COOLDOWN_MS = 5 * 60_000L

    /** Where refusals are written (the Diagnostics log; replaced in tests). */
    var log: (String) -> Unit = { Diag.log("gate", it) }
    private val recent = HashMap<String, ArrayDeque<Long>>()
    private val blockedUntil = HashMap<String, Long>()

    /** True to let this connection start a handshake. */
    @Synchronized
    fun admit(ip: String, pendingNow: Int, now: Long = System.currentTimeMillis()): Boolean {
        if (pendingNow >= MAX_PENDING) { log("busy: $pendingNow handshakes in flight, refused $ip"); return false }
        blockedUntil[ip]?.let { if (now < it) return false else blockedUntil.remove(ip) }
        val q = recent.getOrPut(ip) { ArrayDeque() }
        while (q.isNotEmpty() && now - q.first() > WINDOW_MS) q.removeFirst()
        if (q.size >= PER_ADDRESS_PER_MINUTE) {
            blockedUntil[ip] = now + COOLDOWN_MS
            q.clear()
            log("too many connections from $ip, ignoring it for 5 minutes")
            return false
        }
        q.addLast(now)
        if (recent.size > 256) recent.entries.removeIf { it.value.isEmpty() || now - it.value.last() > WINDOW_MS }
        return true
    }

    @Synchronized
    fun reset() { recent.clear(); blockedUntil.clear() }
}
