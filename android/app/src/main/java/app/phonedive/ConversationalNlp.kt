package app.phonedive

/**
 * Small, deterministic conversational-NLP layer for classifying speech during an active task.
 * It handles natural lead-ins and common Tamil/Tanglish question forms before the agent chooses
 * the safe side-question path. Actual task planning and answers remain with the selected LLM.
 */
internal object ConversationalNlp {
    private val greetings = setOf(
        "hi", "hello", "hey", "hey jarvis", "hello jarvis", "vanakkam", "வணக்கம்",
        "good morning", "good afternoon", "good evening", "good night",
    )
    private val acknowledgements = setOf(
        "thanks", "thank you", "thanks jarvis", "thank you jarvis", "many thanks",
        "nandri", "romba nandri", "நன்றி", "மிக்க நன்றி",
    )

    private val leadIns = listOf(
        "while you are doing that", "while you're doing that", "while youre doing that",
        "while you are working", "while you're working", "while youre working",
        "as you are doing that", "as you're doing that", "as youre doing that",
        "by the way", "one quick question", "quick question", "i have a question",
        "hey sadhik jarvis", "hey jarvis", "hello jarvis",
        "hey", "hello", "hi", "okay", "ok", "so", "also", "bro", "da", "dei",
        "please", "kindly", "can you", "could you", "would you", "will you",
    ).sortedByDescending { it.length }

    private val actionStarts = listOf(
        "open", "launch", "play", "pause", "stop", "send", "message", "reply",
        "type", "tap", "click", "search", "find", "install", "download", "set",
        "create", "delete", "call", "navigate", "go to", "turn on", "turn off",
        "switch", "scroll", "swipe", "take screenshot", "scan", "share", "buy",
        "pay", "book", "write", "clear", "close", "connect", "disconnect",
        "enable", "disable", "mute", "unmute", "resume", "continue",
    )

    private val questionWords = setOf(
        "what", "whats", "who", "whos", "whom", "whose", "why", "how", "when",
        "where", "which",
        "enna", "eppadi", "epdi", "yen", "yaar", "eppo", "evlo", "ethuku",
        "ethukku", "edhuku", "entha", "enga", "engae", "epodhu", "edhu", "ethu",
        "என்ன", "எப்படி", "ஏன்", "யார்", "எப்போது", "எவ்வளவு", "எங்கே", "எங்க",
        "எந்த", "எதற்கு", "எதனால்", "எது", "எவை", "விளக்கு", "சொல்லு",
        "புரியல", "புரியவில்லை",
    )

    private val explanatoryPhrases = listOf(
        "tell me", "explain", "describe", "define", "compare", "summarize",
        "help me understand", "i want to know", "i need to know",
        "i don't understand", "i dont understand", "don't understand", "dont understand",
        "puriyala", "puriyavillai", "enakku puriyala",
        "விளக்கவும்", "விளக்கு", "புரியவில்லை", "எனக்கு புரியவில்லை",
    )

    /** True for read-only questions or conversational acknowledgements, never for action requests. */
    fun isAnswerOnlyQuestion(raw: String): Boolean {
        val normalized = Words.norm(raw)
        if (normalized.isBlank()) return false
        if (normalized in greetings || normalized in acknowledgements) return true

        val text = stripLeadIns(normalized)
        if (text.isBlank()) return false
        if (isActionRequest(text)) return false

        if (raw.any { it == '?' || it == '؟' || it == '？' }) return true
        if (explanatoryPhrases.any { text == it || text.startsWith("$it ") || text.contains(" $it ") }) return true

        val words = text.split(' ')
        val first = words.firstOrNull().orEmpty()
        val auxiliaryQuestionWords = setOf(
            "is", "are", "am", "do", "does", "did", "can", "could", "would",
            "will", "should", "have", "has",
        )
        return first in auxiliaryQuestionWords || words.take(8).any { it in questionWords }
    }

    private fun stripLeadIns(input: String): String {
        var text = input.trim()
        repeat(5) {
            val lead = leadIns.firstOrNull { text == it || text.startsWith("$it ") }
                ?: return@repeat
            text = text.removePrefix(lead).trim()
        }
        return text
    }

    private fun isActionRequest(text: String): Boolean =
        actionStarts.any { text == it || text.startsWith("$it ") }
}
