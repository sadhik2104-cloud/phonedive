package app.phonedive

import java.util.ArrayDeque
import kotlin.math.hypot
import kotlin.math.max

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
    /** Timestamp-aware, smoothed source-frame bounding box. */
    val box: ObjectDetectionCandidate,
    /** Stable identity while the same object remains in view. */
    val trackId: Long = 0L,
)

/**
 * Class-aware NMS plus short-term object tracking for live camera frames.
 *
 * Each detection is associated with a nearby same-class track using IoU and centre distance.
 * Bounding boxes are exponentially smoothed to reduce jitter while adapting quickly to motion.
 * Frame timestamps reset stale tracks and prevent out-of-order results from moving an anchor back.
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
    private data class Track(
        val id: Long,
        val label: String,
        var box: ObjectDetectionCandidate,
        var lastSeenTimestampNs: Long,
        var missedFrames: Int = 0,
    )

    private data class TrackedDetection(
        val candidate: ObjectDetectionCandidate,
        val trackId: Long,
    )

    private val recentFrames = ArrayDeque<List<TrackedDetection>>()
    private val tracks = ArrayList<Track>()
    private var nextTrackId = 1L
    private var lastFrameTimestampNs = 0L
    private var syntheticFrameTimestampNs = 0L
    @Volatile private var activeConfidenceThreshold = confidenceThreshold

    val confidenceThreshold: Float get() = activeConfidenceThreshold

    @Synchronized
    fun setConfidenceThreshold(value: Float) {
        require(value in 0.20f..0.90f)
        activeConfidenceThreshold = value
        reset()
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
    fun process(
        input: List<ObjectDetectionCandidate>,
        frameTimestampNs: Long = 0L,
    ): List<StableObjectDetection> {
        val timestamp = if (frameTimestampNs > 0L) {
            frameTimestampNs
        } else {
            maxOf(syntheticFrameTimestampNs, lastFrameTimestampNs) + SYNTHETIC_FRAME_INTERVAL_NS
        }
        if (lastFrameTimestampNs > 0L && timestamp <= lastFrameTimestampNs) return emptyList()
        if (lastFrameTimestampNs > 0L && timestamp - lastFrameTimestampNs > MAX_TRACK_GAP_NS) {
            recentFrames.clear()
            tracks.clear()
        }
        lastFrameTimestampNs = timestamp
        syntheticFrameTimestampNs = maxOf(syntheticFrameTimestampNs, timestamp)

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
        val tracked = anchorDetections(filtered, timestamp)
        recentFrames.addLast(tracked)
        while (recentFrames.size > historyDepth) recentFrames.removeFirst()

        val frames = recentFrames.toList()
        return tracked.mapNotNull { item ->
            val candidate = item.candidate
            val sameObjectFrames = frames.count { frame ->
                frame.any { previous -> previous.trackId == item.trackId }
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
                trackId = item.trackId,
            )
        }.sortedByDescending { it.rankingScore }
    }

    private fun anchorDetections(
        candidates: List<ObjectDetectionCandidate>,
        timestampNs: Long,
    ): List<TrackedDetection> {
        val matchedIds = HashSet<Long>()
        val output = ArrayList<TrackedDetection>(candidates.size)

        for (candidate in candidates.sortedByDescending { it.score }) {
            val match = tracks.asSequence()
                .filter { it.id !in matchedIds && it.label.equals(candidate.label, ignoreCase = true) }
                .mapNotNull { track ->
                    val iou = intersectionOverUnion(candidate, track.box)
                    val dx = centerX(candidate) - centerX(track.box)
                    val dy = centerY(candidate) - centerY(track.box)
                    val distance = hypot(dx, dy)
                    val scale = max(
                        max(width(candidate), height(candidate)),
                        max(width(track.box), height(track.box)),
                    ).coerceAtLeast(1f)
                    if (iou < TRACK_MIN_IOU && distance > scale * TRACK_MAX_CENTER_DISTANCE_SCALE) {
                        null
                    } else {
                        val proximity = 1f - (distance / (scale * TRACK_MAX_CENTER_DISTANCE_SCALE)).coerceIn(0f, 1f)
                        track to (iou * 0.75f + proximity * 0.25f)
                    }
                }
                .maxByOrNull { it.second }
                ?.first

            if (match == null) {
                val track = Track(nextTrackId++, candidate.label, candidate, timestampNs)
                tracks += track
                matchedIds += track.id
                output += TrackedDetection(candidate, track.id)
            } else {
                val elapsedNs = (timestampNs - match.lastSeenTimestampNs).coerceAtLeast(0L)
                val alpha = when {
                    elapsedNs >= FAST_RECOVERY_GAP_NS -> 0.84f
                    elapsedNs <= FAST_FRAME_GAP_NS -> 0.54f
                    else -> 0.68f
                }
                val anchored = blend(match.box, candidate, alpha)
                match.box = anchored
                match.lastSeenTimestampNs = timestampNs
                match.missedFrames = 0
                matchedIds += match.id
                output += TrackedDetection(anchored, match.id)
            }
        }

        tracks.forEach { track ->
            if (track.id !in matchedIds) track.missedFrames++
        }
        tracks.removeAll { track ->
            track.missedFrames > MAX_MISSED_FRAMES ||
                timestampNs - track.lastSeenTimestampNs > MAX_TRACK_GAP_NS
        }
        return output
    }

    private fun blend(
        previous: ObjectDetectionCandidate,
        current: ObjectDetectionCandidate,
        alpha: Float,
    ) = current.copy(
        left = previous.left + (current.left - previous.left) * alpha,
        top = previous.top + (current.top - previous.top) * alpha,
        right = previous.right + (current.right - previous.right) * alpha,
        bottom = previous.bottom + (current.bottom - previous.bottom) * alpha,
    )

    @Synchronized
    fun reset() {
        recentFrames.clear()
        tracks.clear()
        lastFrameTimestampNs = 0L
        syntheticFrameTimestampNs = 0L
        nextTrackId = 1L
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
        private const val TRACK_MIN_IOU = 0.08f
        private const val TRACK_MAX_CENTER_DISTANCE_SCALE = 0.70f
        private const val MAX_MISSED_FRAMES = 3
        private const val SYNTHETIC_FRAME_INTERVAL_NS = 250_000_000L
        private const val FAST_FRAME_GAP_NS = 120_000_000L
        private const val FAST_RECOVERY_GAP_NS = 450_000_000L
        private const val MAX_TRACK_GAP_NS = 900_000_000L

        private fun centerX(box: ObjectDetectionCandidate) = (box.left + box.right) * 0.5f
        private fun centerY(box: ObjectDetectionCandidate) = (box.top + box.bottom) * 0.5f
        private fun width(box: ObjectDetectionCandidate) = box.right - box.left
        private fun height(box: ObjectDetectionCandidate) = box.bottom - box.top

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
