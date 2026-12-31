package app.phonedive

/** A supported Gemini neural voice and its documented vocal character. */
data class GeminiVoiceOption(
    val name: String,
    val gender: String,
    val character: String,
) {
    val label: String
        get() = "$name · $gender · $character"
}

/**
 * The 30 core Gemini prebuilt voices. Labels follow Google's published voice catalogue.
 * Leda is described as youthful; it is presented here as a youthful adult voice, not a child voice.
 */
object GeminiVoiceCatalog {
    val female = listOf(
        GeminiVoiceOption("Achernar", "Female", "Soft"),
        GeminiVoiceOption("Aoede", "Female", "Breezy"),
        GeminiVoiceOption("Autonoe", "Female", "Bright"),
        GeminiVoiceOption("Callirrhoe", "Female", "Easy-going"),
        GeminiVoiceOption("Despina", "Female", "Smooth"),
        GeminiVoiceOption("Erinome", "Female", "Clear"),
        GeminiVoiceOption("Gacrux", "Female", "Mature"),
        GeminiVoiceOption("Kore", "Female", "Firm"),
        GeminiVoiceOption("Laomedeia", "Female", "Upbeat"),
        GeminiVoiceOption("Leda", "Female", "Youthful adult"),
        GeminiVoiceOption("Pulcherrima", "Female", "Forward"),
        GeminiVoiceOption("Sulafat", "Female", "Warm"),
        GeminiVoiceOption("Vindemiatrix", "Female", "Gentle"),
        GeminiVoiceOption("Zephyr", "Female", "Bright"),
    )

    val male = listOf(
        GeminiVoiceOption("Achird", "Male", "Friendly"),
        GeminiVoiceOption("Algenib", "Male", "Gravelly"),
        GeminiVoiceOption("Algieba", "Male", "Smooth"),
        GeminiVoiceOption("Alnilam", "Male", "Firm"),
        GeminiVoiceOption("Charon", "Male", "Informative"),
        GeminiVoiceOption("Enceladus", "Male", "Breathy"),
        GeminiVoiceOption("Fenrir", "Male", "Excitable"),
        GeminiVoiceOption("Iapetus", "Male", "Clear"),
        GeminiVoiceOption("Orus", "Male", "Firm"),
        GeminiVoiceOption("Puck", "Male", "Upbeat"),
        GeminiVoiceOption("Rasalgethi", "Male", "Informative"),
        GeminiVoiceOption("Sadachbia", "Male", "Lively"),
        GeminiVoiceOption("Sadaltager", "Male", "Knowledgeable"),
        GeminiVoiceOption("Schedar", "Male", "Even"),
        GeminiVoiceOption("Umbriel", "Male", "Easy-going"),
        GeminiVoiceOption("Zubenelgenubi", "Male", "Casual"),
    )

    val all: List<GeminiVoiceOption> = female + male
    fun find(name: String): GeminiVoiceOption? = all.firstOrNull { it.name == name }
}
