package app.phonedive

/** YOLO11 detection-head tensor layout decoded into source-frame pixel coordinates. */
data class Yolo11OutputLayout(
    val featureCount: Int,
    val boxCount: Int,
    val channelsFirst: Boolean,
)

object Yolo11OutputDecoder {
    fun layout(shape: LongArray): Yolo11OutputLayout? {
        if (shape.size != 3 || shape[0] != 1L) return null
        val first = shape[1].takeIf { it > 0L }?.toInt() ?: return null
        val second = shape[2].takeIf { it > 0L }?.toInt() ?: return null
        val features = minOf(first, second)
        val boxes = maxOf(first, second)
        if (features !in 5..256 || boxes <= features) return null
        return Yolo11OutputLayout(features, boxes, first == features)
    }

    /** Standard YOLO11 detect output: xywh followed by class scores, with no objectness channel. */
    fun decode(
        values: FloatArray,
        layout: Yolo11OutputLayout,
        inputWidth: Int,
        inputHeight: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        scale: Float,
        padX: Float,
        padY: Float,
        confidenceThreshold: Float,
        labels: List<String>,
        maxDetections: Int = 80,
    ): List<ObjectDetectionCandidate> {
        if (values.size < layout.featureCount * layout.boxCount ||
            inputWidth <= 0 || inputHeight <= 0 || sourceWidth <= 0 || sourceHeight <= 0 ||
            !scale.isFinite() || scale <= 0f || confidenceThreshold !in 0f..1f
        ) return emptyList()

        fun value(boxIndex: Int, featureIndex: Int): Float {
            val index = if (layout.channelsFirst) {
                featureIndex * layout.boxCount + boxIndex
            } else {
                boxIndex * layout.featureCount + featureIndex
            }
            return values.getOrElse(index) { Float.NaN }
        }

        val decoded = ArrayList<ObjectDetectionCandidate>()
        for (boxIndex in 0 until layout.boxCount) {
            val centerX = value(boxIndex, 0)
            val centerY = value(boxIndex, 1)
            val boxWidth = value(boxIndex, 2)
            val boxHeight = value(boxIndex, 3)
            if (!centerX.isFinite() || !centerY.isFinite() ||
                !boxWidth.isFinite() || !boxHeight.isFinite() ||
                boxWidth <= 0f || boxHeight <= 0f
            ) continue

            var bestClass = -1
            var bestScore = 0f
            for (feature in 4 until layout.featureCount) {
                val score = value(boxIndex, feature)
                if (score.isFinite() && score > bestScore) {
                    bestScore = score
                    bestClass = feature - 4
                }
            }
            if (bestClass < 0 || bestScore < confidenceThreshold) continue

            val left = ((centerX - boxWidth / 2f - padX) / scale)
                .coerceIn(0f, sourceWidth.toFloat())
            val top = ((centerY - boxHeight / 2f - padY) / scale)
                .coerceIn(0f, sourceHeight.toFloat())
            val right = ((centerX + boxWidth / 2f - padX) / scale)
                .coerceIn(0f, sourceWidth.toFloat())
            val bottom = ((centerY + boxHeight / 2f - padY) / scale)
                .coerceIn(0f, sourceHeight.toFloat())
            if (right <= left || bottom <= top) continue

            decoded += ObjectDetectionCandidate(
                label = labels.getOrElse(bestClass) { "class_$bestClass" },
                score = bestScore.coerceIn(0f, 1f),
                left = left,
                top = top,
                right = right,
                bottom = bottom,
            )
        }
        return decoded.sortedByDescending { it.score }.take(maxDetections)
    }
}
