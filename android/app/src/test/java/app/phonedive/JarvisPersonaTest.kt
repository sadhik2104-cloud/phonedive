package app.phonedive

import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisPersonaTest {
    @Test
    fun everyBuiltInAndroidTurnProfileUsesTheSameJarvisIdentity() {
        for (profile in ModelPromptProfile.entries) {
            val prompt = ModelPrompts.systemPrompt(profile, languageMode = "en")
            assertTrue("$profile missing JARVIS identity", prompt.contains(JarvisPersona.NAME))
            assertTrue("$profile missing verifier mode", prompt.contains("VERIFIER"))
            assertTrue("$profile missing recovery mode", prompt.contains("RECOVERY ENGINEER"))
            assertTrue("$profile missing command safety contract", prompt.contains("command"))
            assertTrue("$profile missing natural dialogue rules", prompt.contains("naturally attentive conversation partner"))
            assertTrue("$profile missing non-repetitive acknowledgements", prompt.contains("do not stack phrases"))
        }
    }

    @Test
    fun skydiveLiveInstructionsAlsoUseTheJarvisIdentity() {
        val prompt = SkydiveInstructions.build(1080, 2400, languageMode = "en")
        assertTrue(prompt.contains(JarvisPersona.NAME))
        assertTrue(prompt.contains("SECURITY SENTINEL"))
        assertTrue(prompt.contains("JARVIS END-TO-END COMPLETION STANDARD"))
    }

    @Test
    fun completionContractRequiresPlanningRecoveryAndFinalEvidence() {
        val contract = JarvisPersona.executionContract()
        assertTrue(contract.contains("short ordered checklist"))
        assertTrue(contract.contains("materially different safe method"))
        assertTrue(contract.contains("final self-audit"))
        assertTrue(contract.contains("Never describe a partial result as complete"))
    }

    @Test
    fun runtimeCapabilitiesAndSettingsMustBeVerifiedRatherThanAssumed() {
        val rules = JarvisPersona.systemRules("en")
        assertTrue(rules.contains("tools/functions actually exposed"))
        assertTrue(rules.contains("An exported default is not proof of the current runtime setting"))
        assertTrue(rules.contains("user-initiated and read-only"))
        assertTrue(rules.contains("Never claim something was saved"))
    }

    @Test
    fun constitutionalReviewAndRlhfInspiredFeedbackAreExplicitlyBounded() {
        val rules = JarvisPersona.systemRules("en")
        assertTrue(rules.contains("CONSTITUTIONAL AI"))
        assertTrue(rules.contains("Critique and revise"))
        assertTrue(rules.contains("RLHF-INSPIRED LOCAL PREFERENCE FEEDBACK"))
        assertTrue(rules.contains("not model-weight training"))
        assertTrue(rules.contains("Current instructions always override old feedback"))
    }

    @Test
    fun specialistModesAreOneModelNotTenIndependentServices() {
        val rules = JarvisPersona.systemRules("en")
        assertTrue(rules.contains("not ten independent AI agents"))
        assertTrue(rules.contains("SECURITY SENTINEL"))
        assertTrue(rules.contains("CONNECTOR STEWARD"))
    }
    @Test
    fun personaSupportsExpressiveCharacterAndTransparentResearch() {
        val rules = JarvisPersona.systemRules("en")
        assertTrue(rules.contains("playful teasing when invited"))
        assertTrue(rules.contains("Sleepy and snack-hungry"))
        assertTrue(rules.contains("Checking on this now"))
        assertTrue(rules.contains("instead of opening a phone browser"))
    }

}
