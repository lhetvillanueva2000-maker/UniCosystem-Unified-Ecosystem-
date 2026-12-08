package com.unicosystem.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Notif
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.net.Pairing
import com.unicosystem.app.core.shizuku.Priv

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        com.unicosystem.app.core.Power.init(this)
        Pairing.init(this)
        Notif.init(this)
        Priv.init(this)
        com.unicosystem.app.feature.lock.AppLock.init(this)
        com.unicosystem.app.feature.account.Account.init(this)
        com.unicosystem.app.feature.account.DevMode.init(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) {
                if (started == 0) com.unicosystem.app.feature.lock.AppLock.onForeground()
                started++
            }
            override fun onActivityStopped(a: Activity) {
                started = (started - 1).coerceAtLeast(0)
                if (started == 0) {
                    com.unicosystem.app.feature.lock.AppLock.onBackground()
                    com.unicosystem.app.feature.account.Account.autoBackup(a)
                }
            }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
        Diag.log("app", "UniCosystem ${BuildInfo.VERSION} starting")
    }

    companion object {
        @Volatile private var started = 0
        /** True while one of our screens is visible (lets us open the transfer ring without overlay permission). */
        val inForeground: Boolean get() = started > 0
    }
}

object BuildInfo {
    const val VERSION = "2.3.0"
}
