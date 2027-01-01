package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiLiveModelsTest {
    @Test
    fun defaultIsGeminiFourLive() {
        assertEquals("gemini-4-live", GeminiLiveModels.DEFAULT_MODEL)
        assertEquals("gemini-4-live", GeminiLiveModels.normalize(null))
    }

    @Test
    fun legacyLowTierAndUnverifiedModelsAreNeverSelected() {
        for (legacy in listOf(
            "gemini-3.8-live",
            "gemini-live-2.5-flash-native-audio",
            "gemini-live-1",
            "gemini-4-hydrogen",
            "unknown-model",
        )) {
            assertEquals("gemini-4-live", GeminiLiveModels.normalize(legacy))
        }
        assertFalse(GeminiLiveModels.options.any { it.id.contains("3.8") || it.id.contains("2.5") })
    }

    @Test
    fun pickerOnlyContainsVerifiedGeminiFourLiveApiModel() {
        assertEquals(listOf("gemini-4-live"), GeminiLiveModels.options.map { it.id })
        assertTrue(GeminiLiveModels.description("gemini-4-live").contains("low-latency"))
    }
}
