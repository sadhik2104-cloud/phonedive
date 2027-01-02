package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelPromptsTest {
    @Test
    fun allSixProfilesProduceDistinctAndroidPromptsWithoutIosLeakage() {
        val prompts = ModelPromptProfile.entries.associateWith {
            ModelPrompts.systemPrompt(it, languageMode = "en", quietAfterActions = true)
        }

        // All 6 prompts must be distinct
        assertEquals(6, prompts.values.toSet().size)

        // Architecture-specific contracts (zero hardcoded Arabic!)
        assertTrue(prompts[ModelPromptProfile.GEMINI_LIVE]!!.contains("LANGUAGE LOCK (STRICT ENGLISH"))
        assertTrue(prompts[ModelPromptProfile.GEMINI_LIVE]!!.contains("[Screen #N]"))
        assertTrue(prompts[ModelPromptProfile.GEMINI_LIVE]!!.contains("STALE SCREEN"))
        assertTrue(prompts[ModelPromptProfile.OPENAI_REALTIME]!!.contains("# Role & Objective"))
        assertTrue(prompts[ModelPromptProfile.OPENAI_REALTIME]!!.contains("input_image"))
        assertTrue(prompts[ModelPromptProfile.CHATGPT]!!.contains("# Output Contract"))
        assertTrue(prompts[ModelPromptProfile.DEEPSEEK]!!.contains("NEVER emit `look`"))
        assertTrue(prompts[ModelPromptProfile.GEMINI_FLASH]!!.contains("NEVER wrap in ``` markdown fences"))
        assertTrue(prompts[ModelPromptProfile.CLAUDE]!!.contains("<output_contract>"))
        assertTrue(prompts[ModelPromptProfile.CLAUDE]!!.contains("Reply with the single word: ready"))

        // Zero hardcoded Arabic script in any prompt or Live tool description
        val arabicRegex = Regex("[\\u0600-\\u06FF]")
        for ((profile, prompt) in prompts) {
            assertFalse("Android prompt $profile should not contain hardcoded Arabic", arabicRegex.containsMatchIn(prompt))
        }
        assertFalse(arabicRegex.containsMatchIn(ModelPrompts.LIST_APPS_DESC))

        // Zero iOS-only verb leakage in any Android prompt or Live tool description
        val iosOnly = listOf("appstore", "shortcut \"", "spotlight", "App Library", "iPhone")
        for ((profile, prompt) in prompts) {
            for (forbidden in iosOnly) {
                assertFalse("Android prompt $profile leaked iOS token: $forbidden", prompt.contains(forbidden))
            }
        }
        for (forbidden in iosOnly) {
            assertFalse("Android RUN_COMMANDS_DESC leaked iOS token: $forbidden", ModelPrompts.RUN_COMMANDS_DESC.contains(forbidden))
        }
    }

    @Test
    fun languageLocksSupportAnyLanguageAndQuietToggleDifferentiatesOutputs() {
        for (profile in ModelPromptProfile.entries) {
            val en = ModelPrompts.systemPrompt(profile, "en", quietAfterActions = true)
            val ar = ModelPrompts.systemPrompt(profile, "ar", quietAfterActions = true)
            val es = ModelPrompts.systemPrompt(profile, "es", quietAfterActions = true)
            val fr = ModelPrompts.systemPrompt(profile, "fr", quietAfterActions = true)
            val auto = ModelPrompts.systemPrompt(profile, "auto", quietAfterActions = true)
            assertEquals(5, setOf(en, ar, es, fr, auto).size)
            assertTrue(es.contains("Spanish", ignoreCase = true))
            assertTrue(fr.contains("French", ignoreCase = true))
            assertTrue(ar.contains("Arabic", ignoreCase = true))
        }
        assertEquals("es", VoiceLanguages.iso639Code("es-MX"))
        assertEquals("es-ES", VoiceLanguages.bcp47Locale("es"))
        assertEquals(null, VoiceLanguages.iso639Code("auto"))
        assertEquals("en", VoiceLanguages.normalize(null))
        for (live in listOf(ModelPromptProfile.GEMINI_LIVE, ModelPromptProfile.OPENAI_REALTIME)) {
            val quiet = ModelPrompts.systemPrompt(live, "en", quietAfterActions = true)
            val talk = ModelPrompts.systemPrompt(live, "en", quietAfterActions = false)
            assertNotEquals(quiet, talk)
            assertTrue(quiet.contains("ZERO"))
            assertTrue(talk.contains("ONE"))
        }
    }

    @Test
    fun autoLanguagePreservesNaturalTamilEnglishCodeSwitching() {
        val prompt = ModelPrompts.systemPrompt(
            ModelPromptProfile.GEMINI_LIVE,
            languageMode = "auto",
            quietAfterActions = false,
        )
        assertTrue(prompt.contains("same natural conversational Tamil-English mix"))
        assertTrue(prompt.contains("Do not impose Tamil-only or English-only replies"))
        assertTrue(prompt.contains("When the user speaks English, reply naturally in English"))
        assertFalse(prompt.contains("LANGUAGE LOCK (STRICT TAMIL"))
    }

    @Test
    fun geminiLiveDoesNotInventSecurityRefusalsForPermittedPhoneTasks() {
        val prompt = ModelPrompts.systemPrompt(
            ModelPromptProfile.GEMINI_LIVE,
            languageMode = "auto",
            quietAfterActions = false,
        )
        assertTrue(prompt.contains("Never refuse a permitted task merely by saying"))
        assertTrue(prompt.contains("Do not invent an AI security rule"))
        assertTrue(prompt.contains("attempt the appropriate available tool"))
        assertTrue(prompt.contains("never bypass Android permissions"))
        assertTrue(prompt.contains("Report success only after the screen or tool result verifies it"))
    }

    @Test
    fun liveVoicePromptsUseExpressiveProsodyAndEmotionalToneWithoutAddedEffects() {
        val requiredCues = listOf(
            "Expressive Prosody & Emotional Voice Synthesis",
            "natural phrase rhythm",
            "varied pitch",
            "warm for positive news",
            "curious for exploration",
            "firm and clear for urgent warnings",
            "Contextual Affective Awareness",
        )
        val forbiddenEffects = listOf("soft inhale", "chuckle", "genuine laugh", "vocal fry")
        for (profile in listOf(ModelPromptProfile.GEMINI_LIVE, ModelPromptProfile.OPENAI_REALTIME)) {
            val prompt = ModelPrompts.systemPrompt(profile, languageMode = "en", quietAfterActions = true)
            for (cue in requiredCues) assertTrue("$profile missing voice cue: $cue", prompt.contains(cue, ignoreCase = true))
            for (effect in forbiddenEffects) assertFalse("$profile contains unwanted voice effect: $effect", prompt.contains(effect, ignoreCase = true))
        }
        val standard = ModelPrompts.systemPrompt(ModelPromptProfile.CHATGPT, languageMode = "en")
        assertFalse(standard.contains("Expressive Prosody & Emotional Voice Synthesis"))
    }

    @Test
    fun everyExampleCommandInTurnBasedAndroidPromptsParsesCleanly() {
        val turnProfiles = listOf(
            ModelPromptProfile.CHATGPT,
            ModelPromptProfile.DEEPSEEK,
            ModelPromptProfile.GEMINI_FLASH,
            ModelPromptProfile.CLAUDE,
        )
        var checked = 0
        for (profile in turnProfiles) {
            val text = ModelPrompts.systemPrompt(profile, languageMode = "ar")
            var inExamples = false
            for (rawLine in text.lines()) {
                val line = rawLine.trim()
                if (line.startsWith("# Examples") || line.startsWith("EXAMPLES") || line == "<examples>") {
                    inExamples = true
                    continue
                }
                if (line == "</examples>" || line.startsWith("Remember:") || line.startsWith("Output raw") || line.startsWith("[SADHIK JARVIS | CORE IDENTITY]")) {
                    inExamples = false
                    continue
                }
                if (!inExamples || line.isEmpty()) continue
                if (line.startsWith("Request:") || line.startsWith("User request:") || line.startsWith("Input:") || line == "Output:") {
                    continue
                }
                assertNotNull("Example line in $profile failed Grammar.parse: $line", Grammar.parse(line))
                checked++
            }
        }
        assertTrue("Expected at least 15 example command lines, got $checked", checked >= 15)
    }

    @Test
    fun liveAndTurnBasedPromptsSupportOriginalSinging() {
        val live = ModelPrompts.systemPrompt(ModelPromptProfile.GEMINI_LIVE, languageMode = "auto")
        assertTrue(live.contains("real sung performance"))
        assertTrue(live.contains("configured native audio output"))
        assertTrue(live.contains("public-domain lyrics only"))
        val text = ModelPrompts.systemPrompt(ModelPromptProfile.CHATGPT, languageMode = "auto")
        assertTrue(text.contains("[JARVIS_SONG]"))
        assertTrue(text.contains("instrumental backing"))
        assertTrue(text.contains("Do not reproduce non-user-provided copyrighted lyrics"))
    }

    @Test
    fun adaptiveThinkingKeepsRoutineTurnsFastAndEscalatesTrickyTurns() {
        // Routine turns 1..7: off for fast TTFT
        assertFalse(AdaptiveThinking.shouldThink("auto", turnNumber = 1, stuckCount = 0, elementCount = 14, lastLog = null))
        assertFalse(AdaptiveThinking.shouldThink("auto", turnNumber = 4, stuckCount = 0, elementCount = 8, lastLog = """open "Almosafer" -> opened"""))

        // Spreadsheet workflows stay fast even when the task spans many turns or the UI is sparse.
        assertFalse(AdaptiveThinking.shouldThink("auto", turnNumber = 12, stuckCount = 0, elementCount = 2, lastLog = null, taskContext = "Excel workbook: format cells and calculate totals"))
        assertFalse(AdaptiveThinking.shouldThink("auto", turnNumber = 5, stuckCount = 0, elementCount = 3, lastLog = "typed formula", taskContext = "Microsoft Excel worksheet"))
        assertTrue(AdaptiveThinking.shouldThink("auto", turnNumber = 2, stuckCount = 1, elementCount = 12, lastLog = null, taskContext = "Excel workbook"))
        assertTrue(AdaptiveThinking.shouldThink("auto", turnNumber = 2, stuckCount = 0, elementCount = 12, lastLog = "formula failed", taskContext = "Excel workbook"))

        // Escalations in auto mode
        assertTrue(AdaptiveThinking.shouldThink("auto", turnNumber = 2, stuckCount = 1, elementCount = 12, lastLog = null))
        assertTrue(AdaptiveThinking.shouldThink("auto", turnNumber = 8, stuckCount = 0, elementCount = 12, lastLog = null))
        assertTrue(AdaptiveThinking.shouldThink("auto", turnNumber = 1, stuckCount = 0, elementCount = 3, lastLog = null))
        assertTrue(AdaptiveThinking.shouldThink("auto", turnNumber = 2, stuckCount = 0, elementCount = 12, lastLog = "tap #5 -> element #5 not found"))

        // Think early for complex/multi-step requests, while single quick commands remain fast.
        assertFalse(AdaptiveThinking.shouldThink("auto", turnNumber = 1, stuckCount = 0, elementCount = 15, lastLog = null, taskContext = "open YouTube"))
        assertTrue(AdaptiveThinking.shouldThink("auto", turnNumber = 1, stuckCount = 0, elementCount = 15, lastLog = null, taskContext = "research and compare three laptop models"))
        assertTrue(AdaptiveThinking.shouldThink("auto", turnNumber = 1, stuckCount = 0, elementCount = 15, lastLog = null, taskContext = "Explain how a transformer works"))
        assertTrue(AdaptiveThinking.shouldThink("auto", turnNumber = 1, stuckCount = 0, elementCount = 15, lastLog = null, taskContext = "Why does this machine vibrate?"))
        assertTrue(AdaptiveThinking.shouldThink("auto", turnNumber = 1, stuckCount = 0, elementCount = 15, lastLog = null, taskContext = "Open Settings and then enable Bluetooth"))
        assertTrue(AdaptiveThinking.shouldThink("auto", turnNumber = 1, stuckCount = 0, elementCount = 15, lastLog = null, taskContext = "YouTube திறந்து search பண்ணிட்டு video play பண்ணு"))

        // Explicit overrides
        assertFalse(AdaptiveThinking.shouldThink("off", turnNumber = 10, stuckCount = 3, elementCount = 0, lastLog = "failed"))
        assertTrue(AdaptiveThinking.shouldThink("low", turnNumber = 1, stuckCount = 0, elementCount = 30, lastLog = null))

        // ChatGPT effort escalation never downgrades higher user choices
        assertEquals("none", AdaptiveThinking.effectiveChatGptEffort("none", thinking = false))
        assertEquals("low", AdaptiveThinking.effectiveChatGptEffort("none", thinking = true))
        assertEquals("low", AdaptiveThinking.effectiveChatGptEffort("minimal", thinking = true))
        assertEquals("medium", AdaptiveThinking.effectiveChatGptEffort("medium", thinking = true))
        assertEquals("high", AdaptiveThinking.effectiveChatGptEffort("high", thinking = true))
    }

    @Test
    fun explicitCurrentDraftSendsDoNotAskForAnExtraConfirmationAcrossMessagingApps() {
        for (profile in ModelPromptProfile.entries) {
            val normal = ModelPrompts.systemPrompt(
                profile, languageMode = "en", quietAfterActions = true, yoloMode = false
            )
            val yolo = ModelPrompts.systemPrompt(
                profile, languageMode = "en", quietAfterActions = true, yoloMode = true
            )
            assertTrue(normal.contains("dedicated `send` command"))
            assertTrue(normal.contains("do not ask for a second confirmation"))
            assertTrue(normal.contains("the `whatsapp` command remains available"))
            assertFalse(normal.contains("Messages through apps other than WhatsApp still require their normal confirmation boundary."))
            assertTrue(yolo.contains("An explicit direct user Send command"))
            assertTrue(yolo.contains("verified `send` command"))
        }
    }

    @Test
    fun yoloModeRemovesConfirmationRequirementsFromAllPrompts() {
        for (profile in ModelPromptProfile.entries) {
            val safe = ModelPrompts.systemPrompt(profile, languageMode = "en", quietAfterActions = true, yoloMode = false)
            val yolo = ModelPrompts.systemPrompt(profile, languageMode = "en", quietAfterActions = true, yoloMode = true)
            assertNotEquals(safe, yolo)
            assertTrue("Expected YOLO mode note in $profile", yolo.contains("YOLO mode skips reversible confirmations only"))
        }
        val sdSafe = SkydiveInstructions.build(720, 1280, yoloMode = false)
        val sdYolo = SkydiveInstructions.build(720, 1280, yoloMode = true)
        assertTrue(sdSafe.contains("Always use computer.confirm"))
        assertTrue(sdYolo.contains("YOLO mode is active"))
        assertTrue(sdYolo.contains("Always call computer.confirm before paying"))
    }
}
