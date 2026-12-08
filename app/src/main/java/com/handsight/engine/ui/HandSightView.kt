package com.handsight.engine.ui

import android.content.Context
import android.graphics.Color
import android.graphics.RectF
import android.util.AttributeSet
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import com.handsight.engine.HandSightEngine
import com.handsight.engine.core.FitMode
import kotlin.math.roundToInt

/**
 * Camera view for the HandSight engine: an enhanced GPU-rendered camera surface plus the 120 Hz skeleton overlay.
 * Usable from XML: <com.handsight.engine.ui.HandSightView android:layout_width="match_parent" android:layout_height="match_parent"/>
 * The camera image keeps its aspect ratio (Fit = whole frame visible, Fill = crop to fill).
 */
class HandSightView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs), SurfaceHolder.Callback {

    val surfaceView = SurfaceView(context)
    val overlay = HandOverlayView(context)
    private var engine: HandSightEngine? = null
    private var frameW = 0
    private var frameH = 0
    /** Where the camera image is drawn inside this view (px). Normalized hand coordinates map into this rect. */
    val contentRect = RectF()

    init {
        setBackgroundColor(Color.BLACK)
        addView(surfaceView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(overlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        surfaceView.holder.addCallback(this)
    }

    internal fun bind(e: HandSightEngine) {
        engine = e; overlay.engine = e
        val h = surfaceView.holder
        if (h.surface != null && h.surface.isValid) e.setDisplaySurface(h.surface, surfaceView.width, surfaceView.height)
    }

    internal fun unbind() {
        engine?.setDisplaySurface(null, 0, 0)
        engine = null; overlay.engine = null
    }

    /** Called by the engine (main thread) when the camera frame size or quality level changes. */
    internal fun setFrameSize(w: Int, h: Int, bufferW: Int, bufferH: Int) {
        val changed = w != frameW || h != frameH
        frameW = w; frameH = h
        surfaceView.holder.setFixedSize(bufferW.coerceAtLeast(2), bufferH.coerceAtLeast(2))
        if (changed) requestLayout()
    }

    internal fun onCameraInfo(front: Boolean) { overlay.invalidate() }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec); val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        computeRect(w, h)
        val cw = MeasureSpec.makeMeasureSpec(contentRect.width().roundToInt().coerceAtLeast(1), MeasureSpec.EXACTLY)
        val ch = MeasureSpec.makeMeasureSpec(contentRect.height().roundToInt().coerceAtLeast(1), MeasureSpec.EXACTLY)
        surfaceView.measure(cw, ch); overlay.measure(cw, ch)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        computeRect(right - left, bottom - top)
        val l = contentRect.left.roundToInt(); val t = contentRect.top.roundToInt()
        val r = contentRect.right.roundToInt(); val b = contentRect.bottom.roundToInt()
        surfaceView.layout(l, t, r, b); overlay.layout(l, t, r, b)
    }

    private fun computeRect(vw: Int, vh: Int) {
        if (frameW == 0 || frameH == 0 || vw == 0 || vh == 0) { contentRect.set(0f, 0f, vw.toFloat(), vh.toFloat()); return }
        val a = frameW.toFloat() / frameH
        val cover = engine?.config?.fit == FitMode.COVER
        var w: Float; var h: Float
        if ((vw.toFloat() / vh > a) == cover) { w = vw.toFloat(); h = vw / a } else { h = vh.toFloat(); w = vh * a }
        val x = (vw - w) / 2f; val y = (vh - h) / 2f
        contentRect.set(x, y, x + w, y + h)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) { engine?.setDisplaySurface(holder.surface, width, height) }
    override fun surfaceDestroyed(holder: SurfaceHolder) { engine?.setDisplaySurface(null, 0, 0) }
}
