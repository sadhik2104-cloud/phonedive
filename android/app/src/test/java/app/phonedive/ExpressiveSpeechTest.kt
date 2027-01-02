package app.phonedive

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpressiveSpeechTest {
    @Test
    fun expressiveVoiceUsesProsodyAndEmotionWithoutAddedSoundEffects() {
        val style = ExpressiveSpeech.metadataStyle(
            text = "That was a funny joke, haha! Great work.",
            responseStyle = "friendly",
            adaptive = true,
            voiceSpeed = 1f,
        ).lowercase()
        assertTrue(style.contains("pitch"))
        assertTrue(style.contains("phrase rhythm"))
        assertTrue(style.contains("positive") || style.contains("playful"))
        assertFalse(style.contains("breath"))
        assertFalse(style.contains("laughter"))
        assertFalse(style.contains("chuckle"))
        assertFalse(style.contains("vocal fry"))
    }

    @Test
    fun singingMetadataRequestsAMelodicPerformance() {
        val style = ExpressiveSpeech.metadataStyle(
            text = "A new song about the stars.",
            responseStyle = "expressive",
            adaptive = true,
            voiceSpeed = 1.12f,
            singing = true,
        ).lowercase()
        assertTrue(style.contains("genuine melodic sung vocal"))
        assertTrue(style.contains("not spoken or read aloud"))
        assertTrue(style.contains("natural close-mic"))
    }

    @Test
    fun urgentSpeechKeepsFirmProsodyAndAvoidsDecorativeEffects() {
        val style = ExpressiveSpeech.metadataStyle(
            text = "Warning: danger, stop now!",
            responseStyle = "direct",
            adaptive = true,
            voiceSpeed = 1f,
        ).lowercase()
        assertTrue(style.contains("firm controlled delivery"))
        assertTrue(style.contains("critical words"))
        assertFalse(style.contains("laughter"))
        assertFalse(style.contains("vocal fry"))
    }

    @Test
    fun questionsReceiveMeaningBasedIntonation() {
        val style = ExpressiveSpeech.metadataStyle(
            text = "Can you check this?",
            responseStyle = "natural",
            adaptive = true,
            voiceSpeed = 1f,
        ).lowercase()
        assertTrue(style.contains("natural rise"))
        assertTrue(style.contains("curious and attentive"))
    }
}
