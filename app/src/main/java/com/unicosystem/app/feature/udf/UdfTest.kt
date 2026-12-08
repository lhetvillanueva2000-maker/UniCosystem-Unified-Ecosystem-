package com.unicosystem.app.feature.udf

import android.app.Activity
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.widget.Toast
import com.unicosystem.app.core.Ui
import com.unicosystem.app.feature.island.ExternalIsland
import com.unicosystem.app.feature.island.IslandController

/**
 * "Test it" while the phone is unlocked: shows the target where it will sit on the lock screen and
 * runs Android's own biometric check (your face, or your finger), then reports the result on the
 * island you use (UniCosystem's own, or the external island app it relays to).
 */
object UdfTest {
    private var cancel: CancellationSignal? = null

    fun run(act: Activity) {
        cancel?.cancel()
        val overlay = UdfOverlay.show(test = true)
        if (!overlay) report(act, "Fingerprint target", "Turn on UniCosystem in Accessibility so the target can sit on the real lock screen")
        val fp = UdfOverlay.target
        fp?.setState(FingerprintView.State.SCAN)

        val hasFace = act.packageManager.hasSystemFeature(PackageManager.FEATURE_FACE)
        val bm = act.getSystemService(BiometricManager::class.java)
        val can = bm?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) ?: BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE
        if (can != BiometricManager.BIOMETRIC_SUCCESS) {
            fp?.playFail("No face or fingerprint")
            report(act, "Face scan unavailable", when (can) {
                BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> "Set up face unlock or a fingerprint in Android's settings first"
                else -> "This phone doesn't offer a face or fingerprint check to apps"
            })
            endSoon(); return
        }
        val c = CancellationSignal()
        cancel = c
        val prompt = BiometricPrompt.Builder(act)
            .setTitle("Test the fingerprint target")
            .setSubtitle(if (hasFace) "Look at the screen to scan your face (or use your finger)" else "Use your finger or face")
            .setDescription("Target at ${UdfConfig.xPct}% across, ${UdfConfig.yPct}% down")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
            .setNegativeButton("Stop test", act.mainExecutor) { _, _ -> c.cancel() }
            .setConfirmationRequired(false)
            .build()
        prompt.authenticate(c, act.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) {
                fp?.playOk()
                report(act, "Scan passed ✓", if (hasFace) "Face (or finger) recognised. On the lock screen the target unlocks once this passes" else "Recognised. The target is ready")
                endSoon()
            }
            override fun onAuthenticationFailed() {
                fp?.playFail("Not recognised")
                report(act, "Not recognised", "Try again: the scan is still running")
            }
            override fun onAuthenticationError(code: Int, msg: CharSequence) {
                fp?.playFail(null)
                val canceled = code == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED || code == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                report(act, if (canceled) "Test stopped" else "Scan failed", if (canceled) "The target is hidden again" else msg.toString())
                endSoon()
            }
        })
    }

    private fun endSoon() {
        cancel = null
        Ui.postDelayed(2600) { UdfOverlay.hide() }
    }

    private fun report(act: Activity, title: String, sub: String) {
        if (IslandController.isStarted || ExternalIsland.on) IslandController.eco(title, sub)
        else Toast.makeText(act, "$title. $sub", Toast.LENGTH_LONG).show()
    }
}
