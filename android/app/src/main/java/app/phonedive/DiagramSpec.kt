package app.phonedive

import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

data class DiagramObject(
    val type: String,
    val x: Float,
    val y: Float,
    val z: Float,
    val width: Float,
    val height: Float,
    val depth: Float,
    val label: String,
    val color: String,
)

data class DiagramSpec(
    val title: String,
    val caption: String,
    val objects: List<DiagramObject>,
)

/** Validates model-generated JSON before it reaches the native Canvas renderer. */
object DiagramSpecParser {
    private val supported = setOf("box", "cylinder", "sphere")

    fun parse(raw: String): DiagramSpec? = runCatching {
        require(raw.length in 2..16_000) { "diagram JSON size is invalid" }
        val root = JSONObject(raw)
        val array = root.optJSONArray("objects") ?: return null
        val objects = ArrayList<DiagramObject>()
        val count = min(array.length(), 18)
        for (i in 0 until count) {
            val item = array.optJSONObject(i) ?: continue
            val type = item.optString("type", "box").lowercase()
            if (type !in supported) continue
            objects += DiagramObject(
                type = type,
                x = bounded(item.optDouble("x", 0.0), -4.0, 4.0).toFloat(),
                y = bounded(item.optDouble("y", 0.0), -4.0, 4.0).toFloat(),
                z = bounded(item.optDouble("z", 0.0), -4.0, 4.0).toFloat(),
                width = bounded(item.optDouble("w", 1.0), 0.2, 4.0).toFloat(),
                height = bounded(item.optDouble("h", 1.0), 0.2, 4.0).toFloat(),
                depth = bounded(item.optDouble("d", 1.0), 0.2, 4.0).toFloat(),
                label = item.optString("label", "").take(48),
                color = safeColor(item.optString("color", "#8B5CF6"), i),
            )
        }
        if (objects.isEmpty()) return null
        DiagramSpec(
            title = root.optString("title", "3D Concept").take(72),
            caption = root.optString("caption", "Illustrative 3D concept — dimensions are not to scale.").take(180),
            objects = objects,
        )
    }.getOrNull()

    private fun bounded(value: Double, low: Double, high: Double): Double {
        val safe = if (value.isFinite()) value else 1.0
        return max(low, min(high, safe))
    }

    private fun safeColor(value: String, index: Int): String =
        if (Regex("^#[0-9A-Fa-f]{6}$").matches(value)) value.uppercase()
        else PALETTE[index % PALETTE.size]

    private val PALETTE = listOf("#8B5CF6", "#06B6D4", "#F59E0B", "#10B981", "#EC4899", "#3B82F6")
}
