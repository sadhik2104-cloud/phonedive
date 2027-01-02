package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun explicitShortSendCommandsAreRoutedAwayFromDictation() {
        assertTrue(Safety.isSendActionCommand("send"))
        assertTrue(Safety.isSendActionCommand("Hey send it"))
        assertTrue(Safety.isSendActionCommand("send pannidu"))
        assertTrue(Safety.isSendActionCommand("message anuppu"))
        assertTrue(Safety.isSendActionCommand("அனுப்பிடு"))

        // A complete sentence that merely contains the word "send" remains dictation.
        assertFalse(Safety.isSendActionCommand("Please send me the file tomorrow"))
        assertFalse(Safety.isSendActionCommand("don't send it"))
        assertFalse(Safety.isSendActionCommand("draft only"))
        assertFalse(Safety.isSendActionCommand("Can you send a photo?"))
    }

    @Test
    fun sendCommandIsParsedAndMessagingSourcesAreAllowlisted() {
        assertEquals("send", Grammar.parse("send")?.verb)
        assertTrue(Safety.isSupportedMessagingPackage("com.whatsapp"))
        assertTrue(Safety.isSupportedMessagingPackage("org.telegram.messenger"))
        assertTrue(Safety.isSupportedMessagingPackage("com.google.android.gm"))
        assertFalse(Safety.isSupportedMessagingPackage("com.android.settings"))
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
