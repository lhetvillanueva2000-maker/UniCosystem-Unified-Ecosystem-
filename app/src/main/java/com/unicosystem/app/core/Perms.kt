package com.unicosystem.app.core

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/** Permission / special-access checks and the intents that open the right Settings pages. */
object Perms {
    fun canOverlay(c: Context) = Settings.canDrawOverlays(c)

    fun accessibilityOn(c: Context): Boolean {
        val v = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(c, com.unicosystem.app.service.UniAccessibilityService::class.java).flattenToString()
        return v.split(":").any { it.equals(me, true) || it.endsWith("UniAccessibilityService") && it.startsWith(c.packageName) }
    }

    fun notificationListenerOn(c: Context): Boolean {
        val v = Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners") ?: return false
        return v.contains(c.packageName)
    }

    fun camera(c: Context) = c.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    fun postNotifications(c: Context): Boolean =
        Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun phoneState(c: Context) = c.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

    fun answerCalls(c: Context) = c.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED

    fun batteryUnrestricted(c: Context): Boolean {
        val pm = c.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(c.packageName)
    }

    fun mediaImages(c: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 33) c.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
        else c.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    fun fullScreenIntent(c: Context): Boolean {
        if (Build.VERSION.SDK_INT < 34) return true
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return nm.canUseFullScreenIntent()
    }

    // ---- intents -------------------------------------------------------------------------

    private fun launch(c: Context, i: Intent) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { c.startActivity(i) } catch (t: Throwable) {
            try { c.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Throwable) {}
        }
    }

    fun openOverlay(c: Context) = launch(c, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${c.packageName}")))
    fun openAccessibility(c: Context) = launch(c, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    fun openNotificationListener(c: Context) = launch(c, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    fun openAppDetails(c: Context) = launch(c, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}")))
    fun openBatteryExemption(c: Context) = launch(
        c, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${c.packageName}"))
    )
    fun openFullScreenIntent(c: Context) {
        if (Build.VERSION.SDK_INT >= 34)
            launch(c, Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${c.packageName}")))
    }
    fun openInstallUnknown(c: Context) = launch(c, Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")))
}
