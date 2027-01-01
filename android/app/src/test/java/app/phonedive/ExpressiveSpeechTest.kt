package app.phonedive

import org.junit.Assert.assertTrue
import org.junit.Test

class ExpressiveSpeechTest {
    @Test
    fun naturalDeliveryIncludesBreathLaughterAndRestrainedFryControls() {
        val style = ExpressiveSpeech.metadataStyle(
            text = "That was a funny joke, haha! Great work.",
            responseStyle = "friendly",
            adaptive = true,
            voiceSpeed = 1f,
        ).lowercase()
        assertTrue(style.contains("breath"))
        assertTrue(style.contains("chuckle"))
        assertTrue(style.contains("vocal fry"))
        assertTrue(style.contains("pitch"))
    }

    @Test
    fun urgentSpeechSuppressesLaughterAndVocalFry() {
        val style = ExpressiveSpeech.metadataStyle(
            text = "Warning: danger, stop now!",
            responseStyle = "direct",
            adaptive = true,
            voiceSpeed = 1f,
        ).lowercase()
        assertTrue(style.contains("no laughter"))
        assertTrue(style.contains("no vocal fry"))
    }
}
