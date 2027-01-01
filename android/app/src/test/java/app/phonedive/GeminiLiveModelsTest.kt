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
    fun legacyAndLowTierModelsAreNeverSelected() {
        for (legacy in listOf(
            "gemini-3.8-live",
            "gemini-live-2.5-flash-native-audio",
            "gemini-2.5-flash-native-audio-preview-12-2025",
            "unknown-model",
        )) {
            assertEquals("gemini-4-live", GeminiLiveModels.normalize(legacy))
        }
        assertFalse(GeminiLiveModels.options.any { it.id.contains("3.8") || it.id.contains("2.5") })
    }

    @Test
    fun onlyGeminiFourAndNewerLiveModelsAreShown() {
        assertEquals(
            listOf("gemini-4-live", "gemini-live-1"),
            GeminiLiveModels.options.map { it.id },
        )
        assertTrue(GeminiLiveModels.description("gemini-live-1").contains("paid", ignoreCase = true))
    }
}
