package app.phonedive

import java.util.Locale

/**
 * Text-conditioned expressive prosody and emotional voice synthesis controls for neural TTS paths.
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
        val affectiveDescriptor: String,
        val deliveryDirective: String,
    )

    fun metadataStyle(
        text: String,
        responseStyle: String,
        adaptive: Boolean,
        voiceSpeed: Float,
        singing: Boolean = false,
    ): String {
        val profile = profile(text, responseStyle, adaptive, voiceSpeed)
        return listOfNotNull(
            if (singing) "perform the supplied original lyrics as a genuine melodic sung vocal, not spoken or read aloud; sustain vowel notes naturally, follow a consistent tune and keep consonants clear" else null,
            "natural close-mic human-like speech, connected articulation, subtle pitch drift across phrases, varied phrase rhythm, relaxed consonant transitions and non-uniform meaning-based micro-pauses",
            "avoid flat monotone delivery, identical sentence endings, robotic timing or exaggerated theatrical effects",
            profile.styleDirective,
            profile.affectiveDescriptor,
            profile.prosodyDirective,
            profile.deliveryDirective,
            "preserve the selected speaker identity and accent consistently",
            "natural conversational voice with subtle pitch movement, varied phrase rhythm, relaxed articulation and no theatrical overacting",
            "vary cadence naturally; keep micro-pauses tied to meaning rather than a mechanical fixed rhythm",
        ).joinToString("; ").take(780)
    }

    fun profile(
        text: String,
        responseStyle: String,
        adaptive: Boolean,
        voiceSpeed: Float,
    ): Profile {
        val lower = text.lowercase(Locale.ROOT)
        val urgent = containsAny(lower, "warning", "danger", "critical", "urgent", "error", "stop now",
            "seekiram", "udane", "கவனம்", "ஆபத்து", "அவசரம்", "எச்சரிக்கை", "உடனே")
        val empathetic = containsAny(lower, "that sounds difficult", "i'm sorry that", "im sorry that",
            "that's hard", "thats hard", "kashtam", "kavalai", "வருத்தம்", "கஷ்டம்", "கவலை")
        val reassuring = containsAny(lower, "sorry", "i understand", "don't worry", "do not worry",
            "i can help", "it's okay", "kavalaipadathe", "paravalla", "puriyuthu",
            "கவலைப்படாதே", "பரவாயில்லை", "புரிகிறது", "உதவுகிறேன்")
        val positive = containsAny(lower, "great", "success", "completed", "excellent", "congratulations",
            "well done", "super", "semma", "nalla irukku", "mass", "success aaiduchu",
            "நன்று", "வெற்றி", "முடிந்தது", "வாழ்த்துகள்")
        val question = lower.trimEnd().endsWith("?") || lower.trimEnd().endsWith("？")
        val emotion = when {
            urgent -> "serious and alert"
            empathetic -> "gentle and empathetic"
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
                empathetic -> {
                    valence = 0.46f; arousal = 0.18f; warmth = 0.94f
                    confidence = 0.68f; urgency = 0.02f; curiosity = 0.16f
                    playfulness = 0.00f; softness = 0.94f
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
        val deliveryDirective = when {
            urgent -> "firm controlled delivery, crisp articulation, stable volume and emphasis only on critical words"
            empathetic -> "gentle falling contours, softer emphasis and a slower phrase cadence"
            reassuring -> "warm, calm intonation with confident but restrained emphasis"
            positive -> "bright but controlled pitch movement with a warm, confident tone"
            question -> "attentive pitch movement with a natural rise on the key question"
            else -> "natural phrase-level emphasis, balanced intonation and clear sentence endings"
        }
        val emotionalInflection = when {
            urgent -> "firm controlled pitch and emphasis on critical words; steady volume"
            empathetic -> "gentle falling contours, warm resonance and slower emphasis on reassuring words"
            reassuring -> "warm rising-falling contours with calm, confident emphasis"
            positive -> "bright but controlled pitch movement and a light smile in the voice"
            question -> "attentive pitch movement with a natural rise only on the key question"
            else -> "vary pitch, stress and phrase rhythm naturally; emphasize meaning-bearing words without sounding theatrical"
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
        ).joinToString(", ") { (name, value) -> "$name=${String.format(Locale.US, "%.2f", value)}" }

        val affectiveDescriptor = buildList {
            if (valence >= 0.78f) add("positive and upbeat")
            if (valence <= 0.48f && warmth >= 0.90f) add("gentle and empathetic")
            if (warmth >= 0.82f) add("warm and supportive")
            if (confidence >= 0.80f) add("confident and assured")
            if (urgency >= 0.50f) add("alert and urgent")
            if (curiosity >= 0.70f) add("curious and attentive")
            if (softness >= 0.75f) add("soft and reassuring")
            if (arousal >= 0.65f) add("energetic")
            if (playfulness >= 0.30f) add("lightly playful")
        }.ifEmpty { listOf(emotion) }.joinToString(", ")

        return Profile(
            emotion = emotion,
            featureVector = "[$emotionVector]",
            styleDirective = style,
            prosodyDirective = "$rate; $punctuation; keep rhythm varied but consistent across sentences",
            affectiveDescriptor = affectiveDescriptor,
            deliveryDirective = "$deliveryDirective; $emotionalInflection",
        )
    }

    private fun containsAny(text: String, vararg terms: String): Boolean =
        terms.any { text.contains(it) }
}
