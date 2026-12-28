package app.phonedive

/**
 * Parses a wake phrase only at the start of an OS speech-recognition result.
 * This is a speech-recognition fallback, not an acoustic keyword model.
 */
object WakePhrase {
    private val phrases = listOf(
        "hey sky",
        "hey skye",
        "hey ski",
        "ஹேய் ஸ்கை",
        "ஹே ஸ்கை",
    )

    /** Returns any words spoken after the wake phrase, or null when it is not a wake phrase. */
    fun extractCommand(transcript: String): String? {
        val clean = Words.norm(transcript)
        if (clean.isBlank()) return null
        val match = phrases.firstOrNull { phrase ->
            clean == phrase || clean.startsWith("$phrase ")
        } ?: return null
        return clean.removePrefix(match).trim()
    }
}
