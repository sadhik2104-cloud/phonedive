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
    fun positiveStatusUsesWarmthWithoutInventedLaughter() {
        val style = ExpressiveSpeech.metadataStyle(
            text = "Task completed successfully.",
            responseStyle = "friendly",
            adaptive = true,
            voiceSpeed = 1f,
        ).lowercase()
        assertTrue(style.contains("smiling voice"))
        assertTrue(style.contains("do not add a chuckle"))
    }

    @Test
    fun humorousWordingAllowsOnlyRestrainedChuckles() {
        val style = ExpressiveSpeech.metadataStyle(
            text = "That joke was hilarious, haha!",
            responseStyle = "natural",
            adaptive = true,
            voiceSpeed = 1f,
        ).lowercase()
        assertTrue(style.contains("brief restrained natural chuckle"))
        assertTrue(style.contains("varied phrase rhythm"))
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
