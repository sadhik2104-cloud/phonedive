package app.phonedive

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowInsetsController
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * SADHIK JARVIS Cosmic Violet design system for Android.
 * Applies Mobile Dive's dreamy sky gradient canvas, floating 6-lobe glass cloud,
 * frosted cloud-white cards, and capsule buttons — recolored from PhoneDive's own NOVA AETHRA artwork, with a deep-violet canvas, electric-lilac accents and cyan telemetry.
 */
object DivePalette {
    // Typography & surfaces
    const val INK = 0xFF1B2430.toInt()
    const val DETAIL = 0xFF5E6B7A.toInt()
    const val MUTED = 0xFF8994A3.toInt()
    const val HAIRLINE = 0xFFDDE4EC.toInt()

    // Sky canvas
    const val SKY_TOP = 0xFFFFFFFF.toInt()
    const val SKY_CALM_TOP = 0xFFF8FAFF.toInt()
    const val SKY_SHEET = 0xFFFFFFFF.toInt()
    const val CARD_FILL = 0xF7FFFFFF.toInt()
    const val FIELD_FILL = 0xFFF4F7FB.toInt()

    // App icon brand accents
    const val SKY_BLUE = 0xFF9B6CFF.toInt()
    const val SKY_START = 0xFF8B5CF6.toInt()
    const val SKY_DEEP = 0xFF5B21B6.toInt()
    const val SKY_CYAN = 0xFF55D6FF.toInt()
    const val SUN_GOLD = 0xFFC7A6FF.toInt()
    const val SUN_GLOW = 0xFF986AFF.toInt()
    const val CORAL = 0xFFE879F9.toInt()
    const val CORAL_DEEP = 0xFFB33DD1.toInt()
    const val SEA = 0xFF9B6CFF.toInt()
    const val SEA_LIGHT = 0xFF55D6FF.toInt()

    enum class Hue(val start: Int, val end: Int) {
        SKY(0xFFDCCBFF.toInt(), 0xFF9876F4.toInt()),
        SUN(0xFFF0D9FF.toInt(), 0xFFBC8CFA.toInt()),
        CORAL(0xFFF7D3FF.toInt(), 0xFFE879F9.toInt()),
        CLOUD(0xFFD6E7FF.toInt(), 0xFF7DD3FC.toInt()),
        TEAL(0xFFC0B7FF.toInt(), 0xFF8B5CF6.toInt()),
    }
}

/** Configures dark JARVIS edge-to-edge bars with light status/navigation glyphs. */
fun applyLightEdgeToEdge(activity: Activity) {
    val w = activity.window ?: return
    // Ensure PhoneWindow installs its DecorView before accessing insetsController (avoids NPE before setContentView).
    val decor = w.decorView
    @Suppress("DEPRECATION")
    w.statusBarColor = Color.TRANSPARENT
    @Suppress("DEPRECATION")
    w.navigationBarColor = Color.TRANSPARENT
    w.isNavigationBarContrastEnforced = false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < 35) w.setDecorFitsSystemWindows(false)
        decor.post {
            try {
                val lightBarFlags = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                // Light surfaces use dark system-bar glyphs.
                w.insetsController?.setSystemBarsAppearance(lightBarFlags, lightBarFlags)
            } catch (_: Throwable) {
            }
        }
    }
}

/** Applies airy blue-navy tinted shadow styling on API 28+ so frosted cards float cleanly on the sky. */
fun View.applySkyElevation(elevationDp: Float, spotTint: Int = 0x1C64748B) {
    val d = resources.displayMetrics.density
    elevation = elevationDp * d
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        outlineAmbientShadowColor = 0x1464748B
        outlineSpotShadowColor = spotTint
    }
}

fun diveCardDrawable(d: Float, radiusDp: Float = 24f, strokeColor: Int = 0xFFDDE4EC.toInt(), fillColor: Int = DivePalette.CARD_FILL): GradientDrawable =
    GradientDrawable().apply {
        setColor(fillColor)
        cornerRadius = radiusDp * d
        setStroke((1f * d).toInt().coerceAtLeast(1), strokeColor)
    }

fun diveFieldDrawable(d: Float, radiusDp: Float = 16f, strokeColor: Int = DivePalette.HAIRLINE): GradientDrawable =
    GradientDrawable().apply {
        setColor(DivePalette.FIELD_FILL)
        cornerRadius = radiusDp * d
        setStroke((1f * d).toInt().coerceAtLeast(1), strokeColor)
    }

fun diveGradientPill(d: Float, startColor: Int, endColor: Int, radiusDp: Float = 999f, strokeColor: Int = 0x45FFFFFF): GradientDrawable =
    GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(startColor, endColor)).apply {
        cornerRadius = radiusDp * d
        if (strokeColor != 0) setStroke((1f * d).toInt().coerceAtLeast(1), strokeColor)
    }

fun diveQuietPill(d: Float, radiusDp: Float = 999f): GradientDrawable =
    GradientDrawable().apply {
        setColor(DivePalette.FIELD_FILL)
        cornerRadius = radiusDp * d
        setStroke((1f * d).toInt().coerceAtLeast(1), 0x1D200D40)
    }

fun diveBadgeDrawable(d: Float, hue: DivePalette.Hue, radiusDp: Float = 11f): GradientDrawable =
    GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(hue.start, hue.end)).apply {
        cornerRadius = radiusDp * d
    }

/**
 * Full-bleed atmospheric sky canvas matching Mobile Dive's FlightSky architecture,
 * colored from PhoneDive's own App Icon (violet nebula, electric-lilac halo, cyan telemetry, soft magenta edge light).
 */
class DiveSkyDrawable(var calm: Boolean = false) : Drawable() {
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bloomPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lastW = 0
    private var lastH = 0
    private var lastCalm = calm

    private var baseShader: Shader? = null
    private var bloomAzure: Shader? = null
    private var bloomSun: Shader? = null
    private var bloomCyan: Shader? = null
    private var bloomCoral: Shader? = null

    private fun rebuild(bounds: Rect) {
        val w = bounds.width().toFloat().coerceAtLeast(1f)
        val h = bounds.height().toFloat().coerceAtLeast(1f)
        val r = min(w, h * 0.72f).coerceAtLeast(1f)
        val topColor = if (calm) DivePalette.SKY_CALM_TOP else DivePalette.SKY_TOP
        baseShader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(topColor, 0xFF100B1F.toInt(), DivePalette.SKY_SHEET),
            floatArrayOf(0f, 0.56f, 1f),
            Shader.TileMode.CLAMP,
        )
        val mul = if (calm) 0.62f else 1f
        fun alphaColor(rgb: Int, a: Float): Int =
            ((a * mul * 255f).toInt().coerceIn(0, 255) shl 24) or (rgb and 0x00FFFFFF)

        bloomAzure = RadialGradient(
            w * 0.02f, h * (if (calm) 0.02f else 0.14f), r * 0.90f,
            intArrayOf(alphaColor(0x9B6CFF, 0.34f), 0x009B6CFF),
            null, Shader.TileMode.CLAMP,
        )
        bloomSun = RadialGradient(
            w * 0.58f, h * (if (calm) -0.02f else 0.04f), r * 0.68f,
            intArrayOf(alphaColor(DivePalette.SUN_GLOW, 0.34f), 0x00986AFF),
            null, Shader.TileMode.CLAMP,
        )
        bloomCyan = RadialGradient(
            w * 0.08f, h * (if (calm) 0.32f else 0.46f), r * 0.76f,
            intArrayOf(alphaColor(0x9B6CFF, 0.22f), 0x009B6CFF),
            null, Shader.TileMode.CLAMP,
        )
        bloomCoral = RadialGradient(
            w * 0.96f, h * (if (calm) 0.24f else 0.38f), r * 0.66f,
            intArrayOf(alphaColor(0x55D6FF, 0.16f), 0x0055D6FF),
            null, Shader.TileMode.CLAMP,
        )
        lastW = bounds.width()
        lastH = bounds.height()
        lastCalm = calm
    }

    fun setCalmMode(next: Boolean) {
        if (calm != next) {
            calm = next
            invalidateSelf()
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        if (b.width() != lastW || b.height() != lastH || calm != lastCalm) rebuild(b)
        val bf = b.left.toFloat()
        val tf = b.top.toFloat()
        val rf = b.right.toFloat()
        val btm = b.bottom.toFloat()

        basePaint.shader = baseShader
        canvas.drawRect(bf, tf, rf, btm, basePaint)

        for (shader in arrayOf(bloomAzure, bloomSun, bloomCyan, bloomCoral)) {
            bloomPaint.shader = shader
            canvas.drawRect(bf, tf, rf, btm, bloomPaint)
        }
    }

    override fun setAlpha(alpha: Int) {
        basePaint.alpha = alpha
        bloomPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        basePaint.colorFilter = colorFilter
        bloomPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}

/** Shared lightweight decorative mark; the NOVA AETHRA avatar is used for app branding. */
internal object DiveGliderPainter {
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    fun draw(canvas: Canvas, left: Float, top: Float, size: Float, outlined: Boolean = false) {
        fun x(f: Float) = left + size * f
        fun y(f: Float) = top + size * f

        // Soft drop shadow under the origami glider
        paint.shader = null
        paint.color = if (outlined) 0x1E200D40 else 0x36200D40
        path.reset()
        path.moveTo(x(0.10f), y(0.47f))
        path.lineTo(x(0.92f), y(0.76f))
        path.lineTo(x(0.43f), y(0.88f))
        path.close()
        canvas.drawPath(path, paint)

        // A shader draws with the alpha of the paint color, so the wings need an opaque color again.
        paint.color = Color.WHITE
        // Vibrant warm amber-to-coral under-wing keel (prominently visible like AppIcon-1024.png)
        paint.shader = LinearGradient(
            x(0.26f), y(0.56f), x(0.90f), y(0.80f),
            0xFFB28BFF.toInt(), 0xFFEC72E2.toInt(), Shader.TileMode.CLAMP,
        )
        path.reset()
        path.moveTo(x(0.26f), y(0.54f))
        path.lineTo(x(0.90f), y(0.72f))
        path.lineTo(x(0.44f), y(0.84f))
        path.lineTo(x(0.31f), y(0.74f))
        path.close()
        canvas.drawPath(path, paint)

        // Upper folded bright origami wing
        paint.shader = LinearGradient(
            x(0.48f), y(0.14f), x(0.93f), y(0.71f),
            Color.WHITE, 0xFFF4EEFF.toInt(), Shader.TileMode.CLAMP,
        )
        path.reset()
        path.moveTo(x(0.48f), y(0.14f))
        path.lineTo(x(0.93f), y(0.71f))
        path.lineTo(x(0.40f), y(0.46f))
        path.close()
        canvas.drawPath(path, paint)

        // Center origami fold shadow
        paint.shader = LinearGradient(
            x(0.40f), y(0.46f), x(0.93f), y(0.71f),
            0xFFBDA8F3.toInt(), 0xFF8F73DC.toInt(), Shader.TileMode.CLAMP,
        )
        path.reset()
        path.moveTo(x(0.40f), y(0.46f))
        path.lineTo(x(0.93f), y(0.71f))
        path.lineTo(x(0.30f), y(0.59f))
        path.close()
        canvas.drawPath(path, paint)

        // Front pure crisp white folded wing
        paint.shader = LinearGradient(
            x(0.07f), y(0.41f), x(0.93f), y(0.71f),
            Color.WHITE, 0xFFF7F3FF.toInt(), Shader.TileMode.CLAMP,
        )
        path.reset()
        path.moveTo(x(0.07f), y(0.41f))
        path.lineTo(x(0.36f), y(0.36f))
        path.lineTo(x(0.93f), y(0.71f))
        path.lineTo(x(0.22f), y(0.55f))
        path.close()
        canvas.drawPath(path, paint)
        paint.shader = null

        if (outlined) {
            edgePaint.color = 0x52200D40
            edgePaint.strokeWidth = (size * 0.036f).coerceAtLeast(1.3f)
            path.reset()
            path.moveTo(x(0.07f), y(0.41f))
            path.lineTo(x(0.36f), y(0.36f))
            path.lineTo(x(0.48f), y(0.14f))
            path.lineTo(x(0.93f), y(0.71f))
            path.lineTo(x(0.44f), y(0.84f))
            path.lineTo(x(0.31f), y(0.74f))
            path.lineTo(x(0.28f), y(0.57f))
            path.lineTo(x(0.22f), y(0.55f))
            path.close()
            canvas.drawPath(path, edgePaint)
        }
    }
}

/** Crisp vector header wordmark emblem showing PhoneDive's Origami Glider. */
class DiveGliderView(context: Context) : View(context) {
    override fun onDraw(canvas: Canvas) {
        val side = min(width, height).toFloat()
        if (side <= 0f) return
        DiveGliderPainter.draw(canvas, (width - side) / 2f, (height - side) / 2f, side, outlined = true)
    }
}

/**
 * SADHIK JARVIS animated reactor orb.
 * The same lightweight view is reused by the home cockpit; live/alert states
 * change its pulse and accent without starting any background service by itself.
 */
class DiveCloudView(context: Context) : View(context) {
    var live: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                contentDescription = if (value) "JARVIS listening" else "JARVIS ready"
                invalidate()
            }
        }
    var alert: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                contentDescription = if (value) "JARVIS needs attention" else if (live) "JARVIS listening" else "JARVIS ready"
                invalidate()
            }
        }

    private var phase = 0f
    private var spinTurns = 0f
    private var animator: ValueAnimator? = null
    private val ring = RectF()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF4EEFF.toInt()
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
    }

    init {
        isClickable = true
        contentDescription = "JARVIS ready"
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            spin()
        }
    }

    fun spin() {
        if (!animatorsEnabled()) return
        spinTurns += 360f
        animate().rotation(spinTurns).setDuration(680L)
            .setInterpolator(OvershootInterpolator(1.15f)).start()
    }

    private fun animatorsEnabled(): Boolean = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }.getOrDefault(true)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startMotionIfVisible()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) startMotionIfVisible() else stopMotion()
    }

    private fun startMotionIfVisible() {
        if (!animatorsEnabled() || visibility != VISIBLE || animator != null) return
        animator = ValueAnimator.ofFloat(0f, (Math.PI * 2.0).toFloat()).apply {
            duration = 3000L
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
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val side = min(w, h) * 0.84f
        val cx = w / 2f
        val cy = h / 2f
        val radius = side * 0.43f
        val d = resources.displayMetrics.density
        val wave = sin(phase.toDouble()).toFloat()
        val pulse = if (live) 1f + 0.045f * wave else 1f + 0.018f * wave
        val primary = when {
            alert -> 0xFFFF6464.toInt()
            live -> 0xFF55D6FF.toInt()
            else -> 0xFF9B6CFF.toInt()
        }
        val secondary = when {
            alert -> 0xFFFFB15C.toInt()
            live -> 0xFFBDA8F3.toInt()
            else -> 0xFF7DD3FC.toInt()
        }

        val root = canvas.save()
        canvas.scale(pulse, pulse, cx, cy)

        // Ambient reactor bloom.
        fill.shader = RadialGradient(
            cx, cy, radius * 1.55f,
            intArrayOf((0x42 shl 24) or (primary and 0x00FFFFFF), 0x009B6CFF),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius * 1.55f, fill)
        fill.shader = null

        // Outer fine telemetry ring.
        line.color = 0x509B82FF
        line.strokeWidth = 1.2f * d
        canvas.drawCircle(cx, cy, radius * 1.12f, line)

        // Rotating HUD arcs, with a second counter-rotating layer.
        ring.set(cx - radius * 1.02f, cy - radius * 1.02f, cx + radius * 1.02f, cy + radius * 1.02f)
        val arcSave = canvas.save()
        canvas.rotate(phase * 36f, cx, cy)
        line.color = primary
        line.strokeWidth = 3.0f * d
        canvas.drawArc(ring, -78f, 88f, false, line)
        line.color = 0xAA7DD3FC.toInt()
        line.strokeWidth = 1.6f * d
        canvas.drawArc(ring, 116f, 50f, false, line)
        canvas.restoreToCount(arcSave)

        val innerSave = canvas.save()
        canvas.rotate(-phase * 24f, cx, cy)
        ring.set(cx - radius * 0.91f, cy - radius * 0.91f, cx + radius * 0.91f, cy + radius * 0.91f)
        line.color = 0x668B5CF6
        line.strokeWidth = 1.1f * d
        canvas.drawArc(ring, 18f, 102f, false, line)
        canvas.drawArc(ring, 198f, 102f, false, line)
        canvas.restoreToCount(innerSave)

        // Four telemetry nodes.
        for (n in 0 until 4) {
            val a = phase * 0.35 + n * Math.PI / 2.0
            val x = cx + cos(a).toFloat() * radius * 1.12f
            val y = cy + sin(a).toFloat() * radius * 1.12f
            dot.color = if (n % 2 == 0) secondary else primary
            canvas.drawCircle(x, y, (2.8f + if (live) wave.coerceAtLeast(0f) * 1.2f else 0f) * d, dot)
        }

        // Dark glass core and neon edge.
        fill.shader = RadialGradient(
            cx - radius * 0.19f, cy - radius * 0.24f, radius * 1.32f,
            intArrayOf(0xFF251A3B.toInt(), 0xFF140B22.toInt(), 0xFF070511.toInt()),
            floatArrayOf(0f, 0.58f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius * 0.79f, fill)
        fill.shader = null
        line.color = (0xD0 shl 24) or (primary and 0x00FFFFFF)
        line.strokeWidth = 2.3f * d
        canvas.drawCircle(cx, cy, radius * 0.79f, line)

        // Center identity: a stylized J mark, with a live waveform when listening.
        if (live) {
            line.color = secondary
            line.strokeWidth = 5f * d
            val barGap = radius * 0.22f
            val heights = floatArrayOf(
                0.20f + 0.09f * sin((phase * 2.0).toDouble()).toFloat(),
                0.34f + 0.12f * sin((phase * 2.6 + 0.8).toDouble()).toFloat(),
                0.24f + 0.08f * cos((phase * 2.2 + 1.4).toDouble()).toFloat()
            )
            for (i in heights.indices) {
                val x = cx + (i - 1) * barGap
                val half = radius * heights[i]
                canvas.drawLine(x, cy - half, x, cy + half, line)
            }
        } else if (alert) {
            line.color = secondary
            line.strokeWidth = 5.5f * d
            canvas.drawLine(cx, cy - radius * 0.32f, cx, cy + radius * 0.10f, line)
            dot.color = secondary
            canvas.drawCircle(cx, cy + radius * 0.31f, 3.8f * d, dot)
        } else {
            label.textSize = radius * 0.98f
            canvas.drawText("J", cx, cy + radius * 0.34f, label)
            dot.color = primary
            canvas.drawCircle(cx, cy + radius * 0.52f, 3f * d, dot)
        }

        // State indicator.
        dot.color = primary
        canvas.drawCircle(cx, cy + radius * 1.38f, 3.6f * d, dot)
        canvas.restoreToCount(root)
    }
}
