package com.unicosystem.app.feature.account

import android.app.backup.BackupManager
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.crypto.Crypto
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * A UniCosystem account: a name and a password that lock one encrypted backup of your settings,
 * shortcuts, theme, gesture choices and voice commands.
 *
 * There is no UniCosystem server, so nothing is stored by us. The backup goes to Google Drive two ways:
 *  - automatically, through Android's own backup to your Google account (it is restored by itself
 *    when you install the app again on a phone signed in to the same Google account);
 *  - on demand, as a file you save in Google Drive (or anywhere) with the system file picker.
 *
 * The file is AES-256-GCM, keyed from your password with PBKDF2-SHA256, so it is useless without the
 * password. Device keys, pairings and the app lock are never included: a restored phone pairs again.
 */
object Account {
    private const val ITERATIONS = 150_000
    private const val FILE = "account/backup.ucbak"
    private const val MAGIC = "UCBAK1"
    /** Settings that belong to this one device, never copied to another. */
    private val deviceOnly = setOf(
        "deviceId", "deviceName", "setupShown", "hubEnabled", "backup_uri", "theme_pack_restart",
        // placed for this screen, or the state of this phone right now
        "udf_x", "udf_y", "isl_x", "isl_y", "isl_w", "isl_h", "display_tab", "kb_live",
        "lost_on", "lost_from", "lost_last_msg", "lost_last_phone", "timer_end", "timer_from", "timer_label",
        "air_remote_target",
    )
    /**
     * Switches that let other devices do more on this phone. A backup never turns them on: a file someone
     * hands you (with its password) must not be able to open this phone up. You turn them on yourself.
     */
    private val neverRestore = setOf("scr_allow_control", "scr_always_accept", "mirror_receive", "share_auto_open", "share_play_sender", "clip_auto_apply", "ho_web")

    private lateinit var sp: SharedPreferences

    fun init(ctx: Context) {
        if (::sp.isInitialized) return
        sp = ctx.applicationContext.getSharedPreferences("uni_account", Context.MODE_PRIVATE)
    }

    val user: String get() = sp.getString("user", "") ?: ""
    val signedIn: Boolean get() = user.isNotEmpty() && sp.getString("hash", null) != null
    /** Last successful backup (ms since epoch), 0 = never. */
    val lastBackup: Long get() = sp.getLong("last", 0L)
    /** Was this account dismissed on first start ("use as a regular user")? */
    var guestChosen: Boolean
        get() = sp.getBoolean("guest", false)
        set(v) = sp.edit().putBoolean("guest", v).apply()

    // ---- account ------------------------------------------------------------------------------

    fun nameProblem(n: String): String? = when {
        n.length < 3 -> "Use at least 3 characters."
        n.length > 32 -> "Use at most 32 characters."
        !n.all { it.isLetterOrDigit() || it == '_' || it == '.' || it == '-' } -> "Letters, digits, . _ and - only."
        else -> null
    }

    fun passwordProblem(p: String): String? = when {
        p.length < 10 -> "Use at least 10 characters. A short sentence is easy to remember."
        p.toSet().size < 5 -> "Use more different characters."
        else -> null
    }

    /** Creates the account on this device and writes the first backup. Runs the slow hash: call off the main thread. */
    fun create(ctx: Context, name: String, password: String) {
        val salt = Crypto.random(16)
        sp.edit().putString("user", name).putString("salt", b64(salt)).putString("hash", b64(kdf(password, salt, "login"))).putBoolean("guest", false).apply()
        rememberKey(password, Crypto.random(16))
        backupNow(ctx)
    }

    fun checkPassword(password: String): Boolean {
        val salt = sp.getString("salt", null)?.let { unb64(it) } ?: return false
        val want = sp.getString("hash", null)?.let { unb64(it) } ?: return false
        return Crypto.equalsConstTime(kdf(password, salt, "login"), want)
    }

    fun signOut(ctx: Context) {
        sp.edit().clear().apply()
        backupKey = null
        runCatching { Vault.forget() }
        File(ctx.filesDir, FILE).delete()
        BackupManager(ctx).dataChanged()
    }

    // Backups are encrypted with a key made from the password and the account's backup salt. That key is
    // kept on this phone wrapped by an Android Keystore key (which never leaves the phone's secure
    // hardware), so automatic backups don't need the password again. The password itself is not stored.
    @Volatile private var backupKey: ByteArray? = null

    private fun rememberKey(password: String, salt: ByteArray) {
        val k = kdf(password, salt, "backup")
        backupKey = k
        runCatching { sp.edit().putString("bsalt", b64(salt)).putString("wrapped", b64(Vault.wrap(k))).apply() }
            .onFailure { Diag.err("account", "keystore wrap", it) }
    }

    private fun key(): ByteArray? {
        backupKey?.let { return it }
        val w = sp.getString("wrapped", null)?.let { unb64(it) } ?: return null
        return runCatching { Vault.unwrap(w) }.getOrNull()?.also { backupKey = it }
    }

    private fun backupSalt(): ByteArray? = sp.getString("bsalt", null)?.let { unb64(it) }

    val canBackUpSilently: Boolean get() = signedIn && key() != null
    fun unlockBackups(password: String): Boolean {
        if (!checkPassword(password)) return false
        rememberKey(password, backupSalt() ?: Crypto.random(16)); return true
    }

    // ---- backup -------------------------------------------------------------------------------

    /** Everything worth carrying to a new phone, as JSON. */
    private fun snapshot(ctx: Context): JSONObject {
        val o = JSONObject()
        o.put("app", "UniCosystem")
        o.put("made", System.currentTimeMillis())
        o.put("user", user)
        val prefs = JSONObject()
        val all = ctx.getSharedPreferences("uni_settings", Context.MODE_PRIVATE).all
        for ((k, v) in all) {
            if (k in deviceOnly) continue
            val e = JSONObject()
            when (v) {
                is Boolean -> e.put("t", "b").put("v", v)
                is Int -> e.put("t", "i").put("v", v)
                is Long -> e.put("t", "l").put("v", v)
                is Float -> e.put("t", "f").put("v", v.toDouble())
                is String -> e.put("t", "s").put("v", v)
                is Set<*> -> e.put("t", "S").put("v", JSONArray(v.map { it.toString() }))
                else -> continue
            }
            prefs.put(k, e)
        }
        o.put("prefs", prefs)
        val files = JSONObject()
        for (name in listOf("voice/commands.json", "voice/wake.json", "voice/remote_commands.json")) {
            val f = File(ctx.filesDir, name)
            if (f.isFile && f.length() < 4_000_000) files.put(name, f.readText())
        }
        o.put("files", files)
        return o
    }

    private fun applySnapshot(ctx: Context, o: JSONObject) {
        val prefs = o.optJSONObject("prefs") ?: JSONObject()
        val ed = ctx.getSharedPreferences("uni_settings", Context.MODE_PRIVATE).edit()
        for (k in prefs.keys()) {
            if (k in deviceOnly || k in neverRestore || k.length > 64) continue
            val e = prefs.optJSONObject(k) ?: continue
            when (e.optString("t")) {
                "b" -> ed.putBoolean(k, e.optBoolean("v"))
                "i" -> ed.putInt(k, e.optInt("v"))
                "l" -> ed.putLong(k, e.optLong("v"))
                "f" -> ed.putFloat(k, e.optDouble("v").toFloat())
                "s" -> ed.putString(k, e.optString("v"))
                "S" -> { val a = e.optJSONArray("v") ?: JSONArray(); ed.putStringSet(k, (0 until a.length()).map { a.optString(it) }.toSet()) }
            }
        }
        ed.apply()
        val files = o.optJSONObject("files") ?: JSONObject()
        for (name in files.keys()) {
            // only the names we write ourselves; never a path that climbs out of the app's folder
            if (name !in setOf("voice/commands.json", "voice/wake.json", "voice/remote_commands.json")) continue
            val f = File(ctx.filesDir, name)
            f.parentFile?.mkdirs()
            f.writeText(files.optString(name))
        }
        runCatching { com.unicosystem.app.feature.voice.RemoteVoice.reload() }
    }

    /** Encrypts [plain]. Layout: MAGIC, then a JSON header line (authenticated), then the ciphertext. */
    private fun seal(name: String, key: ByteArray, salt: ByteArray, plain: ByteArray): ByteArray {
        val iv = Crypto.random(12)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        val header = JSONObject().put("v", 1).put("user", name).put("salt", b64(salt)).put("iv", b64(iv)).put("iter", ITERATIONS).toString()
        c.updateAAD(header.toByteArray())
        val ct = c.doFinal(plain)
        return (MAGIC + "\n" + header + "\n").toByteArray() + ct
    }

    class Opened(val user: String, val json: JSONObject?)

    /** The account name in a backup, without the password (null if it isn't a backup). */
    fun peekUser(bytes: ByteArray): String? = header(bytes)?.json?.optString("user")

    private class Header(val json: JSONObject, val raw: String, val bodyAt: Int)

    private fun header(bytes: ByteArray): Header? {
        val nl = '\n'.code.toByte()
        var n1 = -1
        for (i in 0 until minOf(bytes.size, 16)) if (bytes[i] == nl) { n1 = i; break }
        if (n1 <= 0 || String(bytes, 0, n1) != MAGIC) return null
        var n2 = -1
        for (i in n1 + 1 until minOf(bytes.size, n1 + 2000)) if (bytes[i] == nl) { n2 = i; break }
        if (n2 < 0) return null
        val raw = String(bytes, n1 + 1, n2 - n1 - 1)
        val h = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        return Header(h, raw, n2 + 1)
    }

    /** Decrypts a backup with [password]. Returns null json if the password is wrong or the file is damaged. */
    fun open(bytes: ByteArray, password: String): Opened? {
        val hd = header(bytes) ?: return null
        val h = hd.json
        val iter = h.optInt("iter", ITERATIONS)
        if (iter < 10_000 || iter > 2_000_000) return null
        val salt = unb64(h.optString("salt")) ?: return null
        val iv = unb64(h.optString("iv")) ?: return null
        val key = kdf(password, salt, "backup", iter)
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            c.updateAAD(hd.raw.toByteArray())
            Opened(h.optString("user"), JSONObject(String(c.doFinal(bytes, hd.bodyAt, bytes.size - hd.bodyAt))))
        } catch (_: Throwable) { Opened(h.optString("user"), null) }
    }

    /** Writes the encrypted backup for Android's Google Drive backup (and the saved Drive file, if any). */
    fun backupNow(ctx: Context): Boolean {
        val k = key() ?: return false
        val salt = backupSalt() ?: return false
        return try {
            val bytes = seal(user, k, salt, snapshot(ctx).toString().toByteArray())
            val f = File(ctx.filesDir, FILE)
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, "backup.tmp")
            tmp.writeBytes(bytes); tmp.renameTo(f)
            BackupManager(ctx).dataChanged()
            sp.getString("drive_uri", null)?.let { u -> runCatching { writeTo(ctx, Uri.parse(u), bytes) } }
            sp.edit().putLong("last", System.currentTimeMillis()).apply()
            true
        } catch (t: Throwable) { Diag.err("account", "backup", t); false }
    }

    /** Saves the backup into a file the user picked (Google Drive in the picker) and keeps updating it. */
    fun saveTo(ctx: Context, uri: Uri): Boolean {
        val k = key() ?: return false
        val salt = backupSalt() ?: return false
        return try {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            writeTo(ctx, uri, seal(user, k, salt, snapshot(ctx).toString().toByteArray()))
            sp.edit().putString("drive_uri", uri.toString()).putLong("last", System.currentTimeMillis()).apply()
            true
        } catch (t: Throwable) { Diag.err("account", "save to drive", t); false }
    }

    private fun writeTo(ctx: Context, uri: Uri, bytes: ByteArray) {
        ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
    }

    val hasDriveFile: Boolean get() = sp.getString("drive_uri", null) != null

    /** The backup Android restored from Google Drive when the app was installed (fresh install). */
    fun restoredBackup(ctx: Context): ByteArray? {
        if (signedIn) return null
        val f = File(ctx.filesDir, FILE)
        return if (f.isFile && f.length() in 16..50_000_000) f.readBytes() else null
    }

    fun readUri(ctx: Context, uri: Uri): ByteArray? = runCatching {
        ctx.contentResolver.openInputStream(uri)!!.use { s -> s.readBytes().takeIf { it.size <= 50_000_000 } }
    }.getOrNull()

    /** Signs in from a backup: checks the password, restores everything, and keeps the account. */
    fun signInFrom(ctx: Context, bytes: ByteArray, password: String): String? {
        val o = open(bytes, password) ?: return "That isn't a UniCosystem backup."
        val json = o.json ?: return "Wrong password for ${o.user}."
        applySnapshot(ctx, json)
        val salt = Crypto.random(16)
        sp.edit().putString("user", o.user).putString("salt", b64(salt)).putString("hash", b64(kdf(password, salt, "login"))).putBoolean("guest", false).apply()
        // keep using the backup's own salt, so the same password keeps opening future backups
        val bsalt = header(bytes)?.json?.optString("salt")?.let { unb64(it) } ?: Crypto.random(16)
        rememberKey(password, bsalt)
        backupNow(ctx)
        return null
    }

    /** The app went to the background: back up if it's on and the last one is a few hours old. */
    fun autoBackup(ctx: Context) {
        if (!::sp.isInitialized || !signedIn || !com.unicosystem.app.core.Prefs.bool("acct_auto", true)) return
        if (System.currentTimeMillis() - lastBackup < 3 * 3600_000L) return
        val app = ctx.applicationContext
        Thread { if (canBackUpSilently) backupNow(app) }.start()
    }

    // ---- helpers ------------------------------------------------------------------------------

    private fun kdf(password: String, salt: ByteArray, purpose: String, iter: Int = ITERATIONS): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt + purpose.toByteArray(), iter, 256)
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded } finally { spec.clearPassword() }
    }

    private fun b64(b: ByteArray) = android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP)
    private fun unb64(s: String): ByteArray? = runCatching { android.util.Base64.decode(s, android.util.Base64.NO_WRAP) }.getOrNull()
}
