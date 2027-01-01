package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceLanguagesTest {
    @Test
    fun autoTtsUsesTamilForTamilScriptReplies() {
        assertEquals("ta-IN", VoiceLanguages.ttsLocaleForText("auto", "வணக்கம்! How can I help?"))
    }

    @Test
    fun autoTtsUsesArabicForArabicScriptReplies() {
        assertEquals("ar-JO", VoiceLanguages.ttsLocaleForText("auto", "مرحبا"))
    }

    @Test
    fun autoTtsKeepsLatinOnlyTanglishAndEnglishOnDefaultLocale() {
        assertEquals("en-US", VoiceLanguages.ttsLocaleForText("auto", "Vanakkam, WhatsApp open pannu"))
        assertEquals("en-US", VoiceLanguages.ttsLocaleForText("auto", "Open WhatsApp"))
    }

    @Test
    fun explicitLanguageSelectionAlwaysOverridesScriptDetection() {
        assertEquals("en-US", VoiceLanguages.ttsLocaleForText("en", "வணக்கம்"))
        assertEquals("ta-IN", VoiceLanguages.ttsLocaleForText("ta", "Hello"))
    }

    @Test
    fun autoPromptExplainsTamilAndTanglishCodeSwitching() {
        for (profile in ModelPromptProfile.entries) {
            val prompt = ModelPrompts.systemPrompt(profile, languageMode = "auto")
            assertTrue("$profile missing Tanglish guidance", prompt.contains("Tanglish"))
            assertTrue("$profile missing Tamil script guidance", prompt.contains("Tamil script"))
        }
    }
}
