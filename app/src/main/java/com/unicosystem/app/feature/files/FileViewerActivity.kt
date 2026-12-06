package com.unicosystem.app.feature.files

import android.app.Activity
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Bundle
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Toast
import com.unicosystem.app.core.dpi
import com.unicosystem.app.ui.kit.GlassPanel
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.Theme
import java.io.File

/** Pinch-zoom viewer for a picture fetched from the other device. */
class FileViewerActivity : Activity() {
    private val matrix = Matrix()
    private lateinit var img: ImageView
    private var scale = 1f
    private var lastX = 0f
    private var lastY = 0f
    private var base = 1f

    companion object { const val EXTRA_PATH = "path" }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.setDecorFitsSystemWindows(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val path = intent.getStringExtra(EXTRA_PATH) ?: run { finish(); return }
        val bmp = BitmapFactory.decodeFile(path)
        if (bmp == null) { Toast.makeText(this, "Can't show this file", Toast.LENGTH_SHORT).show(); finish(); return }
        val root = FrameLayout(this)
        root.setBackgroundColor(0xFF000000.toInt())
        img = ImageView(this)
        img.scaleType = ImageView.ScaleType.MATRIX
        img.setImageBitmap(bmp)
        root.addView(img, FrameLayout.LayoutParams(-1, -1))
        val close = GlassPanel(this).apply { cornerDp = 22f; pressable = true; setOnClickListener { finish() } }
        close.addView(IconView(this, Icon.CLOSE, Theme.TEXT, 22f), FrameLayout.LayoutParams(44.dpi, 44.dpi, android.view.Gravity.CENTER))
        root.addView(close, FrameLayout.LayoutParams(44.dpi, 44.dpi, android.view.Gravity.TOP or android.view.Gravity.END).also { it.setMargins(0, 40.dpi, 16.dpi, 0) })
        setContentView(root)
        img.post {
            base = minOf(img.width.toFloat() / bmp.width, img.height.toFloat() / bmp.height)
            matrix.setScale(base, base)
            matrix.postTranslate((img.width - bmp.width * base) / 2f, (img.height - bmp.height * base) / 2f)
            img.imageMatrix = matrix
        }
        val sd = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val f = (scale * d.scaleFactor).coerceIn(1f, 6f) / scale
                scale *= f
                matrix.postScale(f, f, d.focusX, d.focusY)
                img.imageMatrix = matrix
                return true
            }
        })
        img.setOnTouchListener { _, e ->
            sd.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lastX = e.x; lastY = e.y }
                MotionEvent.ACTION_MOVE -> if (!sd.isInProgress && scale > 1f) {
                    matrix.postTranslate(e.x - lastX, e.y - lastY); img.imageMatrix = matrix; lastX = e.x; lastY = e.y
                }
            }
            true
        }
    }
}
