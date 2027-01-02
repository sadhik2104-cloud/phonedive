package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceSpeedPolicyTest {
    @Test
    fun requestedDefaultIsNaturalConversationalSpeed() {
        assertEquals(1.12f, VoiceSpeedPolicy.normalize(VoiceSpeedPolicy.DEFAULT_PERCENT / 100f), 0.001f)
    }

    @Test
    fun speedIsBoundedToSupportedRange() {
        assertEquals(1.5f, VoiceSpeedPolicy.normalize(1.8f), 0.001f)
        assertEquals(0.85f, VoiceSpeedPolicy.normalize(0.2f), 0.001f)
    }

    @Test
    fun invalidSpeedFallsBackToRequestedDefault() {
        assertEquals(1.12f, VoiceSpeedPolicy.normalize(Float.NaN), 0.001f)
    }
}
