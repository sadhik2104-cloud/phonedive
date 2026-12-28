package app.phonedive

/**
 * Recognizes the user-selected "Hey Nova" wake phrase at the start of an Android
 * SpeechRecognizer result. This is OS speech recognition in wake mode, not a DSP hotword model.
 */
object WakePhrase {
    private val phrases = listOf(
        "hey nova",
        "hey no va",
        "ஹேய் நோவா",
        "ஹே நோவா",
    )

    /** Returns words spoken after the wake phrase, or null when this is not a wake phrase. */
    fun extractCommand(transcript: String): String? {
        val clean = Words.norm(transcript)
        if (clean.isBlank()) return null
        val match = phrases.firstOrNull { phrase ->
            clean == phrase || clean.startsWith("$phrase ")
        } ?: return null
        return clean.removePrefix(match).trim()
    }
}
