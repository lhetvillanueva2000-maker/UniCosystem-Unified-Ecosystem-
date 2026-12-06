package com.unicosystem.app

import android.app.Application
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Notif
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.net.Pairing
import com.unicosystem.app.core.shizuku.Priv

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Pairing.init(this)
        Notif.init(this)
        Priv.init(this)
        Diag.log("app", "UniCosystem ${BuildInfo.VERSION} starting")
    }
}

object BuildInfo {
    const val VERSION = "1.0.0"
}
