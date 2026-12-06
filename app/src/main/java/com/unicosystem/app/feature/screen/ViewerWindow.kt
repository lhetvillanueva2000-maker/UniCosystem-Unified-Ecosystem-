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
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.dp
import com.unicosystem.app.core.dpi
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.label

/**
 * The floating remote-screen window: title bar (drag, fit, snap, tile, files, close), video,
 * navigation keys and a resize grip.
 */
class ViewerWindow(
    ctx: Context,
    title: String,
    private val controlOn: Boolean,
    /** Custom buttons under the video (icon, code passed to [Listener.onNav]); null = Back/Home/Recents/Notifications. */
    navItems: List<Pair<Icon, Int>>? = null,
    showFiles: Boolean = true
) : LinearLayout(ctx) {
    interface Listener {
        fun onSurface(st: SurfaceTexture)
        fun onSurfaceGone()
        fun onTouch(ev: MotionEvent, w: Int, h: Int)
        fun onNav(which: Int)
        fun onFiles()
        fun onClose()
        fun onMove(dx: Int, dy: Int)
        fun onResize(newWidth: Int)
        fun onFitWidth()
        fun onSnap()
        fun onTile()
        /** This window is the one being used (does not move it). */
        fun onFocus()
        /** Bring this window in front of the other viewer windows (title bar tap / drag end). */
        fun onRaise() {}
        /** The title bar was let go after a drag (app windows use this to detect "dragged off the edge"). */
        fun onDragEnd() {}
    }

    /**
     * Set just before the window is removed and re-added to bring it to the front: the video
     * surface is then kept alive across the re-attach instead of being destroyed (no black flash,
     * no decoder restart).
     */
    var keepSurface = false
    private var keptTexture: SurfaceTexture? = null

    var listener: Listener? = null
    private val texture = TextureView(ctx)
    private var rw = 1080
    private var rh = 2340
    private val videoBox: FrameLayout
    private val bar: LinearLayout
    private val navRow: View
    private val grip: View
    private val statsView: TextView = ctx.label("", 10.5f, Theme.TEXT3)
    private val statusView: TextView = ctx.label("", 12.5f, Theme.TEXT, Theme.medium, Gravity.CENTER)
    private val tileBtn: View

    init {
        orientation = VERTICAL
        val bg = GlassPanel(ctx).apply { cornerDp = 22f; density = 2f }
        val col = LinearLayout(ctx).apply { orientation = VERTICAL }
        bg.addView(col, FrameLayout.LayoutParams(-1, -2))

        // title bar
        bar = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(12.dpi, 0, 4.dpi, 0) }
        val titles = LinearLayout(ctx).apply { orientation = VERTICAL }
        titles.addView(ctx.label(title, 13f, Theme.TEXT, Theme.medium).also { it.maxLines = 1; it.ellipsize = android.text.TextUtils.TruncateAt.END })
        titles.addView(statsView)
        bar.addView(titles, LayoutParams(0, -2, 1f))
        bar.addView(btn(ctx, Icon.EXPAND) { listener?.onFitWidth() }, LayoutParams(34.dpi, 36.dpi))
        bar.addView(btn(ctx, Icon.SNAP) { listener?.onSnap() }, LayoutParams(34.dpi, 36.dpi))
        tileBtn = btn(ctx, Icon.GRID) { listener?.onTile() }
        tileBtn.visibility = GONE
        bar.addView(tileBtn, LayoutParams(34.dpi, 36.dpi))
        if (showFiles && Prefs.moduleOn(Prefs.Module.FILES, true)) bar.addView(btn(ctx, Icon.FILES) { listener?.onFiles() }, LayoutParams(34.dpi, 36.dpi))
        bar.addView(btn(ctx, Icon.CLOSE) { listener?.onClose() }, LayoutParams(36.dpi, 36.dpi))
        col.addView(bar, LayoutParams(-1, 40.dpi))
        attachDrag(bar)

        videoBox = FrameLayout(ctx)
        videoBox.clipToOutline = true
        videoBox.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, 12f.dp) }
        }
        videoBox.setBackgroundColor(0xFF000000.toInt())
        videoBox.addView(texture, FrameLayout.LayoutParams(-1, -1))
        statusView.visibility = GONE
        statusView.setPadding(16.dpi, 0, 16.dpi, 0)
        videoBox.addView(statusView, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        col.addView(videoBox, LayoutParams(-1, 0).also { it.setMargins(SIDE.dpi, 0, SIDE.dpi, 0) })

        if (controlOn) {
            val nav = LinearLayout(ctx).apply { gravity = Gravity.CENTER }
            val items = navItems ?: listOf(Icon.BACK to InputInjector.NAV_BACK, Icon.SQUARE to InputInjector.NAV_HOME,
                Icon.RECENTS to InputInjector.NAV_RECENTS, Icon.BELL to InputInjector.NAV_NOTIFICATIONS)
            for ((icon, code) in items) nav.addView(btn(ctx, icon) { listener?.onNav(code) }, LayoutParams(0, 38.dpi, 1f))
            col.addView(nav, LayoutParams(-1, 40.dpi))
            navRow = nav
        } else {
            navRow = View(ctx)
            col.addView(navRow, LayoutParams(-1, 8.dpi))
        }

        addView(bg, LayoutParams(-1, -2))

        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { listener?.onSurface(st) }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                if (keepSurface) { keptTexture = st; return false }
                listener?.onSurfaceGone()
                return true
            }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }
        // Touching the video only sends the touch. It must never re-add the window: that would
        // destroy the video surface (black flash) and cancel the gesture being made.
        texture.setOnTouchListener { v, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) listener?.onFocus()
            if (controlOn) listener?.onTouch(ev, v.width, v.height)
            true
        }
        grip = CornerGrip(ctx)
        addView(grip, LayoutParams(-1, 16.dpi))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val kept = keptTexture ?: return
        keptTexture = null
        keepSurface = false
        try {
            if (texture.surfaceTexture !== kept) texture.setSurfaceTexture(kept)
        } catch (t: Throwable) {
            // could not hand the old surface back: let the viewer start over on a fresh one
            listener?.onSurfaceGone()
            try { kept.release() } catch (_: Throwable) {}
        }
    }

    fun setRemoteSize(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        rw = w; rh = h
        videoBox.requestLayout()
        requestLayout()
    }

    /** Everything that is not video, in px (title bar, nav row, grip). */
    fun chromeHeight(): Int = 40.dpi + (if (controlOn) 40.dpi else 8.dpi) + 16.dpi
    fun sidePadding(): Int = (SIDE * 2).dpi

    fun setStatus(s: String?) {
        post {
            statusView.text = s ?: ""
            statusView.visibility = if (s.isNullOrEmpty()) GONE else VISIBLE
        }
    }

    fun setStats(framesPerSec: Int, dropped: Int) {
        post { statsView.text = if (dropped > 0) "$framesPerSec fps · $dropped dropped" else "$framesPerSec fps" }
    }

    fun setTileVisible(on: Boolean) { post { tileBtn.visibility = if (on) VISIBLE else GONE } }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        // keep the video's aspect ratio whatever the window width is
        val width = MeasureSpec.getSize(wSpec)
        val videoW = width - sidePadding()
        val videoH = (videoW.toFloat() * rh / rw).toInt()
        val lp = videoBox.layoutParams
        if (lp.height != videoH) { lp.height = videoH; videoBox.layoutParams = lp }
        super.onMeasure(wSpec, hSpec)
    }

    private fun btn(ctx: Context, icon: Icon, click: () -> Unit): View {
        val v = IconView(ctx, icon, Theme.TEXT, 18f)
        v.setOnClickListener { click() }
        return v
    }

    private fun attachDrag(v: View) {
        var lx = 0f; var ly = 0f
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lx = e.rawX; ly = e.rawY; listener?.onFocus(); true }
                MotionEvent.ACTION_MOVE -> {
                    listener?.onMove((e.rawX - lx).toInt(), (e.rawY - ly).toInt()); lx = e.rawX; ly = e.rawY; true
                }
                // raise only once the finger is up, so the drag itself is never interrupted
                MotionEvent.ACTION_UP -> { listener?.onRaise(); listener?.onDragEnd(); true }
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
            cv.drawRoundRect(width / 2f - 20f.dp, height / 2f - 2f.dp, width / 2f + 20f.dp, height / 2f + 2f.dp, 2f.dp, 2f.dp, p)
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { startX = e.rawX; startW = this@ViewerWindow.width; return true }
                MotionEvent.ACTION_MOVE -> { listener?.onResize(startW + (e.rawX - startX).toInt() * 2); return true }
            }
            return true
        }
    }

    companion object {
        private const val SIDE = 6
    }
}
