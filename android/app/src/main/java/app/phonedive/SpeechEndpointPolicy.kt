package app.phonedive

/**
 * Keeps quick speech endings fast, but allows a little more silence when the interim transcript
 * clearly ends mid-instruction. This avoids cutting off phrases such as "open WhatsApp and...".
 */
internal object AdaptiveSpeechEndpoint {
    private val incompleteEnding = Regex(
        "(?i)(?:\\b(?:and|then|but|with|to|for|from|because|if|or|open|play|send|search|find|next|go to|turn on|turn off|tap|click|set|athu|athukku|appuram|apparam)\\s*)$"
    )

    fun thresholdMs(configuredMs: Int, interimText: String): Int {
        val base = configuredMs.coerceIn(300, 5_000)
        val text = interimText.trim()
        if (text.isEmpty() || !incompleteEnding.containsMatchIn(text)) return base
        return (base + EXTRA_INCOMPLETE_MS).coerceAtMost(MAX_ADAPTIVE_MS)
    }

    private const val EXTRA_INCOMPLETE_MS = 260
    private const val MAX_ADAPTIVE_MS = 1_000
}
