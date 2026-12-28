package app.phonedive

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.provider.Settings
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Lightweight voice-reactive waveform for the home screen.
 * Microphone / Android TTS audio levels drive the amplitude; live neural speech uses a soft
 * speaking pulse when the provider does not expose decoded output samples.
 */
class VoiceFlowView(context: Context) : View(context) {
    private var phase = 0f
    private var targetLevel = 0f
    private var displayedLevel = 0f
    private var listening = false
    private var speaking = false
    private var animator: ValueAnimator? = null
    private val density = resources.displayMetrics.density
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val path = Path()

    init {
        contentDescription = "JARVIS voice activity visualizer"
    }

    fun setVoiceActivity(isListening: Boolean, isSpeaking: Boolean) {
        if (listening == isListening && speaking == isSpeaking) return
        listening = isListening
        speaking = isSpeaking
        if (listening || speaking) {
            startAnimator()
        } else {
            targetLevel = 0f
            displayedLevel = 0f
            stopAnimator()
            phase = 0f
        }
        invalidate()
    }

    /** Values from Android SpeechRecognizer are dB-like; Gemini / TTS callbacks are normalized. */
    fun setAudioLevel(level: Float) {
        targetLevel = if (level > 1f) ((level + 2f) / 16f).coerceIn(0f, 1f) else level.coerceIn(0f, 1f)
    }

    private fun animationsAllowed(): Boolean = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }.getOrDefault(true)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (listening || speaking) startAnimator()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE && (listening || speaking)) startAnimator() else stopAnimator()
    }

    private fun startAnimator() {
        if (!animationsAllowed() || visibility != VISIBLE || (!listening && !speaking) || animator != null) return
        animator = ValueAnimator.ofFloat(0f, (PI * 2.0).toFloat()).apply {
            duration = 1800L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                displayedLevel += (targetLevel - displayedLevel) * 0.24f
                postInvalidateOnAnimation()
            }
            start()
        }
    }

    private fun stopAnimator() {
        animator?.cancel()
        animator = null
    }

    override fun onDetachedFromWindow() {
        stopAnimator()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h / 2f
        val active = listening || speaking
        val motion = if (active) (0.12f + displayedLevel * 0.82f + if (speaking) 0.12f else 0f) else 0.055f
        val amp = motion.coerceIn(0.04f, 1f)
        val phaseNow = phase.toDouble()
        val colors = intArrayOf(0xFF48D9F5.toInt(), 0xFF8A7CFF.toInt(), 0xFF65E6CB.toInt())

        glowPaint.shader = RadialGradient(
            cx, cy, h * 0.86f,
            intArrayOf(if (active) 0x2938CFFF else 0x102D9BCE, Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, h * 0.86f, glowPaint)
        glowPaint.shader = null

        val waveCount = 3
        for (wave in 0 until waveCount) {
            path.reset()
            val baseAmp = h * (0.10f + wave * 0.045f) * (0.35f + amp)
            val speed = 1.0 + wave * 0.28
            val offset = wave * 1.65
            for (step in 0..100) {
                val x = w * step / 100f
                val nx = step / 100.0
                val envelope = 0.20 + 0.80 * sin(PI * nx).coerceAtLeast(0.0)
                val fundamental = sin(nx * PI * 4.2 * speed + phaseNow * (1.0 + wave * 0.12) + offset)
                val harmonic = 0.32 * sin(nx * PI * 8.1 - phaseNow * 0.72 + offset)
                val y = cy + (fundamental + harmonic).toFloat() * baseAmp * envelope.toFloat()
                if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            linePaint.color = colors[wave]
            linePaint.alpha = if (active) 215 - wave * 30 else 70 - wave * 12
            linePaint.strokeWidth = (2.4f - wave * 0.45f) * density
            linePaint.maskFilter = null
            canvas.drawPath(path, linePaint)
        }

        // A few moving light particles follow the same phase as the wave.
        for (i in 0..6) {
            val x = w * (i + 0.5f) / 7f
            val t = x / w
            val envelope = sin(PI * t).toFloat().coerceAtLeast(0f)
            val y = cy + sin(t * PI * 4.2 + phaseNow).toFloat() * h * 0.19f * amp * envelope
            glowPaint.color = if (active) 0xFFD7FAFF.toInt() else 0x5578A7B8
            canvas.drawCircle(x, y, (1.8f + if (active) 1.1f * amp else 0f) * density, glowPaint)
        }
    }
}
