package com.unicosystem.app.feature.screen

import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.view.Gravity
import android.view.MotionEvent
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.dpi
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.label

/** The floating remote-screen window: title bar (drag), video, navigation keys, resize corner. */
class ViewerWindow(ctx: Context, title: String, private val controlOn: Boolean) : LinearLayout(ctx) {
    interface Listener {
        fun onSurface(st: SurfaceTexture)
        fun onSurfaceGone()
        fun onTouch(ev: MotionEvent, w: Int, h: Int)
        fun onNav(which: Int)
        fun onFiles()
        fun onClose()
        fun onMove(dx: Int, dy: Int)
        fun onResize(newWidth: Int)
    }

    var listener: Listener? = null
    private val texture = TextureView(ctx)
    private var rw = 1080
    private var rh = 2340
    private val videoBox: FrameLayout

    init {
        orientation = VERTICAL
        val bg = GlassPanel(ctx).apply { cornerDp = 24f; density = 2f }
        // everything lives inside one rounded glass container
        val col = LinearLayout(ctx).apply { orientation = VERTICAL }
        bg.addView(col, FrameLayout.LayoutParams(-1, -2))

        // title bar
        val bar = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(14.dpi, 0, 6.dpi, 0) }
        bar.addView(ctx.label(title, 13.5f, Theme.TEXT, Theme.medium), LayoutParams(0, -2, 1f))
        if (Prefs_files()) bar.addView(btn(ctx, Icon.FILES) { listener?.onFiles() }, LayoutParams(40.dpi, 40.dpi))
        bar.addView(btn(ctx, Icon.CLOSE) { listener?.onClose() }, LayoutParams(40.dpi, 40.dpi))
        col.addView(bar, LayoutParams(-1, 42.dpi))
        attachDrag(bar)

        videoBox = FrameLayout(ctx)
        videoBox.clipToOutline = true
        videoBox.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, 14f.dp) }
        }
        videoBox.addView(texture, FrameLayout.LayoutParams(-1, -1))
        col.addView(videoBox, LayoutParams(-1, 0).also { it.setMargins(8.dpi, 0, 8.dpi, 0) })

        if (controlOn) {
            val nav = LinearLayout(ctx).apply { gravity = Gravity.CENTER }
            nav.addView(btn(ctx, Icon.BACK) { listener?.onNav(InputInjector.NAV_BACK) }, LayoutParams(0, 42.dpi, 1f))
            nav.addView(btn(ctx, Icon.SQUARE) { listener?.onNav(InputInjector.NAV_HOME) }, LayoutParams(0, 42.dpi, 1f))
            nav.addView(btn(ctx, Icon.RECENTS) { listener?.onNav(InputInjector.NAV_RECENTS) }, LayoutParams(0, 42.dpi, 1f))
            nav.addView(btn(ctx, Icon.BELL) { listener?.onNav(InputInjector.NAV_NOTIFICATIONS) }, LayoutParams(0, 42.dpi, 1f))
            col.addView(nav, LayoutParams(-1, 44.dpi))
        } else col.addView(View(ctx), LayoutParams(-1, 8.dpi))

        addView(bg, LayoutParams(-1, -2))

        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { listener?.onSurface(st) }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { listener?.onSurfaceGone(); return false }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }
        texture.setOnTouchListener { v, ev ->
            if (controlOn) listener?.onTouch(ev, v.width, v.height)
            true
        }
        // resize with a two-finger-free corner grip drawn on the bar's far edge
        addView(CornerGrip(ctx), LayoutParams(-1, 18.dpi))
    }

    private fun Prefs_files() = com.unicosystem.app.core.Prefs.moduleOn(com.unicosystem.app.core.Prefs.Module.FILES, true)

    fun setRemoteSize(w: Int, h: Int) {
        rw = w; rh = h
        videoBox.requestLayout()
        requestLayout()
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        // keep the video's aspect ratio whatever the window width is
        val width = MeasureSpec.getSize(wSpec)
        val videoW = width - 16.dpi - 0
        val videoH = (videoW.toFloat() * rh / rw).toInt()
        val lp = videoBox.layoutParams
        if (lp.height != videoH) { lp.height = videoH; videoBox.layoutParams = lp }
        super.onMeasure(wSpec, hSpec)
    }

    private fun btn(ctx: Context, icon: Icon, click: () -> Unit): View {
        val v = IconView(ctx, icon, Theme.TEXT, 20f)
        v.setOnClickListener { click() }
        return v
    }

    private fun attachDrag(v: View) {
        var lx = 0f; var ly = 0f
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lx = e.rawX; ly = e.rawY; true }
                MotionEvent.ACTION_MOVE -> {
                    listener?.onMove((e.rawX - lx).toInt(), (e.rawY - ly).toInt()); lx = e.rawX; ly = e.rawY; true
                }
                else -> true
            }
        }
    }

    /** Drag the little grip at the bottom to resize the window. */
    private inner class CornerGrip(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Theme.withAlpha(Theme.WHITE, 0.35f) }
        private var startX = 0f
        private var startW = 0
        override fun onDraw(cv: Canvas) {
            cv.drawRoundRect(width / 2f - 22f.dp, height / 2f - 2f.dp, width / 2f + 22f.dp, height / 2f + 2f.dp, 2f.dp, 2f.dp, p)
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { startX = e.rawX; startW = this@ViewerWindow.width; return true }
                MotionEvent.ACTION_MOVE -> { listener?.onResize(startW + (e.rawX - startX).toInt() * 2); return true }
            }
            return true
        }
    }
}
