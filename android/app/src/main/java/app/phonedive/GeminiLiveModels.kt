package app.phonedive

/** Supported conversational models for the current BidiGenerateContent voice client. */
data class GeminiLiveModelOption(
    val id: String,
    val label: String,
    val description: String,
)

object GeminiLiveModels {
    const val DEFAULT_MODEL = "gemini-4-live"
    const val NEXT_GENERATION_MODEL = "gemini-live-1"

    /** Gemini 4 Live works on the Gemini Developer API free tier; Live 1 requires a paid API tier. */
    val options = listOf(
        GeminiLiveModelOption(
            id = DEFAULT_MODEL,
            label = "Gemini 4 Live",
            description = "Stable Gemini 4 Live model. Available through the Gemini Developer API free tier.",
        ),
        GeminiLiveModelOption(
            id = NEXT_GENERATION_MODEL,
            label = "Gemini Live 1 · Paid",
            description = "Newer production Live model. Requires a paid Gemini API tier.",
        ),
    )

    fun normalize(model: String?): String =
        options.firstOrNull { it.id == model }?.id ?: DEFAULT_MODEL

    fun description(model: String): String =
        options.firstOrNull { it.id == normalize(model) }?.description.orEmpty()
}
