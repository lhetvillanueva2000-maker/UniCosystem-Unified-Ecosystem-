package com.unicosystem.app.feature.gestures

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.Toast
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.Prefs

/** Full-screen "Experimental Lab": the complete AirGesture Studio, running offline. */
class AirLabActivity : Activity() {
    private var web: WebView? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setDecorFitsSystemWindows(true)
        if (!Perms.camera(this)) requestPermissions(arrayOf(Manifest.permission.CAMERA), 41) else load()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        if (code == 41 && res.isNotEmpty() && res[0] == PackageManager.PERMISSION_GRANTED) load()
        else { Toast.makeText(this, "Camera permission is needed for air gestures", Toast.LENGTH_LONG).show(); finish() }
    }

    private fun load() {
        val wv = WebView(this)
        AirWeb.setup(this, wv, AirBridge())
        val root = FrameLayout(this)
        root.setBackgroundColor(0xFF04060F.toInt())
        root.addView(wv, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        web = wv
        val perf = when (Prefs.int("air_latency", 0)) { 1 -> "high"; 2 -> "low"; else -> "balanced" }
        wv.loadUrl(AirWeb.url("lab.html", "autostart=1&perf=$perf"))
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val w = web
        if (w != null && w.canGoBack()) w.goBack() else finish()
    }

    override fun onPause() { web?.onPause(); super.onPause() }
    override fun onResume() { super.onResume(); web?.onResume() }

    override fun onDestroy() {
        web?.let { (it.parent as? FrameLayout)?.removeView(it); it.destroy() }
        web = null
        super.onDestroy()
    }
}
