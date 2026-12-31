package app.phonedive

import java.util.ArrayDeque

/** One object returned by the model, expressed in the source frame's pixel coordinates. */
data class ObjectDetectionCandidate(
    val label: String,
    val score: Float,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

/** A detection that survived NMS and is stable enough to show to the user. */
data class StableObjectDetection(
    val label: String,
    val modelConfidence: Float,
    val temporalAgreement: Float,
    val observations: Int,
    val framesObserved: Int,
    /** Ranking score only; this is not a calibrated probability. */
    val rankingScore: Float,
    /** Latest source-frame pixel coordinates, retained for preview overlays. */
    val box: ObjectDetectionCandidate,
)

/**
 * Conservative post-processing for live object detection.
 *
 * The task model has its own detector post-processing. This second, class-aware NMS pass
 * removes duplicate boxes that remain in the returned results. Temporal voting prevents a
 * single weak frame from being announced as a certain object.
 */
class ObjectDetectionPostProcessor(
    confidenceThreshold: Float = MIN_MODEL_CONFIDENCE,
    private val nmsIouThreshold: Float = NMS_IOU_THRESHOLD,
    private val temporalIouThreshold: Float = TEMPORAL_MATCH_IOU,
    private val historyDepth: Int = HISTORY_DEPTH,
    private val minimumObservations: Int = MIN_STABLE_OBSERVATIONS,
    private val immediateConfidence: Float = IMMEDIATE_CONFIDENCE,
    private val modelWeight: Float = MODEL_WEIGHT,
    private val stabilityWeight: Float = STABILITY_WEIGHT,
) {
    private val recentFrames = ArrayDeque<List<ObjectDetectionCandidate>>()
    @Volatile private var activeConfidenceThreshold = confidenceThreshold

    val confidenceThreshold: Float get() = activeConfidenceThreshold

    @Synchronized
    fun setConfidenceThreshold(value: Float) {
        require(value in 0.20f..0.90f)
        activeConfidenceThreshold = value
        recentFrames.clear()
    }

    init {
        require(confidenceThreshold in 0f..1f)
        require(nmsIouThreshold in 0f..1f)
        require(temporalIouThreshold in 0f..1f)
        require(historyDepth >= 1)
        require(minimumObservations in 1..historyDepth)
        require(immediateConfidence in 0f..1f)
        require(modelWeight >= 0f && stabilityWeight >= 0f)
        require(kotlin.math.abs(modelWeight + stabilityWeight - 1f) < 0.0001f)
    }

    @Synchronized
    fun process(input: List<ObjectDetectionCandidate>): List<StableObjectDetection> {
        val threshold = activeConfidenceThreshold
        val valid = input.filter { candidate ->
            candidate.label.isNotBlank() &&
                candidate.score.isFinite() &&
                candidate.score in threshold..1f &&
                candidate.left.isFinite() && candidate.top.isFinite() &&
                candidate.right.isFinite() && candidate.bottom.isFinite() &&
                candidate.right > candidate.left && candidate.bottom > candidate.top
        }

        val filtered = suppressOverlaps(valid)
        recentFrames.addLast(filtered)
        while (recentFrames.size > historyDepth) recentFrames.removeFirst()

        val frames = recentFrames.toList()
        return filtered.mapNotNull { candidate ->
            val sameObjectFrames = frames.count { frame ->
                frame.any { previous ->
                    previous.label.equals(candidate.label, ignoreCase = true) &&
                        intersectionOverUnion(candidate, previous) >= temporalIouThreshold
                }
            }
            val agreement = sameObjectFrames.toFloat() / frames.size.coerceAtLeast(1)
            val isStable = sameObjectFrames >= minimumObservations ||
                candidate.score >= immediateConfidence
            if (!isStable) return@mapNotNull null

            StableObjectDetection(
                label = candidate.label,
                modelConfidence = candidate.score,
                temporalAgreement = agreement,
                observations = sameObjectFrames,
                framesObserved = frames.size,
                rankingScore = candidate.score * modelWeight + agreement * stabilityWeight,
                box = candidate,
            )
        }.sortedByDescending { it.rankingScore }
    }

    @Synchronized
    fun reset() {
        recentFrames.clear()
    }

    /** Class-aware Non-Maximum Suppression; the highest-score box wins each overlap group. */
    internal fun suppressOverlaps(
        candidates: List<ObjectDetectionCandidate>,
    ): List<ObjectDetectionCandidate> {
        val kept = ArrayList<ObjectDetectionCandidate>()
        for (candidate in candidates.sortedByDescending { it.score }) {
            val duplicate = kept.any { selected ->
                selected.label.equals(candidate.label, ignoreCase = true) &&
                    intersectionOverUnion(selected, candidate) >= nmsIouThreshold
            }
            if (!duplicate) kept += candidate
        }
        return kept
    }

    companion object {
        const val MIN_MODEL_CONFIDENCE = 0.55f
        const val NMS_IOU_THRESHOLD = 0.50f
        const val TEMPORAL_MATCH_IOU = 0.30f
        const val HISTORY_DEPTH = 4
        const val MIN_STABLE_OBSERVATIONS = 2
        const val IMMEDIATE_CONFIDENCE = 0.88f
        const val MODEL_WEIGHT = 0.80f
        const val STABILITY_WEIGHT = 0.20f

        /** IoU = intersection area / (area A + area B - intersection area). */
        fun intersectionOverUnion(
            a: ObjectDetectionCandidate,
            b: ObjectDetectionCandidate,
        ): Float {
            val intersectionWidth = (minOf(a.right, b.right) - maxOf(a.left, b.left)).coerceAtLeast(0f)
            val intersectionHeight = (minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)).coerceAtLeast(0f)
            val intersection = intersectionWidth * intersectionHeight
            if (intersection <= 0f) return 0f

            val areaA = (a.right - a.left) * (a.bottom - a.top)
            val areaB = (b.right - b.left) * (b.bottom - b.top)
            val union = areaA + areaB - intersection
            return if (union > 0f) (intersection / union).coerceIn(0f, 1f) else 0f
        }
    }
}
