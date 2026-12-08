package com.unicosystem.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.unicosystem.app.core.Prefs

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        // exported for the system's boot broadcast: ignore anything else another app might send
        if (i.action != Intent.ACTION_BOOT_COMPLETED && i.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        Prefs.init(ctx)
        if (Prefs.bool("hubEnabled", true) && Prefs.bool("autostart", true)) EcosystemService.start(ctx)
    }
}
