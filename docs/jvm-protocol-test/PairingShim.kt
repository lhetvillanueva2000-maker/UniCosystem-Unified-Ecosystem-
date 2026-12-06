package com.unicosystem.app.core.net

import java.util.concurrent.ConcurrentHashMap

object Pairing {
    val store = ConcurrentHashMap<String, ConcurrentHashMap<String, ByteArray>>()
    private fun mine(): ConcurrentHashMap<String, ByteArray> =
        store.getOrPut(com.unicosystem.app.core.Prefs.deviceId) { ConcurrentHashMap() }
    fun secretFor(id: String): ByteArray? = mine()[id]
    fun save(id: String, name: String, secret: ByteArray) { mine()[id] = secret }
    fun forget(id: String) { mine().remove(id) }
    fun isPaired(id: String) = mine().containsKey(id)
}
