package com.unicosystem.app.core

/** Test double: per-"device" identity carried by an inheritable thread local. */
object Prefs {
    val idLocal = InheritableThreadLocal<String>()
    val nameLocal = InheritableThreadLocal<String>()
    val deviceId: String get() = idLocal.get() ?: "unset"
    val deviceName: String get() = nameLocal.get() ?: "unset"
}

object Diag {
    fun log(area: String, msg: String) { println("   [diag/$area] $msg") }
    fun err(area: String, msg: String, t: Throwable? = null) { println("   [diag/$area] ERROR $msg ${t?.message ?: ""}") }
}
