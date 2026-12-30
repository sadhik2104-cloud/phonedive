package app.phonedive

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Lightweight holographic portrait. The face animates locally, and the mouth follows
 * the real output-audio level supplied by Gemini/OpenAI/Android TTS.
 */
class CosmicAvatarView(context: Context) : View(context) {
    private enum class Mood { NEUTRAL, HAPPY, CURIOUS, THINKING, CONCERNED, SURPRISED }

    private var listening = false
    private var speaking = false
    private var faceOnly = false
    private var audioLevel = 0f
    private var mood = Mood.NEUTRAL
    private var lastDescription = "SADHIK JARVIS avatar is ready"

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val facePath = Path()
    private val neckPath = Path()
    private val shoulderPath = Path()
    private val eyePath = Path()
    private val mouthPath = Path()
    private val oval = RectF()
    private val density = resources.displayMetrics.density

    fun setVoiceActivity(isListening: Boolean, isSpeaking: Boolean) {
        listening = isListening
        speaking = isSpeaking
        lastDescription = when {
            speaking -> "SADHIK JARVIS is speaking"
            listening -> "SADHIK JARVIS is listening"
            else -> "SADHIK JARVIS is ready"
        }
        contentDescription = lastDescription
        invalidate()
    }

    fun setFaceOnlyMode(enabled: Boolean) {
        faceOnly = enabled
        contentDescription = if (enabled) "Full-screen SADHIK JARVIS face" else "Animated SADHIK JARVIS holographic face"
        invalidate()
    }

    fun setAudioLevel(level: Float) {
        audioLevel = level.coerceIn(0f, 1f)
        if (speaking || listening) postInvalidateOnAnimation()
    }

    fun reactTo(text: String) {
        val t = text.lowercase()
        mood = when {
            t.contains("?") || listOf("why", "what", "how", "எப்படி", "ஏன்", "என்ன", "எதற்கு").any(t::contains) -> Mood.CURIOUS
            listOf("sorry", "failed", "error", "can't", "cannot", "முடியவில்லை", "தவறு").any(t::contains) -> Mood.CONCERNED
            listOf("done", "success", "completed", "great", "thanks", "thank you", "happy", "சரியாக", "முடிந்தது", "நன்றி", "சந்தோஷம்").any(t::contains) -> Mood.HAPPY
            listOf("thinking", "checking", "searching", "ஆராய்கிறேன்", "பார்க்கிறேன்").any(t::contains) -> Mood.THINKING
            listOf("wow", "surprise", "really", "உண்மையா").any(t::contains) -> Mood.SURPRISED
            else -> Mood.NEUTRAL
        }
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postInvalidateOnAnimation()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frameTick)
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) postInvalidateOnAnimation() else removeCallbacks(frameTick)
    }

    private val frameTick = Runnable {
        if (isAttachedToWindow && visibility == VISIBLE) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val now = SystemClock.uptimeMillis()
        val phase = now / 1800.0
        val d = density
        val cx = w * 0.5f + sin(phase * 0.32).toFloat() * 2.4f * d
        val cy = h * 0.43f + sin(phase * 0.72).toFloat() * 1.8f * d
        val rx = (if (faceOnly) min(w * 0.47f, h * 0.35f) else min(w * 0.315f, h * 0.285f)).coerceAtLeast(1f)
        val ry = rx * 1.24f
        val active = listening || speaking
        val primary = when {
            mood == Mood.CONCERNED -> 0xFFFF83B4.toInt()
            active -> 0xFF58E9FF.toInt()
            else -> 0xFFB68CFF.toInt()
        }
        val secondary = when {
            mood == Mood.HAPPY -> 0xFFFF83E8.toInt()
            mood == Mood.CONCERNED -> 0xFFFFACD3.toInt()
            else -> 0xFF8B73FF.toInt()
        }

        // Deep-space halo and animated orbital rings.
        fill.shader = RadialGradient(
            cx, cy, max(w, h) * 0.64f,
            intArrayOf(0x663C1A91, 0x33200B58, 0x00100622),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, fill)
        fill.shader = null

        val orbit = min(w, h) * 0.47f
        for (i in 0..2) {
            line.color = if (i == 0) 0x668C65FF else if (i == 1) 0x5552DCFF else 0x447E55FF
            line.strokeWidth = (if (i == 0) 2f else 1f) * d
            oval.set(cx - orbit + i * 5f * d, cy - orbit + i * 5f * d,
                cx + orbit - i * 5f * d, cy + orbit - i * 5f * d)
            canvas.drawArc(oval, (now / (42L + i * 13L) % 360L).toFloat(), 104f + i * 34f, false, line)
            canvas.drawArc(oval, 180f + (now / (55L + i * 9L) % 360L).toFloat(), 48f, false, line)
        }

        // Digital shoulders and neck.
        val shoulderTop = cy + ry * 0.63f
        shoulderPath.reset()
        shoulderPath.moveTo(cx - rx * 0.65f, shoulderTop)
        shoulderPath.cubicTo(cx - rx * 1.45f, shoulderTop + ry * 0.18f,
            cx - rx * 1.78f, h * 0.80f, cx - rx * 2.0f, h * 0.96f)
        shoulderPath.lineTo(cx + rx * 2.0f, h * 0.96f)
        shoulderPath.cubicTo(cx + rx * 1.78f, h * 0.80f,
            cx + rx * 1.45f, shoulderTop + ry * 0.18f, cx + rx * 0.65f, shoulderTop)
        shoulderPath.close()
        fill.shader = LinearGradient(0f, shoulderTop, 0f, h,
            intArrayOf(0xFF442C90.toInt(), 0xFF151044.toInt(), 0xFF08051E.toInt()), null, Shader.TileMode.CLAMP)
        canvas.drawPath(shoulderPath, fill)
        fill.shader = null
        line.color = 0x887D77FF.toInt()
        line.strokeWidth = 1.4f * d
        canvas.drawPath(shoulderPath, line)

        neckPath.reset()
        neckPath.moveTo(cx - rx * 0.43f, cy + ry * 0.50f)
        neckPath.lineTo(cx - rx * 0.33f, cy + ry * 1.18f)
        neckPath.quadTo(cx, cy + ry * 1.36f, cx + rx * 0.33f, cy + ry * 1.18f)
        neckPath.lineTo(cx + rx * 0.43f, cy + ry * 0.50f)
        neckPath.close()
        fill.shader = LinearGradient(cx - rx * 0.3f, cy, cx + rx * 0.3f, cy + ry,
            intArrayOf(0xFF9A6FF5.toInt(), 0xFF342277.toInt()), null, Shader.TileMode.CLAMP)
        canvas.drawPath(neckPath, fill)
        fill.shader = null

        // Face silhouette: softly tapered jaw with a luminous edge.
        facePath.reset()
        facePath.moveTo(cx, cy - ry)
        facePath.cubicTo(cx + rx * 0.67f, cy - ry * 1.02f, cx + rx * 0.98f, cy - ry * 0.55f, cx + rx * 0.91f, cy + ry * 0.14f)
        facePath.cubicTo(cx + rx * 0.86f, cy + ry * 0.72f, cx + rx * 0.43f, cy + ry * 1.03f, cx, cy + ry * 1.08f)
        facePath.cubicTo(cx - rx * 0.43f, cy + ry * 1.03f, cx - rx * 0.86f, cy + ry * 0.72f, cx - rx * 0.91f, cy + ry * 0.14f)
        facePath.cubicTo(cx - rx * 0.98f, cy - ry * 0.55f, cx - rx * 0.67f, cy - ry * 1.02f, cx, cy - ry)
        facePath.close()

        fill.shader = RadialGradient(cx - rx * 0.16f, cy - ry * 0.25f, ry * 1.5f,
            intArrayOf(0xFFB58CFF.toInt(), 0xFF6342C5.toInt(), 0xFF17113D.toInt()),
            floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP)
        canvas.drawPath(facePath, fill)
        fill.shader = null

        line.color = 0x5577E8FF
        line.strokeWidth = 7f * d
        canvas.drawPath(facePath, line)
        line.color = 0xFFB9A5FF.toInt()
        line.strokeWidth = 1.4f * d
        canvas.drawPath(facePath, line)

        // Circuit mesh is clipped to the face so the portrait reads as a digital hologram.
        val clip = canvas.save()
        canvas.clipPath(facePath)
        for (i in -4..4) {
            line.color = if (i % 2 == 0) 0x557EEBFF else 0x4468A0FF
            line.strokeWidth = 0.7f * d
            val y = cy + i * ry * 0.17f
            canvas.drawLine(cx - rx * 0.9f, y, cx + rx * 0.9f, y + sin(phase + i) .toFloat() * 4f * d, line)
        }
        for (i in -3..3) {
            line.color = 0x446FEAFF
            line.strokeWidth = 0.65f * d
            val x = cx + i * rx * 0.22f
            canvas.drawLine(x, cy - ry * 0.9f, x + cos(phase + i) .toFloat() * 6f * d, cy + ry * 0.9f, line)
        }
        for (i in 0..18) {
            val a = i * PI / 9.0 + phase * 0.12
            val px = cx + cos(a).toFloat() * rx * 0.83f
            val py = cy + sin(a).toFloat() * ry * 0.83f
            glow.color = if (i % 2 == 0) 0xFF9AF6FF.toInt() else 0xFFCE8BFF.toInt()
            canvas.drawCircle(px, py, (1.1f + if (active) 0.7f else 0f) * d, glow)
        }
        canvas.restoreToCount(clip)

        // Brows and eyes react to the selected expression.
        val blinkCycle = (now % 5100L).toFloat() / 5100f
        val blink = if (blinkCycle > 0.88f) ((blinkCycle - 0.88f) / 0.12f * PI).let { sin(it).toFloat() } else 0f
        val eyeOpen = when (mood) {
            Mood.SURPRISED -> 1.08f
            Mood.THINKING -> 0.78f
            else -> 1f
        } * (1f - 0.94f * blink.coerceIn(0f, 1f))
        val eyeY = cy - ry * 0.12f
        for (side in listOf(-1f, 1f)) {
            val ex = cx + side * rx * 0.39f
            val browLift = when (mood) {
                Mood.CURIOUS -> if (side > 0) 0.13f else 0.02f
                Mood.SURPRISED -> 0.15f
                Mood.CONCERNED -> -0.08f
                else -> 0.04f
            }
            line.color = 0xFF38216F.toInt()
            line.strokeWidth = 4f * d
            eyePath.reset()
            eyePath.moveTo(ex - rx * 0.20f, eyeY - ry * (0.19f + browLift))
            eyePath.quadTo(ex, eyeY - ry * (0.30f + browLift), ex + rx * 0.20f, eyeY - ry * (0.18f + browLift))
            canvas.drawPath(eyePath, line)

            eyePath.reset()
            eyePath.moveTo(ex - rx * 0.22f, eyeY)
            eyePath.quadTo(ex, eyeY - ry * 0.14f * eyeOpen, ex + rx * 0.22f, eyeY)
            eyePath.quadTo(ex, eyeY + ry * 0.09f * eyeOpen, ex - rx * 0.22f, eyeY)
            eyePath.close()
            fill.color = 0xFFE7D8FF.toInt()
            canvas.drawPath(eyePath, fill)
            val gazeX = sin(phase * 0.72).toFloat() * rx * 0.035f
            val gazeY = cos(phase * 0.58).toFloat() * ry * 0.018f
            fill.color = 0xFF24145E.toInt()
            canvas.drawCircle(ex + gazeX, eyeY + gazeY, rx * 0.092f * max(0.05f, eyeOpen), fill)
            fill.color = 0xFF56EFFF.toInt()
            canvas.drawCircle(ex + gazeX - rx * 0.018f, eyeY + gazeY - ry * 0.02f, rx * 0.036f, fill)
            fill.color = Color.WHITE
            canvas.drawCircle(ex + gazeX - rx * 0.035f, eyeY + gazeY - ry * 0.045f, rx * 0.018f, fill)
            line.color = 0xFF281457.toInt()
            line.strokeWidth = 1.6f * d
            canvas.drawPath(eyePath, line)
        }

        // Nose bridge and nostril highlights.
        line.color = 0xB8E0C5FF.toInt()
        line.strokeWidth = 1.8f * d
        eyePath.reset()
        eyePath.moveTo(cx, eyeY + ry * 0.02f)
        eyePath.cubicTo(cx - rx * 0.04f, cy + ry * 0.23f, cx - rx * 0.14f, cy + ry * 0.34f, cx - rx * 0.11f, cy + ry * 0.36f)
        eyePath.quadTo(cx, cy + ry * 0.43f, cx + rx * 0.11f, cy + ry * 0.36f)
        canvas.drawPath(eyePath, line)

        // Expression and speech-driven mouth animation.
        val mouthY = cy + ry * 0.59f
        val speakingOpen = if (speaking) 0.035f + audioLevel * 0.21f + abs(sin(phase * 2.1)).toFloat() * 0.065f else 0.012f
        val mouthHeight = when (mood) {
            Mood.SURPRISED -> max(speakingOpen, 0.095f)
            Mood.HAPPY -> max(speakingOpen, 0.025f)
            Mood.CONCERNED -> max(speakingOpen, 0.018f)
            else -> speakingOpen
        } * ry
        mouthPath.reset()
        mouthPath.moveTo(cx - rx * 0.22f, mouthY)
        mouthPath.quadTo(cx, mouthY + mouthHeight * (if (mood == Mood.HAPPY) -0.3f else 0.18f), cx + rx * 0.22f, mouthY)
        if (speaking || mood == Mood.SURPRISED) {
            mouthPath.quadTo(cx, mouthY + mouthHeight * 1.25f, cx - rx * 0.22f, mouthY)
            mouthPath.close()
            fill.shader = RadialGradient(cx, mouthY, rx * 0.24f,
                intArrayOf(0xFF21062F.toInt(), 0xFF7A287E.toInt()), null, Shader.TileMode.CLAMP)
            canvas.drawPath(mouthPath, fill)
            fill.shader = null
        } else {
            line.color = if (mood == Mood.HAPPY) 0xFFFFB5F1.toInt() else 0xFFEBCBFF.toInt()
            line.strokeWidth = 2.8f * d
            canvas.drawPath(mouthPath, line)
        }

        // Tiny moving stars orbit the portrait.
        for (i in 0..11) {
            val a = phase * 0.23 + i * PI / 6.0
            val px = cx + cos(a).toFloat() * orbit * 0.93f
            val py = cy + sin(a).toFloat() * orbit * 0.72f
            glow.color = if (i % 2 == 0) primary else secondary
            canvas.drawCircle(px, py, (1.5f + 0.8f * sin(phase + i).toFloat().coerceAtLeast(0f)) * d, glow)
        }

        removeCallbacks(frameTick)
        if (isAttachedToWindow && visibility == VISIBLE) postDelayed(frameTick, if (active) 34L else 60L)
    }
}

// CI validation marker for the 1.9.5 reactive avatar integration.
