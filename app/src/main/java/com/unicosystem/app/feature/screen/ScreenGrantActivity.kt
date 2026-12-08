package com.unicosystem.app.feature.screen

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.view.Gravity
import com.unicosystem.app.core.Perms
import com.unicosystem.app.core.shizuku.Priv
import com.unicosystem.app.service.UniAccessibilityService
import com.unicosystem.app.ui.OverlayActivity
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.body
import com.unicosystem.app.ui.kit.caption
import com.unicosystem.app.ui.kit.heading
import com.unicosystem.app.ui.kit.hbox

/** Asks the user before anything is shared, then runs the system screen-capture consent. */
class ScreenGrantActivity : OverlayActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        dismissOnScrim = false
        guardTaps()
        val req = ScreenHost.pending
        if (req == null) { finish(); return }
        if (intent.getBooleanExtra(EXTRA_AUTO, false) && req.auto && AlwaysAccept.on) {
            // Always accept: no prompt of ours. Android's own question still shows unless Shizuku let us skip it.
            root.alpha = 0f
            askSystem()
            return
        }
        body.add(heading("Share your screen?"), bottom = 8)
        body.add(body("${req.link.peerName} wants to see your screen" + if (req.control) " and control it with touch." else "."), bottom = 6)
        val tier = when {
            !req.control -> "View only."
            Priv.isReady -> "Touch control: full (Shizuku is running)."
            UniAccessibilityService.available -> "Touch control: taps and swipes (Accessibility). Start Shizuku for live dragging."
            else -> "Touch control is not set up on this device, so it will be view only. Turn on Accessibility or Shizuku in Setup."
        }
        body.add(caption(tier), bottom = 20)
        val row = hbox()
        row.add(GlassButton(this, "Decline") { ScreenHost.deny(); finish() }, w = 0, weight = 1f, right = 10)
        row.add(GlassButton(this, "Allow", primary = true) { askSystem() }, w = 0, weight = 1f)
        body.add(row)
    }

    companion object { const val EXTRA_AUTO = "auto" }

    private fun askSystem() {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val i = if (android.os.Build.VERSION.SDK_INT >= 34) mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        else mpm.createScreenCaptureIntent()
        startActivityForResult(i, 77)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 77) {
            if (resultCode == RESULT_OK && data != null) ScreenHost.approve(resultCode, data) else ScreenHost.deny()
            finish()
        }
    }
}
