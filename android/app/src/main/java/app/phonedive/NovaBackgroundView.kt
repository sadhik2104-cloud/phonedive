package app.phonedive

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.provider.Settings
import android.util.Base64
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin

/**
 * Slow, low-cost moving backdrop made from the user's NOVA AETHRA artwork.
 * The white wash keeps foreground text readable while the image remains visible.
 */
class NovaBackgroundView(context: Context) : View(context) {
    private var phase = 0f
    private var animator: ValueAnimator? = null

    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val washPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x72FFFFFF
    }
    private val destination = RectF()

    private val artwork: Bitmap? by lazy(LazyThreadSafetyMode.NONE) {
        runCatching {
            val encoded = context.assets.open("nova_aethra_background.webp.b64")
                .bufferedReader().use { it.readText() }
            val bytes = Base64.decode(encoded, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }

    init {
        isClickable = false
        isFocusable = false
        contentDescription = null
        setBackgroundColor(Color.WHITE)
    }

    private fun animationsAllowed(): Boolean = runCatching {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) > 0f
    }.getOrDefault(true)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startMotion()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) startMotion() else stopMotion()
    }

    private fun startMotion() {
        if (!animationsAllowed() || visibility != VISIBLE || animator != null) return
        animator = ValueAnimator.ofFloat(0f, (Math.PI * 2.0).toFloat()).apply {
            duration = 60_000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                postInvalidateOnAnimation()
            }
            start()
        }
    }

    private fun stopMotion() {
        animator?.cancel()
        animator = null
    }

    override fun onDetachedFromWindow() {
        stopMotion()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        canvas.drawColor(Color.WHITE)
        val bitmap = artwork
        if (bitmap != null && bitmap.width > 0 && bitmap.height > 0) {
            // Cover the whole display and drift gently so the complete wide artwork moves through view.
            val scale = maxOf(w / bitmap.width, h / bitmap.height) * 1.08f
            val drawW = bitmap.width * scale
            val drawH = bitmap.height * scale
            val extraX = (drawW - w).coerceAtLeast(0f)
            val extraY = (drawH - h).coerceAtLeast(0f)
            val driftX = sin(phase.toDouble()).toFloat() * extraX * 0.34f
            val driftY = cos(phase.toDouble() * 0.72).toFloat() * extraY * 0.20f
            val left = (w - drawW) / 2f + driftX
            val top = (h - drawH) / 2f + driftY
            destination.set(left, top, left + drawW, top + drawH)
            canvas.drawBitmap(bitmap, null, destination, imagePaint)
        }

        // A subtle white veil gives the app a clean light theme without hiding NOVA.
        canvas.drawRect(0f, 0f, w, h, washPaint)
    }
}
