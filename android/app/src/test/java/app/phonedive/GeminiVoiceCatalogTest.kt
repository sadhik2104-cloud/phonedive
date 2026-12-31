package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiVoiceCatalogTest {
    @Test
    fun exposesAllThirtyDocumentedPrebuiltVoices() {
        assertEquals(30, GeminiVoiceCatalog.all.size)
        assertEquals(30, GeminiVoiceCatalog.all.map { it.name }.distinct().size)
    }

    @Test
    fun includesFemaleAndMaleVoiceChoices() {
        assertEquals(14, GeminiVoiceCatalog.female.size)
        assertEquals(16, GeminiVoiceCatalog.male.size)
        assertTrue(GeminiVoiceCatalog.all.all { it.gender == "Female" || it.gender == "Male" })
    }

    @Test
    fun labelsLedaAsYouthfulAdultRatherThanAChildVoice() {
        val leda = GeminiVoiceCatalog.find("Leda")
        assertNotNull(leda)
        assertEquals("Female", leda?.gender)
        assertEquals("Youthful adult", leda?.character)
    }
}
