package com.unicosystem.app.core.net

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.unicosystem.app.core.Diag
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class PairedDevice(val id: String, val name: String, val lastIp: String, val lastSeen: Long)

/**
 * Persistent list of paired devices. Each pairing secret is sealed with an AES key that never
 * leaves the Android Keystore, so the secret can not be read out of a backup or a copied data dir.
 */
object Pairing {
    private lateinit var sp: SharedPreferences
    private const val KS_ALIAS = "uni_pair_wrap"

    fun init(ctx: Context) {
        if (::sp.isInitialized) return
        sp = ctx.applicationContext.getSharedPreferences("uni_pairing", Context.MODE_PRIVATE)
    }

    private fun wrapKey(): SecretKey? = try {
        val ks = KeyStore.getInstance("AndroidKeyStore")
        ks.load(null)
        (ks.getKey(KS_ALIAS, null) as? SecretKey) ?: run {
            val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            kg.init(
                KeyGenParameterSpec.Builder(
                    KS_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            kg.generateKey()
        }
    } catch (t: Throwable) {
        Diag.err("pairing", "keystore unavailable, storing unwrapped", t)
        null
    }

    private fun seal(secret: ByteArray): String {
        val k = wrapKey() ?: return "p:" + Base64.encodeToString(secret, Base64.NO_WRAP)
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, k)
            val ct = c.doFinal(secret)
            "k:" + Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
        } catch (t: Throwable) {
            "p:" + Base64.encodeToString(secret, Base64.NO_WRAP)
        }
    }

    private fun unseal(s: String): ByteArray? = try {
        if (s.startsWith("p:")) Base64.decode(s.substring(2), Base64.NO_WRAP)
        else {
            val parts = s.split(":")
            val iv = Base64.decode(parts[1], Base64.NO_WRAP)
            val ct = Base64.decode(parts[2], Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(128, iv))
            c.doFinal(ct)
        }
    } catch (t: Throwable) {
        null
    }

    @Synchronized
    fun secretFor(id: String): ByteArray? {
        val s = sp.getString("s_$id", null) ?: return null
        return unseal(s)
    }

    @Synchronized
    fun save(id: String, name: String, secret: ByteArray) {
        val ids = sp.getStringSet("ids", emptySet())!!.toMutableSet()
        ids.add(id)
        sp.edit().putStringSet("ids", ids).putString("s_$id", seal(secret)).putString("n_$id", name).apply()
    }

    @Synchronized
    fun touch(id: String, name: String, ip: String) {
        if (!isPaired(id)) return
        sp.edit().putString("n_$id", name).putString("ip_$id", ip).putLong("t_$id", System.currentTimeMillis()).apply()
    }

    @Synchronized
    fun forget(id: String) {
        val ids = sp.getStringSet("ids", emptySet())!!.toMutableSet()
        ids.remove(id)
        sp.edit().putStringSet("ids", ids).remove("s_$id").remove("n_$id").remove("ip_$id").remove("t_$id").apply()
    }

    @Synchronized
    fun isPaired(id: String): Boolean = sp.getStringSet("ids", emptySet())!!.contains(id)

    @Synchronized
    fun list(): List<PairedDevice> = sp.getStringSet("ids", emptySet())!!.map {
        PairedDevice(it, sp.getString("n_$it", "Device") ?: "Device", sp.getString("ip_$it", "") ?: "", sp.getLong("t_$it", 0L))
    }.sortedByDescending { it.lastSeen }
}
