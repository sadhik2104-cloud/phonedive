package app.phonedive

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ElevenLabsFreePolicyTest {
    @Test
    fun allowsOnlyRequestsInsideRemainingFreeQuota() {
        assertTrue(ElevenLabsFreePolicy.canSynthesize("free", 100, 10_000, 200))
        assertFalse(ElevenLabsFreePolicy.canSynthesize("free", 9_900, 10_000, 200))
    }

    @Test
    fun refusesPaidTiersAndQuotaExtension() {
        assertFalse(ElevenLabsFreePolicy.canSynthesize("starter", 0, 10_000, 100))
        assertFalse(ElevenLabsFreePolicy.canSynthesize("creator", 0, 100_000, 100))
    }

    @Test
    fun refusesUnknownUsageOrEmptyRequests() {
        assertFalse(ElevenLabsFreePolicy.canSynthesize("free", -1, 10_000, 100))
        assertFalse(ElevenLabsFreePolicy.canSynthesize("free", 0, 0, 100))
        assertFalse(ElevenLabsFreePolicy.canSynthesize("free", 0, 10_000, 0))
    }
}
