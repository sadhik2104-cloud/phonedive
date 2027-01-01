package app.phonedive

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationalNlpTest {
    @Test
    fun detectsQuestionsWithNaturalLeadInsDuringAnActiveTask() {
        assertTrue(ConversationalNlp.isAnswerOnlyQuestion("Hey JARVIS, while you're working, what is happening?"))
        assertTrue(ConversationalNlp.isAnswerOnlyQuestion("Bro, can you explain why this happened?"))
        assertTrue(ConversationalNlp.isAnswerOnlyQuestion("I want to know how this works"))
        assertTrue(ConversationalNlp.isAnswerOnlyQuestion("Quick question, who made this app?"))
    }

    @Test
    fun recognisesTamilAndTanglishQuestions() {
        assertTrue(ConversationalNlp.isAnswerOnlyQuestion("Idha yen ippadi pannudhu?"))
        assertTrue(ConversationalNlp.isAnswerOnlyQuestion("Enakku idhu epdi work aagudhu"))
        assertTrue(ConversationalNlp.isAnswerOnlyQuestion("இது எப்படி வேலை செய்கிறது?"))
        assertTrue(ConversationalNlp.isAnswerOnlyQuestion("எதற்கு இது இப்படி செய்கிறது"))
        assertTrue(ConversationalNlp.isAnswerOnlyQuestion("Puriyala, explain simply"))
    }

    @Test
    fun doesNotMistakePhoneActionsForSideQuestions() {
        assertFalse(ConversationalNlp.isAnswerOnlyQuestion("Hey, can you open WhatsApp?"))
        assertFalse(ConversationalNlp.isAnswerOnlyQuestion("Please send the message now."))
        assertFalse(ConversationalNlp.isAnswerOnlyQuestion("Play this song"))
        assertFalse(ConversationalNlp.isAnswerOnlyQuestion("Stop"))
    }

    @Test
    fun keepsShortAcknowledgementsInTheConversationPath() {
        assertTrue(ConversationalNlp.isAnswerOnlyQuestion("Thanks"))
        assertTrue(ConversationalNlp.isAnswerOnlyQuestion("நன்றி"))
    }

    @Test
    fun affectiveGuidanceUsesTentativeTamilAndEnglishTextCues() {
        val frustrated = DynamicPersonalityAdapter.guidance("This still doesn't work, panna maattuthu", true)
        val confused = DynamicPersonalityAdapter.guidance("Enakku puriyala, explain simply", true)
        val concerned = DynamicPersonalityAdapter.guidance("I am worried, romba kashtam", true)
        val positive = DynamicPersonalityAdapter.guidance("Super, success aaiduchu", true)
        assertTrue(frustrated.contains("frustration cue"))
        assertTrue(confused.contains("confusion cue"))
        assertTrue(concerned.contains("concern or sadness cue"))
        assertTrue(positive.contains("positive or excited cue"))
        assertTrue(DynamicPersonalityAdapter.guidance("work aagala", false).isEmpty())
    }

    @Test
    fun expressiveSpeechMapsTamilAndEnglishPhrasesToDifferentProsodyProfiles() {
        val urgent = ExpressiveSpeech.profile("This is urgent, udane pannu", "natural", true, 1.0f)
        val empathetic = ExpressiveSpeech.profile("I'm sorry that happened. Romba kashtam.", "natural", true, 1.0f)
        val positive = ExpressiveSpeech.profile("Great, success aaiduchu!", "natural", true, 1.0f)
        assertTrue(urgent.featureVector.contains("urgency=0.90"))
        assertTrue(empathetic.featureVector.contains("urgency=0.02"))
        assertTrue(empathetic.featureVector.contains("softness=0.94"))
        assertTrue(positive.featureVector.contains("valence=0.90"))
    }
}
