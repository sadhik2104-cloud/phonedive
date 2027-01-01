package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppSafetyTest {
    @Test
    fun contactTargetMustMatchExactlyInsteadOfOpeningASimilarChat() {
        val contacts = listOf("Sadiq Basha", "Sadiq", "Sadiqa")
        val exact = TargetResolver.resolve(
            query = "Sadiq",
            candidates = contacts,
            label = { it },
            preferInteractive = { true },
            allowSubstring = false,
        )
        assertTrue(exact is TargetResolution.Unique)
        assertEquals("Sadiq", (exact as TargetResolution.Unique).item)

        val partial = TargetResolver.resolve(
            query = "Sadi",
            candidates = contacts,
            label = { it },
            preferInteractive = { true },
            allowSubstring = false,
        )
        assertEquals(TargetResolution.NotFound, partial)
    }

    @Test
    fun duplicateExactChatNamesAreReportedAsAmbiguous() {
        val contacts = listOf("Workshop", "Workshop", "Workshop Admin")
        val result = TargetResolver.resolve(
            query = "Workshop",
            candidates = contacts,
            label = { it },
            preferInteractive = { true },
            allowSubstring = false,
        )
        assertTrue(result is TargetResolution.Ambiguous)
    }
}
