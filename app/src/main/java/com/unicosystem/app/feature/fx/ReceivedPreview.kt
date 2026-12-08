package com.unicosystem.app.feature.fx

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.text.TextPaint
import android.text.TextUtils
import android.util.Size
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import android.webkit.MimeTypeMap
import android.widget.FrameLayout
import android.widget.ImageView
import com.unicosystem.app.core.dp
import com.unicosystem.app.ui.Edge
import com.unicosystem.app.ui.kit.Theme
import kotlin.math.max
import kotlin.math.min

/** Small pictures of received files for the preview. Call off the main thread. */
object Thumbs {
    /** A picture of the file no bigger than [maxPx] on its long side, or null (not an image or video). */
    fun load(ctx: Context, uri: Uri, mime: String, maxPx: Int): Bitmap? {
        val cr = ctx.contentResolver
        val sw = soft(try { cr.loadThumbnail(uri, Size(maxPx, maxPx), null) } catch (_: Throwable) { null })
        if (sw != null) return sw
        if (mime.startsWith("image/")) try {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(cr, uri)) { d, info, _ ->
                val w = info.size.width; val h = info.size.height
                val k = min(1f, maxPx.toFloat() / max(w, h).coerceAtLeast(1))
                d.setTargetSize((w * k).toInt().coerceAtLeast(1), (h * k).toInt().coerceAtLeast(1))
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } catch (_: Throwable) {}
        if (mime.startsWith("video/")) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(ctx, uri)
                return soft(r.getScaledFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, maxPx, maxPx))
            } catch (_: Throwable) {} finally { try { r.release() } catch (_: Throwable) {} }
        }
        return null
    }

    /** A soft, blurred copy to fill the screen behind the card. Cheap: made from a tiny copy. */
    fun blurredCopy(src: Bitmap): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= 31) {
            // the GPU blurs it (RenderEffect); a small copy keeps that cheap
            val k = 220f / max(src.width, src.height)
            Bitmap.createScaledBitmap(src, (src.width * k).toInt().coerceAtLeast(1), (src.height * k).toInt().coerceAtLeast(1), true)
        } else {
            // no RenderEffect on Android 11: shrink a lot, then grow back smoothly
            val k = 28f / max(src.width, src.height)
            val tiny = Bitmap.createScaledBitmap(src, (src.width * k).toInt().coerceAtLeast(1), (src.height * k).toInt().coerceAtLeast(1), true)
            Bitmap.createScaledBitmap(tiny, tiny.width * 5, tiny.height * 5, true).also { if (it !== tiny) tiny.recycle() }
        }
    } catch (_: Throwable) { null }

    fun mimeOf(name: String, given: String): String =
        given.ifEmpty { MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "" }

    private fun soft(b: Bitmap?): Bitmap? =
        if (b != null && b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b
}

/**
 * The received-file preview. The finished ring becomes a rounded card holding the file, which glides
 * to the middle over a big blurred copy of itself, waits a moment, then shrinks away toward the top
 * of the screen. Sizes come from the screen's short side and are capped, so it looks the same on a
 * phone and a tablet, upright or sideways. Tap the card to open the file; tap elsewhere to dismiss.
 */
class ReceivedPreviewView(ctx: Context) : FrameLayout(ctx) {
    var onOpen: (() -> Unit)? = null
    var onBlur: ((Float) -> Unit)? = null
    var onDone: (() -> Unit)? = null

    private val backdrop = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
    private val stage = Stage(ctx)
    private var enter: ValueAnimator? = null
    private var exit: ValueAnimator? = null
    private var exiting = false
    private val holdMs = 2600L
    private val autoExit = Runnable { dismiss() }

    init {
        visibility = View.GONE
        isClickable = true
        addView(backdrop, LayoutParams(-1, -1))
        addView(stage, LayoutParams(-1, -1))
    }

    /** Starts from the ring at ([x], [y]) with radius [r]. [thumb] null shows a file-type card. */
    fun play(thumb: Bitmap?, blurred: Bitmap?, name: String, sub: String, x: Float, y: Float, r: Float) {
        if (width == 0) { post { play(thumb, blurred, name, sub, x, y, r) }; visibility = View.VISIBLE; return }
        visibility = View.VISIBLE
        if (blurred != null) {
            backdrop.setImageBitmap(blurred)
            if (Build.VERSION.SDK_INT >= 31) backdrop.setRenderEffect(RenderEffect.createBlurEffect(28f.dp, 28f.dp, Shader.TileMode.CLAMP))
        }
        stage.set(thumb, blurred != null, name, sub, x, y, r)
        enter = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 620
            interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
            addUpdateListener { a ->
                val k = a.animatedValue as Float
                stage.inK = k; stage.invalidate()
                backdrop.alpha = 0.92f * k
                backdrop.scaleX = 1.12f - 0.12f * k; backdrop.scaleY = backdrop.scaleX
            }
            start()
        }
        postDelayed(autoExit, 620 + holdMs)
    }

    /** Shrinks the card away toward the top of the screen, fades the blur, then [onDone]. */
    fun dismiss() {
        if (exiting) return
        exiting = true
        removeCallbacks(autoExit)
        enter?.end()
        exit = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 460
            interpolator = PathInterpolator(0.4f, 0f, 0.8f, 0.6f)
            addUpdateListener { a ->
                val k = a.animatedValue as Float
                stage.outK = k; stage.invalidate()
                backdrop.alpha = 0.92f * (1f - k)
                onBlur?.invoke(1f - k)
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) { visibility = View.GONE; onDone?.invoke() }
            })
            start()
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP && !exiting) {
            if (stage.hit(e.x, e.y)) { removeCallbacks(autoExit); onOpen?.invoke() } else dismiss()
        }
        return true
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(autoExit)
        enter?.cancel(); exit?.removeAllListeners(); exit?.cancel()
        super.onDetachedFromWindow()
    }

    /** Draws the card, its shadow, the name and the hint. */
    private class Stage(ctx: Context) : View(ctx) {
        var inK = 0f
        var outK = 0f
        private var bmp: Bitmap? = null
        private var hasBackdrop = false
        private var name = ""
        private var sub = ""
        private var ext = ""
        private var fromX = 0f
        private var fromY = 0f
        private var fromR = 0f

        private val target = RectF()
        private val cur = RectF()
        private val clip = Path()
        private val src = Rect()
        private val scrim = Paint()
        private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE; strokeWidth = 1.2f.dp }
        private val img = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val title = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Theme.medium }
        private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Theme.regular }
        private val big = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Theme.light }

        fun set(b: Bitmap?, backdrop: Boolean, n: String, s: String, x: Float, y: Float, r: Float) {
            bmp = b; hasBackdrop = backdrop; name = n; sub = s; fromX = x; fromY = y; fromR = r
            ext = n.substringAfterLast('.', "").uppercase().take(5).ifEmpty { "FILE" }
            layoutTarget()
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { layoutTarget() }

        /** Where the card rests: fitted to the picture, a share of the short side, capped for tablets. */
        private fun layoutTarget() {
            if (width == 0) return
            val w = width.toFloat(); val h = height.toFloat()
            val b = bmp
            val aspect = if (b != null && b.height > 0) b.width.toFloat() / b.height else 0.78f
            val maxW = if (b != null) min(w * 0.74f, 520f.dp) else min(w * 0.5f, 220f.dp)
            val maxH = if (b != null) min(h * 0.54f, 560f.dp) else min(h * 0.36f, 280f.dp)
            var cw = maxW; var ch = cw / aspect
            if (ch > maxH) { ch = maxH; cw = ch * aspect }
            val cy = h * 0.44f
            target.set(w / 2f - cw / 2f, cy - ch / 2f, w / 2f + cw / 2f, cy + ch / 2f)
        }

        fun hit(x: Float, y: Float) = cur.contains(x, y)

        private fun lerp(a: Float, b: Float, k: Float) = a + (b - a) * k

        override fun onDraw(c: Canvas) {
            if (width == 0) return
            val a = inK * (1f - outK)
            // a gentle scrim so the name stays readable over a bright picture
            scrim.color = Theme.withAlpha(0xFF05070F.toInt(), (if (hasBackdrop) 0.22f else 0.5f) * a)
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrim)

            // the ring (a circle) grows into the card; on the way out the card shrinks toward the top
            val radius = 26f.dp
            val k = inK
            cur.set(lerp(fromX - fromR, target.left, k), lerp(fromY - fromR, target.top, k), lerp(fromX + fromR, target.right, k), lerp(fromY + fromR, target.bottom, k))
            var corner = lerp(fromR, radius, k)
            if (outK > 0f) {
                val topY = max(Edge.statusBarHeight(context).toFloat(), 24f.dp) + 18f.dp
                val s = 1f - 0.94f * outK
                val cx = lerp(cur.centerX(), width / 2f, outK); val cy = lerp(cur.centerY(), topY, outK)
                val hw = cur.width() / 2f * s; val hh = cur.height() / 2f * s
                cur.set(cx - hw, cy - hh, cx + hw, cy + hh)
                corner = min(corner, min(hw, hh))
            }
            val cardA = (if (outK > 0f) 1f - outK * outK else min(1f, k * 3f))

            // soft shadow under the card
            shadow.alpha = (90 * cardA).toInt()
            shadow.setShadowLayer(26f.dp, 0f, 12f.dp, Theme.withAlpha(Color.BLACK, 0.45f * cardA))
            c.drawRoundRect(cur, corner, corner, shadow)
            shadow.clearShadowLayer()

            clip.reset(); clip.addRoundRect(cur, corner, corner, Path.Direction.CW)
            c.save(); c.clipPath(clip)
            val b = bmp
            if (b != null && !b.isRecycled) {
                // centre-crop the picture into the card (also during the circle → card morph)
                val bw = b.width.toFloat(); val bh = b.height.toFloat()
                val ra = cur.width() / cur.height().coerceAtLeast(1f)
                if (bw / bh > ra) { val vw = bh * ra; src.set(((bw - vw) / 2).toInt(), 0, ((bw + vw) / 2).toInt(), bh.toInt()) }
                else { val vh = bw / ra; src.set(0, ((bh - vh) / 2).toInt(), bw.toInt(), ((bh + vh) / 2).toInt()) }
                img.alpha = (255 * cardA).toInt()
                c.drawBitmap(b, src, cur, img)
            } else {
                // no picture: a frosted white card with the file type
                fill.color = Theme.withAlpha(Color.WHITE, 0.16f * cardA)
                c.drawRect(cur, fill)
                big.textSize = min(cur.width(), cur.height()) * 0.24f
                big.alpha = (255 * cardA).toInt()
                c.drawText(ext, cur.centerX(), cur.centerY() + big.textSize * 0.35f, big)
            }
            c.restore()
            border.alpha = (90 * cardA).toInt()
            c.drawRoundRect(cur, corner, corner, border)

            // name, where it came from, and the hint
            if (a > 0.01f) {
                val ta = (a * a).coerceIn(0f, 1f)
                title.textSize = 16f.dp; small.textSize = 13f.dp
                val maxW = min(width * 0.86f, 560f.dp)
                val y0 = target.bottom + 34f.dp
                title.alpha = (255 * ta).toInt()
                c.drawText(TextUtils.ellipsize(name, title, maxW, TextUtils.TruncateAt.MIDDLE).toString(), width / 2f, y0, title)
                small.alpha = (190 * ta).toInt()
                if (sub.isNotEmpty()) c.drawText(TextUtils.ellipsize(sub, small, maxW, TextUtils.TruncateAt.END).toString(), width / 2f, y0 + 21f.dp, small)
                small.alpha = (120 * ta).toInt()
                c.drawText("Tap to open", width / 2f, y0 + 44f.dp, small)
            }
        }
    }
}
