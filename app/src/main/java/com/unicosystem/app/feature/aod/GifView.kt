package com.unicosystem.app.feature.aod

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Movie
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import java.io.File
import java.io.FileInputStream

/**
 * GIF / still image for the AOD. GIFs are played with [Movie] at a frame rate we control
 * (that is how the optimisation stages cap CPU use); other images are drawn once.
 */
@Suppress("DEPRECATION")
class GifView(ctx: Context) : View(ctx) {
    var fps = 15
    /** Freeze the animation after this many seconds (0 = never). */
    var pauseAfterSec = 0
    var opacity = 0.7f
        set(v) { field = v; paint.alpha = (v * 255).toInt().coerceIn(0, 255); invalidate() }

    private var movie: Movie? = null
    private var still: Bitmap? = null
    private var startMs = 0L
    private var playing = false
    private var frozen = 0
    private val handler = Handler(Looper.getMainLooper())
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    val hasContent: Boolean get() = movie != null || still != null

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }

    fun load(f: File): Boolean {
        movie = null; still = null
        if (!f.exists()) return false
        try {
            FileInputStream(f).use { s ->
                val m = Movie.decodeStream(s)
                if (m != null && m.duration() > 0 && m.width() > 0) movie = m
            }
        } catch (_: Throwable) {}
        if (movie == null) {
            try {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.absolutePath, o)
                var sample = 1
                while (o.outWidth / sample > 1400 || o.outHeight / sample > 1400) sample *= 2
                still = BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
            } catch (_: Throwable) {}
        }
        requestLayout(); invalidate()
        return hasContent
    }

    fun start() {
        if (movie == null || playing) return
        playing = true
        startMs = SystemClock.uptimeMillis()
        handler.post(tick)
    }

    fun stop() {
        val m = movie
        if (playing && m != null) frozen = ((SystemClock.uptimeMillis() - startMs) % m.duration().coerceAtLeast(1)).toInt()
        playing = false
        handler.removeCallbacks(tick)
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!playing) return
            invalidate()
            val elapsed = (SystemClock.uptimeMillis() - startMs) / 1000
            if (pauseAfterSec > 0 && elapsed >= pauseAfterSec) { stop(); invalidate(); return }
            handler.postDelayed(this, 1000L / fps.coerceIn(1, 60))
        }
    }

    override fun onDetachedFromWindow() { stop(); super.onDetachedFromWindow() }

    override fun onMeasure(w: Int, h: Int) {
        val mw = MeasureSpec.getSize(w)
        val mh = MeasureSpec.getSize(h)
        setMeasuredDimension(mw, if (mh > 0) mh else (mw * 0.6f).toInt())
    }

    override fun onDraw(c: Canvas) {
        val vw = width.toFloat()
        val vh = height.toFloat()
        val m = movie
        if (m != null) {
            val dur = m.duration().coerceAtLeast(1)
            val t = ((SystemClock.uptimeMillis() - startMs) % dur).toInt()
            m.setTime(if (playing) t else frozen)
            val s = minOf(vw / m.width(), vh / m.height())
            c.save()
            c.translate((vw - m.width() * s) / 2f, (vh - m.height() * s) / 2f)
            c.scale(s, s)
            m.draw(c, 0f, 0f, paint)
            c.restore()
            return
        }
        val b = still ?: return
        val s = minOf(vw / b.width, vh / b.height)
        val dw = b.width * s
        val dh = b.height * s
        c.drawBitmap(b, null, android.graphics.RectF((vw - dw) / 2f, (vh - dh) / 2f, (vw + dw) / 2f, (vh + dh) / 2f), paint)
    }
}
