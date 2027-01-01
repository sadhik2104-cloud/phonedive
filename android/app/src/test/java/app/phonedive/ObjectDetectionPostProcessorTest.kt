package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ObjectDetectionPostProcessorTest {
    private fun box(
        label: String,
        score: Float,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
    ) = ObjectDetectionCandidate(label, score, left, top, right, bottom)

    @Test
    fun intersectionOverUnionUsesIntersectionOverUnionArea() {
        val a = box("bottle", 0.9f, 0f, 0f, 100f, 100f)
        val b = box("bottle", 0.8f, 50f, 50f, 150f, 150f)

        assertEquals(2500f / 17500f, ObjectDetectionPostProcessor.intersectionOverUnion(a, b), 0.0001f)
    }

    @Test
    fun nmsRemovesOverlappingSameClassBoxesButKeepsDifferentClasses() {
        val processor = ObjectDetectionPostProcessor()
        val detections = listOf(
            box("bottle", 0.93f, 0f, 0f, 100f, 100f),
            box("bottle", 0.78f, 10f, 10f, 110f, 110f),
            box("cup", 0.74f, 10f, 10f, 110f, 110f),
        )

        val kept = processor.suppressOverlaps(detections)

        assertEquals(2, kept.size)
        assertTrue(kept.any { it.label == "bottle" && it.score == 0.93f })
        assertTrue(kept.any { it.label == "cup" })
    }

    @Test
    fun weakSingleFrameDetectionIsHeldUntilItRepeats() {
        val processor = ObjectDetectionPostProcessor()
        val candidate = box("cell phone", 0.70f, 20f, 20f, 180f, 180f)

        assertTrue(processor.process(listOf(candidate)).isEmpty())
        val stable = processor.process(listOf(candidate))

        assertEquals(1, stable.size)
        assertEquals(2, stable.single().observations)
        assertEquals(0.76f, stable.single().rankingScore, 0.0001f)
    }

    @Test
    fun highConfidenceDetectionCanAppearImmediately() {
        val processor = ObjectDetectionPostProcessor()
        val stable = processor.process(listOf(box("person", 0.92f, 0f, 0f, 100f, 180f)))

        assertEquals(1, stable.size)
        assertEquals(1, stable.single().observations)
    }

    @Test
    fun confidenceThresholdCanBeChangedAndClearsPreviousFrameHistory() {
        val processor = ObjectDetectionPostProcessor(confidenceThreshold = 0.55f)
        val candidate = box("bottle", 0.70f, 10f, 20f, 110f, 220f)
        assertTrue(processor.process(listOf(candidate)).isEmpty())
        assertEquals(1, processor.process(listOf(candidate)).size)

        processor.setConfidenceThreshold(0.75f)
        assertTrue(processor.process(listOf(candidate)).isEmpty())
        assertEquals(0.75f, processor.confidenceThreshold, 0.0001f)
    }

    @Test
    fun stableDetectionRetainsItsOriginalBoundingBoxCoordinates() {
        val processor = ObjectDetectionPostProcessor()
        val candidate = box("laptop", 0.80f, 12f, 24f, 212f, 324f)
        processor.process(listOf(candidate))
        val stable = processor.process(listOf(candidate)).single()
        assertEquals(12f, stable.box.left, 0.0001f)
        assertEquals(24f, stable.box.top, 0.0001f)
        assertEquals(212f, stable.box.right, 0.0001f)
        assertEquals(324f, stable.box.bottom, 0.0001f)
    }

    @Test
    fun objectAnchorSmoothsSmallFrameToFrameBoxJitter() {
        val processor = ObjectDetectionPostProcessor()
        val first = box("bottle", 0.90f, 10f, 10f, 110f, 110f)
        val second = box("bottle", 0.91f, 20f, 20f, 120f, 120f)

        processor.process(listOf(first), 1_000_000_000L)
        val tracked = processor.process(listOf(second), 1_250_000_000L).single()

        assertTrue(tracked.box.left > first.left)
        assertTrue(tracked.box.left < second.left)
        assertEquals(1L, tracked.trackId)
    }

    @Test
    fun sameObjectKeepsTrackIdWhileMovingAcrossFrames() {
        val processor = ObjectDetectionPostProcessor()
        val first = box("person", 0.95f, 10f, 10f, 110f, 180f)
        val next = box("person", 0.94f, 40f, 12f, 140f, 182f)

        val a = processor.process(listOf(first), 1_000_000_000L).single()
        val b = processor.process(listOf(next), 1_250_000_000L).single()

        assertEquals(a.trackId, b.trackId)
    }

    @Test
    fun outOfOrderCameraFrameCannotMoveObjectAnchorBackwards() {
        val processor = ObjectDetectionPostProcessor()
        val first = box("laptop", 0.93f, 10f, 10f, 110f, 110f)
        val later = box("laptop", 0.94f, 30f, 10f, 130f, 110f)

        processor.process(listOf(first), 1_000_000_000L)
        val newer = processor.process(listOf(later), 1_250_000_000L).single()
        val stale = processor.process(listOf(first), 1_100_000_000L)

        assertTrue(stale.isEmpty())
        assertTrue(newer.box.left > first.left)
    }

    @Test
    fun nmsAndTemporalWeightsSumToOne() {
        assertEquals(
            1f,
            ObjectDetectionPostProcessor.MODEL_WEIGHT + ObjectDetectionPostProcessor.STABILITY_WEIGHT,
            0.0001f,
        )
    }
}
