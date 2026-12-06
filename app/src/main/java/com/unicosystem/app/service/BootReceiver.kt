package com.unicosystem.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.unicosystem.app.core.Prefs

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        Prefs.init(ctx)
        if (Prefs.bool("hubEnabled", true) && Prefs.bool("autostart", true)) EcosystemService.start(ctx)
    }
}
