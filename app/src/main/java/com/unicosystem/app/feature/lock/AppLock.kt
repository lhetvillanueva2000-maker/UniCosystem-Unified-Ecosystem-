package com.unicosystem.app.feature.lock

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import com.unicosystem.app.core.crypto.Crypto
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * The app lock. One secret, one of three kinds: a PIN (4+ digits), a password (15+ characters)
 * or a pattern drawn once or twice in a row ("stacked"). A fingerprint or face can open it too,
 * but only on top of the secret, never instead of it.
 *
 * The secret is never stored: only a salted PBKDF2-SHA256 hash, in its own preferences file that is
 * excluded from backups. Wrong attempts are rate limited and the wait survives a restart.
 */
object AppLock {
    enum class Kind { NONE, PIN, PASSWORD, PATTERN }

    const val MIN_PIN = 4
    const val MIN_PASSWORD = 15
    const val MIN_PATTERN_DOTS = 4
    private const val ITERATIONS = 60_000
    private const val FREE_TRIES = 5

    private lateinit var sp: SharedPreferences
    /** Wall-clock-independent time of the last unlock (elapsedRealtime), 0 = locked since start. */
    @Volatile private var unlockedAt = 0L
    @Volatile var locked = true
        private set

    fun init(ctx: Context) {
        if (::sp.isInitialized) return
        sp = ctx.applicationContext.getSharedPreferences("uni_lock", Context.MODE_PRIVATE)
    }

    val kind: Kind get() = runCatching { Kind.valueOf(sp.getString("kind", "NONE")!!) }.getOrDefault(Kind.NONE)
    val enabled: Boolean get() = kind != Kind.NONE

    /** 1 or 2 patterns drawn one after the other. */
    val patternLayers: Int get() = sp.getInt("layers", 1)

    var biometrics: Boolean
        get() = sp.getBoolean("bio", false)
        set(v) = sp.edit().putBoolean("bio", v).apply()

    /** How long the unlock animation plays before the app can be touched, in ms (0–2000). */
    var unlockAnimMs: Int
        get() = sp.getInt("anim", 600)
        set(v) = sp.edit().putInt("anim", v.coerceIn(0, 2000)).apply()

    /** Lock again after the app has been in the background this long, in seconds (0 = at once). */
    var relockAfterSec: Int
        get() = sp.getInt("relock", 0)
        set(v) = sp.edit().putInt("relock", v).apply()

    // ---- checking -----------------------------------------------------------------------------

    /** Should the lock screen show now? Called when the main screen comes to the front. */
    fun needsUnlock(): Boolean {
        if (!enabled) { locked = false; return false }
        if (!locked) return false
        return true
    }

    /** The app went to the background: start the relock timer. */
    fun onBackground() {
        if (!enabled || locked) return
        backgroundAt = SystemClock.elapsedRealtime()
    }

    @Volatile private var backgroundAt = 0L

    /** The app came back: lock again if it was away long enough. */
    fun onForeground() {
        if (!enabled) return
        val now = SystemClock.elapsedRealtime()
        val away = if (backgroundAt == 0L) 0L else now - backgroundAt
        backgroundAt = 0L
        if (now < holdUntil) { holdUntil = 0L; return }   // back from our own file picker
        if (away > 0 && away >= relockAfterSec * 1000L) locked = true
    }

    @Volatile private var holdUntil = 0L

    /** About to open a system picker for the app itself: coming back within 5 minutes doesn't relock. */
    fun expectReturn() { holdUntil = SystemClock.elapsedRealtime() + 5 * 60_000L }

    fun lockNow() { if (enabled) locked = true }

    /** Milliseconds until the next try is allowed (0 = now). */
    fun waitMs(): Long {
        val until = sp.getLong("wait_until", 0L)
        val now = System.currentTimeMillis()
        // the clock moved backwards: don't let that unlock early, but don't wait forever either
        if (until - now > 15 * 60_000L) { sp.edit().putLong("wait_until", now + 60_000L).apply(); return 60_000L }
        return (until - now).coerceAtLeast(0L)
    }

    val failures: Int get() = sp.getInt("fails", 0)

    /** Checks [secret]. A wrong answer costs a try; from the 6th wrong try the waits grow. */
    fun check(secret: String): Boolean {
        if (!enabled) return true
        if (waitMs() > 0) return false
        val ok = matches(secret)
        if (ok) {
            sp.edit().putInt("fails", 0).putLong("wait_until", 0L).apply()
            unlocked()
        } else {
            val f = failures + 1
            val e = sp.edit().putInt("fails", f)
            if (f >= FREE_TRIES) {
                val step = (f - FREE_TRIES).coerceAtMost(6)
                e.putLong("wait_until", System.currentTimeMillis() + 30_000L * (1L shl step))   // 30 s … 32 min
            }
            e.apply()
        }
        return ok
    }

    /** A fingerprint or face was accepted by Android's own prompt. */
    fun unlockedByBiometrics() {
        if (!biometrics) return
        unlocked()
    }

    private fun unlocked() { locked = false; unlockedAt = SystemClock.elapsedRealtime() }

    /** For confirming the current secret before changing it (does not unlock or count tries twice). */
    fun verify(secret: String): Boolean = check(secret)

    // ---- setting ------------------------------------------------------------------------------

    /** Why [secret] can't be used for [k], or null when it is fine. */
    fun problem(k: Kind, secret: String, layers: Int = 1): String? = when (k) {
        Kind.NONE -> null
        Kind.PIN -> when {
            secret.length < MIN_PIN -> "Use at least $MIN_PIN digits."
            !secret.all { it.isDigit() } -> "A PIN is digits only."
            secret.toSet().size == 1 -> "Don't use the same digit over and over."
            "0123456789".contains(secret) || "9876543210".contains(secret) -> "Don't use a run of digits like 1234."
            else -> null
        }
        Kind.PASSWORD -> when {
            secret.length < MIN_PASSWORD -> "Use at least $MIN_PASSWORD characters. A short sentence works well."
            secret.isBlank() -> "Use letters, not just spaces."
            secret.toSet().size < 5 -> "Use more different characters."
            else -> null
        }
        Kind.PATTERN -> {
            val parts = secret.split('|')
            when {
                parts.size != layers -> "Draw ${if (layers == 2) "both patterns" else "the pattern"}."
                parts.any { it.split('-').size < MIN_PATTERN_DOTS } -> "Connect at least $MIN_PATTERN_DOTS dots in each pattern."
                else -> null
            }
        }
    }

    fun set(k: Kind, secret: String, layers: Int = 1) {
        if (k == Kind.NONE) { clear(); return }
        val salt = Crypto.random(16)
        val hash = derive(secret, salt)
        sp.edit()
            .putString("kind", k.name)
            .putInt("layers", if (k == Kind.PATTERN) layers.coerceIn(1, 2) else 1)
            .putString("salt", salt.toB64())
            .putString("hash", hash.toB64())
            .putInt("fails", 0).putLong("wait_until", 0L)
            .apply()
        unlocked()
    }

    fun clear() {
        sp.edit().remove("kind").remove("salt").remove("hash").remove("layers").putBoolean("bio", false).putInt("fails", 0).putLong("wait_until", 0L).apply()
        locked = false
    }

    private fun matches(secret: String): Boolean {
        val salt = sp.getString("salt", null)?.fromB64() ?: return false
        val want = sp.getString("hash", null)?.fromB64() ?: return false
        return Crypto.equalsConstTime(derive(secret, salt), want)
    }

    private fun derive(secret: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(secret.toCharArray(), salt, ITERATIONS, 256)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally { spec.clearPassword() }
    }

    private fun ByteArray.toB64(): String = android.util.Base64.encodeToString(this, android.util.Base64.NO_WRAP)
    private fun String.fromB64(): ByteArray? = runCatching { android.util.Base64.decode(this, android.util.Base64.NO_WRAP) }.getOrNull()
}
