package app.phonedive

import java.util.Locale

/**
 * Text-conditioned expressive speech controls for the Gemini neural TTS path.
 *
 * The compact affect vector is a deterministic prosody-control profile, not a trained
 * speaker/emotion embedding. It is translated into the natural-language conditioning supported
 * by the current prebuilt-voice TTS API. No voice biometrics or user emotion are inferred.
 */
internal object ExpressiveSpeech {
    data class Profile(
        val emotion: String,
        val featureVector: String,
        val styleDirective: String,
        val prosodyDirective: String,
    )

    fun instruction(
        text: String,
        responseStyle: String,
        adaptive: Boolean,
        voiceSpeed: Float,
    ): String {
        val profile = profile(text, responseStyle, adaptive, voiceSpeed)
        return buildString {
            append("Generate clear, natural, human-like multilingual neural speech using the selected voice identity. ")
            append("Keep the same stable voice identity across the whole response; change delivery, not the speaker. ")
            append("Style transfer profile: ").append(profile.styleDirective).append(" ")
            append("Emotion-conditioning features (high-level control only; never read aloud): ")
                .append(profile.featureVector).append("; detected text tone: ")
                .append(profile.emotion).append(". ")
            append("Prosody modelling: ").append(profile.prosodyDirective).append(" ")
            append("Use fluent connected speech, natural breath groups, varied but restrained pitch, ")
            append("clear consonants, rounded vowels and realistic pauses. Avoid robotic equal timing, ")
            append("overacting, singing, exaggerated emotion or an announcer voice. ")
            append("Read the exact supplied text without adding, omitting, translating or paraphrasing any words. ")
            append("Text to speak: ").append(text)
        }
    }

    fun profile(
        text: String,
        responseStyle: String,
        adaptive: Boolean,
        voiceSpeed: Float,
    ): Profile {
        val lower = text.lowercase(Locale.ROOT)
        val urgent = containsAny(lower, "warning", "danger", "critical", "urgent", "error", "stop now",
            "கவனம்", "ஆபத்து", "அவசரம்", "எச்சரிக்கை")
        val reassuring = containsAny(lower, "sorry", "i understand", "don't worry", "do not worry",
            "i can help", "it's okay", "கவலைப்படாதே", "பரவாயில்லை", "புரிகிறது", "உதவுகிறேன்")
        val positive = containsAny(lower, "great", "success", "completed", "excellent", "congratulations",
            "well done", "நன்று", "வெற்றி", "முடிந்தது", "வாழ்த்துகள்")
        val question = lower.trimEnd().endsWith("?") || lower.trimEnd().endsWith("？")
        val emotion = when {
            urgent -> "serious and alert"
            reassuring -> "calm, reassuring and warm"
            positive -> "positive and warmly confident"
            question -> "curious and attentive"
            else -> "calm, natural and conversational"
        }

        var valence = 0.58f
        var arousal = 0.28f
        var warmth = 0.72f
        var confidence = 0.66f
        var urgency = 0.08f
        var curiosity = if (question) 0.72f else 0.18f
        var playfulness = 0.12f
        var softness = 0.30f

        if (adaptive) {
            when {
                urgent -> {
                    valence = 0.42f; arousal = 0.72f; warmth = 0.48f
                    confidence = 0.86f; urgency = 0.90f; curiosity = 0.10f
                    playfulness = 0.02f; softness = 0.12f
                }
                reassuring -> {
                    valence = 0.62f; arousal = 0.20f; warmth = 0.96f
                    confidence = 0.72f; urgency = 0.02f; curiosity = 0.18f
                    playfulness = 0.05f; softness = 0.88f
                }
                positive -> {
                    valence = 0.90f; arousal = 0.56f; warmth = 0.86f
                    confidence = 0.82f; urgency = 0.02f; curiosity = 0.24f
                    playfulness = 0.36f; softness = 0.42f
                }
                question -> {
                    valence = 0.60f; arousal = 0.38f; warmth = 0.70f
                    confidence = 0.66f; urgency = 0.04f; curiosity = 0.88f
                    playfulness = 0.10f; softness = 0.30f
                }
            }
        }

        val style = when (responseStyle.trim().lowercase(Locale.ROOT)) {
            "professional", "formal" ->
                "professional and composed, precise articulation, moderate energy, subtle emphasis"
            "friendly", "warm", "supportive" ->
                "friendly and personable, warm timbre, relaxed phrasing, gentle emphasis"
            "expressive", "dynamic" ->
                "expressive but believable, wider intonation range, clear phrase-level emphasis"
            "calm", "soothing" ->
                "calm and reassuring, softer attack, unhurried phrasing, smooth transitions"
            "concise", "direct" ->
                "direct and crisp, efficient pacing, clean phrase endings, no unnecessary dramatic pauses"
            else ->
                "natural conversational style, warm tone, balanced pace and subtle phrase-level variation"
        }

        val punctuation = buildList {
            if (text.contains(',')) add("brief micro-pauses at commas")
            if (text.contains(';') || text.contains(':')) add("slightly longer pauses between clauses")
            if (text.contains("...") || text.contains('…')) add("a deliberate reflective pause at ellipses")
            if (question) add("a gentle rising contour on the final question, not an exaggerated rise")
            if (text.contains('!') || text.contains('！')) add("light emphasis on exclamations without shouting")
            if (text.contains('.') || text.contains('\n')) add("clear phrase endings and short sentence-boundary pauses")
        }.ifEmpty { listOf("natural short pauses between meaning groups") }.joinToString("; ")

        val rate = when {
            voiceSpeed <= 0.95f -> "slightly slower than normal"
            voiceSpeed >= 1.18f -> "brisk but fully intelligible"
            else -> "moderate conversational speed"
        }
        val emotionVector = listOf(
            "valence" to valence,
            "arousal" to arousal,
            "warmth" to warmth,
            "confidence" to confidence,
            "urgency" to urgency,
            "curiosity" to curiosity,
            "playfulness" to playfulness,
            "softness" to softness,
        ).joinToString(", ") { (name, value) -> "$name=\${String.format(Locale.US, "%.2f", value)}" }

        return Profile(
            emotion = emotion,
            featureVector = "[$emotionVector]",
            styleDirective = style,
            prosodyDirective = "$rate; $punctuation; keep rhythm varied but consistent across sentences",
        )
    }

    private fun containsAny(text: String, vararg terms: String): Boolean =
        terms.any { text.contains(it) }
}
