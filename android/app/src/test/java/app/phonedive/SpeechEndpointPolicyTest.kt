package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechEndpointPolicyTest {
    @Test
    fun completePhraseKeepsTheFastConfiguredEndpoint() {
        assertEquals(400, AdaptiveSpeechEndpoint.thresholdMs(400, "open WhatsApp"))
    }

    @Test
    fun fasterEndpointWorksWithoutCuttingOffAnIncompleteCommand() {
        assertEquals(300, AdaptiveSpeechEndpoint.thresholdMs(300, "open WhatsApp"))
        assertEquals(560, AdaptiveSpeechEndpoint.thresholdMs(300, "open WhatsApp and"))
        assertEquals(760, AdaptiveSpeechEndpoint.thresholdMs(500, "play MGR songs then"))
    }

    @Test
    fun adaptiveWaitIsBounded() {
        assertEquals(1000, AdaptiveSpeechEndpoint.thresholdMs(950, "send this message and"))
    }
}
