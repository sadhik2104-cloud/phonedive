package app.phonedive

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.max

data class CameraDetectionBox(
    val label: String,
    val confidence: Float,
    val bounds: RectF,
)

class CameraDetectionOverlay(context: Context) : View(context) {
    @Volatile private var detections: List<CameraDetectionBox> = emptyList()
    private val density = resources.displayMetrics.density
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(38, 238, 180)
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
    }
    private val labelBackground = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xD9101820.toInt()
        style = Paint.Style.FILL
    }
    private val labelText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 12f * density
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setDetections(items: List<CameraDetectionBox>) {
        detections = items.map { it.copy(bounds = RectF(it.bounds)) }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        for (item in detections) {
            val bounds = RectF(item.bounds)
            if (bounds.width() < 2f || bounds.height() < 2f) continue
            canvas.drawRoundRect(bounds, 5f * density, 5f * density, outline)
            val label = "${item.label} ${(item.confidence * 100f).toInt()}%"
            val textWidth = labelText.measureText(label)
            val labelHeight = labelText.textSize + 8f * density
            val left = bounds.left.coerceIn(0f, max(0f, width - textWidth - 12f * density))
            val top = (bounds.top - labelHeight).coerceAtLeast(0f)
            val labelBox = RectF(left, top, left + textWidth + 12f * density, top + labelHeight)
            canvas.drawRoundRect(labelBox, 4f * density, 4f * density, labelBackground)
            canvas.drawText(
                label,
                labelBox.left + 6f * density,
                labelBox.bottom - 4f * density,
                labelText,
            )
        }
    }
}
