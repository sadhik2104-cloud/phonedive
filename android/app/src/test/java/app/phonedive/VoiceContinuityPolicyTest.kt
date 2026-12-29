package app.phonedive

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceContinuityPolicyTest {
    @Test
    fun smartModeStaysListeningAcrossRequestsWhileSessionIsActive() {
        assertTrue(VoiceContinuityPolicy.shouldKeepListening("smart", sessionOn = true))
    }

    @Test
    fun liveModeStaysListeningWhileSessionIsActive() {
        assertTrue(VoiceContinuityPolicy.shouldKeepListening("live", sessionOn = true))
    }

    @Test
    fun wakeAndTypeModesKeepTheirOwnListeningBehavior() {
        assertFalse(VoiceContinuityPolicy.shouldKeepListening("wake", sessionOn = true))
        assertFalse(VoiceContinuityPolicy.shouldKeepListening("type", sessionOn = true))
    }

    @Test
    fun microphoneStopsWhenTheSessionEnds() {
        assertFalse(VoiceContinuityPolicy.shouldKeepListening("smart", sessionOn = false))
        assertFalse(VoiceContinuityPolicy.shouldKeepListening("live", sessionOn = false))
    }
}
