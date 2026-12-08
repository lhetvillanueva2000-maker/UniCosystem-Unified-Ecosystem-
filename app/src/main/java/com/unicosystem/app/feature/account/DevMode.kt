package com.unicosystem.app.feature.account

import android.content.Context
import android.content.SharedPreferences
import com.unicosystem.app.core.crypto.Crypto
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Developer mode: the debug menu, Diagnostics and engine read-outs. Hidden from regular use.
 *
 * There is deliberately no built-in developer account or master password: the app and its source are
 * public, so anything built in would let anyone in. Instead, the owner of each phone opens it with
 * their own passphrase, set the first time (tap the version number 7 times in Settings → General).
 * Developer mode never skips pairing or the "allow this device?" questions on your other devices.
 */
object DevMode {
    const val MIN_PASSPHRASE = 12
    private lateinit var sp: SharedPreferences

    fun init(ctx: Context) {
        if (::sp.isInitialized) return
        sp = ctx.applicationContext.getSharedPreferences("uni_dev", Context.MODE_PRIVATE)
    }

    val hasPassphrase: Boolean get() = sp.getString("hash", null) != null
    val on: Boolean get() = sp.getBoolean("on", false) && hasPassphrase

    fun turnOff() = sp.edit().putBoolean("on", false).apply()

    /** First time: sets the passphrase and turns developer mode on. Slow: call off the main thread. */
    fun setPassphrase(p: String): String? {
        if (p.length < MIN_PASSPHRASE) return "Use at least $MIN_PASSPHRASE characters."
        val salt = Crypto.random(16)
        sp.edit().putString("salt", b64(salt)).putString("hash", b64(kdf(p, salt))).putBoolean("on", true).putInt("fails", 0).apply()
        return null
    }

    /** Turns developer mode on with the passphrase. Wrong tries wait longer and longer. */
    fun unlock(p: String): String? {
        val until = sp.getLong("wait_until", 0L)
        if (System.currentTimeMillis() < until) return "Too many tries. Wait a minute."
        val salt = sp.getString("salt", null)?.let { unb64(it) } ?: return "No passphrase set."
        val want = sp.getString("hash", null)?.let { unb64(it) } ?: return "No passphrase set."
        return if (Crypto.equalsConstTime(kdf(p, salt), want)) {
            sp.edit().putBoolean("on", true).putInt("fails", 0).apply(); null
        } else {
            val f = sp.getInt("fails", 0) + 1
            sp.edit().putInt("fails", f).putLong("wait_until", if (f >= 3) System.currentTimeMillis() + 60_000L * (f - 2) else 0L).apply()
            "That's not the passphrase."
        }
    }

    /** Forget the passphrase (needs the app lock or nothing else: it only hides debug screens). */
    fun reset() = sp.edit().clear().apply()

    private fun kdf(p: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(p.toCharArray(), salt, 120_000, 256)
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded } finally { spec.clearPassword() }
    }

    private fun b64(b: ByteArray) = android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP)
    private fun unb64(s: String): ByteArray? = runCatching { android.util.Base64.decode(s, android.util.Base64.NO_WRAP) }.getOrNull()
}
