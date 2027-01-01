package app.phonedive

/** Verified models supported by this app's Gemini Developer API BidiGenerateContent voice client. */
data class GeminiLiveModelOption(
    val id: String,
    val label: String,
    val description: String,
)

object GeminiLiveModels {
    const val DEFAULT_MODEL = "gemini-4-live"

    // Google's current Live API documentation lists Gemini 4 Live for the Gemini Developer API.
    // Do not expose text-only Gemini 4 models or undocumented Live IDs in this voice-model picker.
    val options = listOf(
        GeminiLiveModelOption(
            id = DEFAULT_MODEL,
            label = "Gemini 4 Live",
            description = "Stable, real-time Gemini 4 voice and video model. Uses the model's default low-latency reasoning mode.",
        ),
    )

    fun normalize(model: String?): String =
        options.firstOrNull { it.id == model }?.id ?: DEFAULT_MODEL

    fun description(model: String): String =
        options.firstOrNull { it.id == normalize(model) }?.description.orEmpty()
}
