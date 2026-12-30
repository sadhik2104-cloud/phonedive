package app.phonedive

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Lightweight animated holographic JARVIS face. Animation is state-driven and uses Canvas only:
 * no video decoder, network request, or continuously allocated bitmap.
 */
class JarvisAvatarView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private var listening = false
    private var speaking = false
    private var thinking = false
    private var alert = false
    private var audioLevel = 0f
    private val face = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val oval = RectF()
    private val head = Path()
    private var lastFrame = 0L

    init {
        contentDescription = "Animated JARVIS holographic avatar"
        isFocusable = false
    }

    fun setState(isListening: Boolean, isSpeaking: Boolean, isThinking: Boolean = false, hasAlert: Boolean = false) {
        if (listening == isListening && speaking == isSpeaking && thinking == isThinking && alert == hasAlert) return
        listening = isListening
        speaking = isSpeaking
        thinking = isThinking
        alert = hasAlert
        postInvalidateOnAnimation()
    }

    fun setAudioLevel(level: Float) {
        audioLevel = level.coerceIn(0f, 1f)
        if (speaking || listening) postInvalidateOnAnimation()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postInvalidateOnAnimation()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frameTick)
        super.onDetachedFromWindow()
    }

    private val frameTick = object : Runnable {
        override fun run() {
            if (isAttachedToWindow && visibility == VISIBLE) {
                postInvalidateOnAnimation()
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val now = SystemClock.uptimeMillis()
        val t = now / 1000f
        val cx = w * .5f
        val cy = h * .47f
        val scale = minOf(w / 260f, h / 260f).coerceAtLeast(.55f)
        val pulse = if (speaking) .08f + audioLevel * .16f else if (listening) .055f else .025f
        val breathe = 1f + sin(t * 1.35f) * pulse
        val blinkPhase = now % 4800L
        val blink = if (blinkPhase in 0L..150L) (blinkPhase / 150f) else if (blinkPhase in 150L..220L) (1f - (blinkPhase - 150L) / 70f) else 0f
        val eyeOpen = (1f - blink).coerceIn(.08f, 1f)

        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(scale * breathe, scale * breathe)
        canvas.translate(-130f, -130f)

        // Concentric holographic rings.
        for (i in 0..3) {
            val radius = 104f + i * 12f + sin(t * 1.1f + i) * 2.5f
            line.color = if (alert) 0xFFFF6B9A.toInt() else if (speaking) 0xFFEC55FF.toInt() else 0xFF55D6FF.toInt()
            line.alpha = 90 - i * 15
            line.strokeWidth = if (i == 0) 2.2f else 1.1f
            oval.set(130f - radius, 130f - radius, 130f + radius, 130f + radius)
            canvas.drawArc(oval, (t * 20f + i * 70f) % 360f, 235f, false, line)
        }

        // Shoulder / upper torso silhouette.
        val shoulders = Path().apply {
            moveTo(30f, 252f); cubicTo(42f, 208f, 82f, 196f, 130f, 196f)
            cubicTo(178f, 196f, 218f, 208f, 230f, 252f)
        }
        line.shader = LinearGradient(25f, 200f, 235f, 260f, intArrayOf(0xFF55D6FF.toInt(), 0xFF9B6CFF.toInt(), 0xFFEC55FF.toInt()), null, Shader.TileMode.CLAMP)
        line.strokeWidth = 5f
        canvas.drawPath(shoulders, line)
        line.shader = null
        for (i in 0..8) {
            val y = 208f + i * 5f
            line.color = 0x6655D6FF
            line.strokeWidth = 1f
            canvas.drawLine(52f + i * 2f, y, 208f - i * 2f, y, line)
        }

        // Head silhouette and luminous contour.
        head.reset()
        head.moveTo(130f, 20f)
        head.cubicTo(76f, 20f, 54f, 58f, 57f, 111f)
        head.cubicTo(59f, 164f, 91f, 192f, 130f, 196f)
        head.cubicTo(169f, 192f, 201f, 164f, 203f, 111f)
        head.cubicTo(206f, 58f, 184f, 20f, 130f, 20f)
        head.close()
        face.shader = LinearGradient(70f, 20f, 195f, 200f, intArrayOf(0xAA55D6FF.toInt(), 0x667C4DFF, 0xAAE879F9.toInt()), null, Shader.TileMode.CLAMP)
        face.style = Paint.Style.FILL
        canvas.drawPath(head, face)
        face.shader = null
        face.color = 0x2232D7FF
        canvas.drawPath(head, face)
        line.color = if (alert) 0xFFFF79A8.toInt() else 0xFF67E8FF.toInt()
        line.strokeWidth = 2.5f
        canvas.drawPath(head, line)

        // Fine facial scan lines.
        for (i in 0..17) {
            val y = 43f + i * 7.5f
            line.color = 0x337DEBFF
            line.strokeWidth = .7f
            canvas.drawLine(76f, y, 184f, y, line)
        }

        // Brows and expressive eyes.
        val eyeY = 101f
        val gaze = if (listening) sin(t * 2.3f) * 3f else if (thinking) 3f else 0f
        line.color = 0xFFB9F6FF.toInt()
        line.strokeWidth = 3f
        canvas.drawLine(83f, 82f, 111f, 80f + if (thinking) -3f else 0f, line)
        canvas.drawLine(149f, 80f + if (thinking) -3f else 0f, 177f, 82f, line)
        for (x in listOf(97f, 163f)) {
            oval.set(x - 16f, eyeY - 10f * eyeOpen, x + 16f, eyeY + 10f * eyeOpen)
            fill.color = 0xFF07152D.toInt()
            canvas.drawOval(oval, fill)
            oval.inset(3f, 3f)
            fill.color = 0xFF55D6FF.toInt()
            canvas.drawOval(oval, fill)
            oval.set(x - 5f + gaze, eyeY - 5f * eyeOpen, x + 5f + gaze, eyeY + 5f * eyeOpen)
            fill.color = 0xFFFFFFFF.toInt()
            canvas.drawOval(oval, fill)
        }

        // Nose bridge and mouth; mouth opens in sync with live output amplitude.
        line.color = 0x8899EFFF.toInt()
        line.strokeWidth = 1.8f
        canvas.drawLine(130f, 105f, 125f, 132f, line)
        canvas.drawLine(125f, 132f, 135f, 134f, line)
        val open = if (speaking) 3f + audioLevel * 15f + (sin(t * 18f) + 1f) * 3f else if (listening) 2.5f else 1.5f
        oval.set(108f, 151f - open, 152f, 151f + open)
        fill.color = 0xFF170C36.toInt()
        canvas.drawOval(oval, fill)
        line.color = 0xFFFF8CFA.toInt()
        line.strokeWidth = 2f
        canvas.drawArc(oval, 5f, 170f, false, line)

        // Small orbiting particles.
        for (i in 0..7) {
            val a = t * (if (thinking) 1.8f else .65f) + i * (PI.toFloat() / 4f)
            val r = 116f + sin(t * 1.7f + i) * 3f
            fill.color = if (i % 2 == 0) 0xFF55D6FF.toInt() else 0xFFE879F9.toInt()
            canvas.drawCircle(130f + cos(a) * r, 130f + sin(a) * r, if (speaking) 2.8f else 2f, fill)
        }
        canvas.restore()

        if (isAttachedToWindow && visibility == VISIBLE && (listening || speaking || thinking || now - lastFrame < 1800L)) {
            lastFrame = now
            removeCallbacks(frameTick)
            postDelayed(frameTick, 40L)
        } else {
            removeCallbacks(frameTick)
        }
    }
}
