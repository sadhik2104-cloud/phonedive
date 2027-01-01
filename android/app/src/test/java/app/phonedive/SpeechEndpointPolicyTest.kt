package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechEndpointPolicyTest {
    @Test
    fun completePhraseKeepsTheFastConfiguredEndpoint() {
        assertEquals(350, AdaptiveSpeechEndpoint.thresholdMs(350, "open WhatsApp"))
    }

    @Test
    fun incompleteCodeSwitchedCommandGetsTimeToFinish() {
        assertEquals(350, AdaptiveSpeechEndpoint.thresholdMs(350, "open WhatsApp"))
        assertEquals(610, AdaptiveSpeechEndpoint.thresholdMs(350, "open WhatsApp and"))
        assertEquals(760, AdaptiveSpeechEndpoint.thresholdMs(500, "play MGR songs then"))
    }

    @Test
    fun adaptiveWaitIsBounded() {
        assertEquals(460, AdaptiveSpeechEndpoint.thresholdMs(200, "send this message and"))
        assertEquals(1000, AdaptiveSpeechEndpoint.thresholdMs(950, "send this message and"))
    }

    @Test
    fun configuredTwoHundredMillisecondEndpointIsPreserved() {
        assertEquals(200, AdaptiveSpeechEndpoint.thresholdMs(200, "open settings"))
        assertEquals(200, AdaptiveSpeechEndpoint.thresholdMs(200, ""))
    }
}
