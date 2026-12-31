package app.phonedive

import java.util.Locale

/**
 * Local, privacy-preserving anticipation. It predicts a likely category from the current app and
 * recent completed turns so the agent can warm the right context. A prediction is never a command.
 */
data class AnticipatedIntent(
    val category: String,
    val label: String,
    val confidence: Float,
    val app: String,
)

object IntentAnticipator {
    private val rules = listOf(
        "media" to Regex("(?i)\\b(play|watch|video|song|music|youtube|spotify|paattu|paatu|paadu|pattu)\\b|பாட்டு|பாடல்|வீடியோ"),
        "messaging" to Regex("(?i)\\b(whatsapp|message|reply|send|sms|text|email|mail)\\b|செய்தி|அனுப்பு"),
        "search" to Regex("(?i)\\b(search|find|google|look up|research|browse|website)\\b|தேடு|கண்டுபிடி"),
        "navigation" to Regex("(?i)\\b(map|maps|navigate|route|directions|location)\\b|வழி|செல்"),
        "app_control" to Regex("(?i)\\b(open|launch|close|settings|app)\\b|திற|மூடு"),
    )

    fun classify(text: String): String? =
        rules.firstOrNull { (_, pattern) -> pattern.containsMatchIn(text) }?.first

    fun predict(currentApp: String, recent: List<ConversationTurn>): AnticipatedIntent? {
        if (recent.isEmpty()) return null
        val appTokens = tokens(currentApp)
        val scores = LinkedHashMap<String, Float>()
        var newestApp = currentApp
        var newestScore = 0f

        recent.takeLast(10).asReversed().forEachIndexed { index, turn ->
            val age = (System.currentTimeMillis() - turn.atMs).coerceAtLeast(0L)
            if (age > MAX_AGE_MS) return@forEachIndexed
            val category = classify(turn.userText + " " + turn.summary) ?: return@forEachIndexed
            val turnAppTokens = tokens(turn.app)
            val sameApp = appTokens.isNotEmpty() && turnAppTokens.any(appTokens::contains)
            val recency = 1f / (1f + index * 0.30f)
            val score = recency * if (sameApp) 1.55f else 0.75f
            scores[category] = (scores[category] ?: 0f) + score
            if (score > newestScore) {
                newestScore = score
                newestApp = turn.app.ifBlank { currentApp }
            }
        }

        val total = scores.values.sum()
        val best = scores.maxByOrNull { it.value } ?: return null
        val confidence = if (total > 0f) best.value / total else 0f
        if (best.value < MIN_SCORE || confidence < MIN_CONFIDENCE) return null
        val label = when (best.key) {
            "media" -> "music or video playback"
            "messaging" -> "messages and replies"
            "search" -> "search or research"
            "navigation" -> "maps and directions"
            "app_control" -> "app controls"
            else -> return null
        }
        return AnticipatedIntent(best.key, label, confidence, newestApp)
    }

    /** This is context only. Models must never execute an action from a prediction. */
    fun promptHint(prediction: AnticipatedIntent?): String {
        prediction ?: return ""
        return "Optional preparation hint: recent activity suggests the next request may involve ${prediction.label}" +
            (prediction.app.takeIf { it.isNotBlank() }?.let { " in $it" } ?: "") +
            ". This is only a guess; follow the user's actual words and never perform an unstated action."
    }

    fun statusLine(prediction: AnticipatedIntent): String =
        "Ready · prepared for likely ${prediction.label}"

    private fun tokens(value: String): Set<String> =
        Regex("[\\p{L}\\p{N}]{3,}").findAll(value.lowercase(Locale.ROOT))
            .map { it.value }.toSet()

    private const val MIN_SCORE = 1.0f
    private const val MIN_CONFIDENCE = 0.58f
    private const val MAX_AGE_MS = 6 * 60 * 60 * 1000L
}
