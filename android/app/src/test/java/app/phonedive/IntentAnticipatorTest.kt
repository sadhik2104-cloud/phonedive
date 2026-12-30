package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IntentAnticipatorTest {
    @Test
    fun predictsRepeatedRecentIntentInTheSameForegroundApp() {
        val now = System.currentTimeMillis()
        val turns = listOf(
            ConversationTurn("play MGR songs", "Spotify", "music playback verified", atMs = now - 30_000),
            ConversationTurn("play another song", "Spotify", "song playback verified", atMs = now - 10_000),
        )

        val prediction = IntentAnticipator.predict("com.spotify.music", turns)

        assertNotNull(prediction)
        assertEquals("media", prediction!!.category)
        assertTrue(prediction.confidence >= 0.58f)
        assertTrue(IntentAnticipator.statusLine(prediction).contains("music or video"))
    }

    @Test
    fun doesNotPredictFromUnrelatedConversation() {
        val turns = listOf(
            ConversationTurn("explain thermodynamics", "College notes", "answered a study question")
        )
        assertNull(IntentAnticipator.predict("com.android.settings", turns))
    }

    @Test
    fun predictionIsContextOnlyAndNeverAnExecutableCommand() {
        val prediction = AnticipatedIntent("messaging", "messages and replies", 0.8f, "WhatsApp")
        val hint = IntentAnticipator.promptHint(prediction)

        assertTrue(hint.contains("follow the user's actual words"))
        assertTrue(hint.contains("never perform an unstated action"))
        assertFalse(hint.contains("send now"))
    }
}
