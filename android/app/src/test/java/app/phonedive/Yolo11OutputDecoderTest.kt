package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Yolo11OutputDecoderTest {
    @Test
    fun detectsStandardYolo11ChannelsFirstTensorLayout() {
        val layout = Yolo11OutputDecoder.layout(longArrayOf(1, 84, 6300))
        assertNotNull(layout)
        assertEquals(84, layout!!.featureCount)
        assertEquals(6300, layout.boxCount)
        assertTrue(layout.channelsFirst)
    }

    @Test
    fun mapsLetterboxedYoloBoxBackToSourceFramePixels() {
        val layout = Yolo11OutputLayout(featureCount = 6, boxCount = 7, channelsFirst = true)
        val values = FloatArray(6 * 7)
        fun put(feature: Int, value: Float) { values[feature * 7] = value }
        // 480x640 source -> 640x480 input: 0.75 scale and 140px horizontal padding.
        put(0, 290f)
        put(1, 225f)
        put(2, 150f)
        put(3, 150f)
        put(4, 0.94f)
        put(5, 0.06f)

        val decoded = Yolo11OutputDecoder.decode(
            values = values,
            layout = layout,
            inputWidth = 640,
            inputHeight = 480,
            sourceWidth = 480,
            sourceHeight = 640,
            scale = 0.75f,
            padX = 140f,
            padY = 0f,
            confidenceThreshold = 0.55f,
            labels = listOf("person", "bicycle"),
        )

        assertEquals(1, decoded.size)
        assertEquals("person", decoded.single().label)
        assertEquals(0.94f, decoded.single().score, 0.0001f)
        assertEquals(100f, decoded.single().left, 0.0001f)
        assertEquals(200f, decoded.single().top, 0.0001f)
        assertEquals(300f, decoded.single().right, 0.0001f)
        assertEquals(400f, decoded.single().bottom, 0.0001f)
    }

    @Test
    fun appliesConfidenceThresholdBeforeReturningBoxes() {
        val layout = Yolo11OutputLayout(featureCount = 5, boxCount = 6, channelsFirst = true)
        val values = FloatArray(5 * 6)
        values[0] = 80f
        values[6] = 80f
        values[12] = 40f
        values[18] = 40f
        values[24] = 0.54f
        val decoded = Yolo11OutputDecoder.decode(
            values, layout, 640, 480, 640, 480, 1f, 0f, 0f, 0.55f, listOf("person")
        )
        assertTrue(decoded.isEmpty())
    }
}
