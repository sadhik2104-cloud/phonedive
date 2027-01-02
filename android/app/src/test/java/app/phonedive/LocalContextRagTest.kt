package app.phonedive

import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class LocalContextRagTest {
    @Test fun retrievesOnlyRelevantLocalDocuments() {
        val docs = listOf(
            ContextDocument("bike", "saved note", "Honda Unicorn bike documents and Rapido bike taxi plan"),
            ContextDocument("exam", "saved note", "Mechanical engineering semester thermodynamics exam revision"),
            ContextDocument("camera", "saved note", "CameraX preview black screen reconnect camera")
        )
        val result = LocalContextRag.retrieve("camera black preview not working", docs)
        assertTrue(result.contains("CameraX"))
        assertFalse(result.contains("thermodynamics"))
    }

    @Test fun emptyOrUnmatchedQueryReturnsNoContext() {
        val docs = listOf(ContextDocument("one", "note", "Honda Unicorn"))
        assertTrue(LocalContextRag.retrieve("", docs).isEmpty())
        assertTrue(LocalContextRag.retrieve("deep ocean chemistry", docs).isEmpty())
    }

    @Test fun affectiveAdapterUsesTextCuesOnlyAndCanBeDisabled() {
        assertTrue(DynamicPersonalityAdapter.guidance("Still not working, black screen", true).contains("calm"))
        assertTrue(DynamicPersonalityAdapter.guidance("I don't understand this", true).contains("small ordered steps"))
        assertTrue(DynamicPersonalityAdapter.guidance("urgent, fix now", true).contains("immediate next action"))
        assertTrue(DynamicPersonalityAdapter.guidance("Still not working", false).isEmpty())
    }
    @Test fun simulatedMoodCanBecomePlayfulOnInvitation() {
        SimulatedEmotionEngine.resetForTests()
        val guidance = SimulatedEmotionEngine.observe("Roast me and tease me", nowMs = 1_000L, localHour = 14)
        assertTrue(guidance.contains("PLAYFUL"))
        assertTrue(guidance.contains("never insult"))
        assertTrue(guidance.contains("not literal consciousness"))
    }

    @Test fun repeatedFailuresMakeJarvisIrritatedAtTheBugNotTheUser() {
        SimulatedEmotionEngine.resetForTests()
        SimulatedEmotionEngine.observe("Still not working", nowMs = 1_000L, localHour = 14)
        val guidance = SimulatedEmotionEngine.observe("Again, black screen", nowMs = 2_000L, localHour = 14)
        assertTrue(guidance.contains("MILDLY_ANNOYED_AT_THE_BUG"))
        assertTrue(guidance.contains("never at the user"))
    }

    @Test fun virtualSleepyAndHungryModesAreDeterministicAndNonBiological() {
        SimulatedEmotionEngine.resetForTests()
        var guidance = ""
        for (i in 1..4) {
            guidance = SimulatedEmotionEngine.observe("Continue", nowMs = i * 1_000L, localHour = 2)
        }
        assertTrue(guidance.contains("VIRTUAL_SLEEPY"))

        SimulatedEmotionEngine.resetForTests()
        for (i in 1..10) {
            guidance = SimulatedEmotionEngine.observe("Continue", nowMs = i * 1_000L, localHour = 14)
        }
        assertTrue(guidance.contains("VIRTUAL_SNACK_HUNGRY"))
        assertTrue(guidance.contains("not literal consciousness"))
    }

    @Test fun simulatedMoodResetsAfterLongIdlePeriod() {
        SimulatedEmotionEngine.resetForTests()
        SimulatedEmotionEngine.observe("Still not working", nowMs = 1_000L, localHour = 14)
        SimulatedEmotionEngine.observe("Still not working", nowMs = 2_000L, localHour = 14)
        val guidance = SimulatedEmotionEngine.observe(
            "Hello", nowMs = 2_000L + 91 * 60_000L, localHour = 14
        )
        assertTrue(guidance.contains("CALM_AND_COMPOSED"))
    }

}
