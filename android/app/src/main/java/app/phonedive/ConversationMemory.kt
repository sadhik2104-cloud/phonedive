package app.phonedive

import org.json.JSONArray
import org.json.JSONObject

/** One request of the user and what the agent did for it. */
data class ConversationTurn(
    val userText: String,
    val app: String,
    val summary: String,
    val agentMessage: String? = null,
    val atMs: Long = System.currentTimeMillis(),
)

/**
 * Shared recent context plus a bounded, encrypted on-device archive.
 * Recent turns keep follow-ups coherent; older turns are retrieved only when relevant to a query.
 */
class ConversationMemory(private val prefs: Prefs? = null) {
    private val turns = ArrayDeque<ConversationTurn>()
    private val archive = ArrayDeque<ConversationTurn>()

    init { loadArchive() }

    val size: Int @Synchronized get() = turns.size
    val savedCount: Int @Synchronized get() = if (isEnabled()) archive.size else 0

    /** Adds or updates a live turn. Matching timestamps replace the growing partial turn. */
    @Synchronized
    fun record(turn: ConversationTurn) {
        if (turns.lastOrNull()?.atMs == turn.atMs) turns.removeLast()
        turns.addLast(turn)
        while (turns.size > MAX_TURNS) turns.removeFirst()

        if (!isEnabled()) return
        if (archive.lastOrNull()?.atMs == turn.atMs) archive.removeLast()
        if (isSafeToPersist(turn)) {
            archive.addLast(turn.copy(
                userText = turn.userText.take(MAX_USER_CHARS),
                app = turn.app.take(MAX_APP_CHARS),
                summary = turn.summary.take(MAX_SUMMARY_CHARS),
                agentMessage = turn.agentMessage?.take(MAX_REPLY_CHARS),
            ))
        }
        while (archive.size > MAX_SAVED_TURNS) archive.removeFirst()
        saveArchive()
    }

    /** Recent follow-up context. Historical data is not dumped into every prompt. */
    @Synchronized
    fun promptBlock(nowMs: Long = System.currentTimeMillis()): String {
        val lines = ArrayList<String>()
        var used = 0
        for ((age, turn) in turns.filter { nowMs - it.atMs <= MAX_AGE_MS }.asReversed().withIndex()) {
            val line = line(turn, detailed = age < DETAILED_TURNS)
            if (used + line.length > MAX_CHARS) break
            used += line.length
            lines += line
        }
        if (lines.isEmpty()) return ""
        return "Recent conversation (oldest first; use it only to resolve follow-ups; do not repeat completed actions):\n" +
            lines.asReversed().joinToString("")
    }

    /** A compact set of saved turns is included in Live session setup, so memory survives app restarts. */
    @Synchronized
    fun savedContextBlock(): String {
        if (!isEnabled() || archive.isEmpty()) return ""
        val lines = ArrayList<String>()
        var used = 0
        for (turn in archive.toList().asReversed().take(8)) {
            val item = buildString {
                append("- You: ").append(turn.userText.replace('\n', ' ').take(110))
                if (turn.summary.isNotBlank()) append(" | Outcome: ").append(turn.summary.replace('\n', ' ').take(90))
                if (!turn.agentMessage.isNullOrBlank()) append(" | JARVIS: ").append(turn.agentMessage.replace('\n', ' ').take(90))
                append('\n')
            }
            if (used + item.length > MAX_SAVED_CONTEXT_CHARS) break
            used += item.length
            lines += item
        }
        if (lines.isEmpty()) return ""
        return "Saved past conversation memory (use only when relevant; never assume an old task is still active):\n" +
            lines.asReversed().joinToString("")
    }

    /** Retrieves matching recent and older saved turns locally; only a small ranked excerpt reaches the model. */
    @Synchronized
    fun relevantContext(query: String): String {
        if (query.isBlank()) return ""
        val savedTimes = if (isEnabled()) archive.mapTo(HashSet()) { it.atMs } else emptySet()
        val sourceTurns = (if (isEnabled()) archive.toList() else emptyList()) + turns.toList()
        val docs = sourceTurns.distinctBy { it.atMs }.mapIndexed { index, turn ->
            ContextDocument(
                id = "conversation-$index-${turn.atMs}",
                source = if (turn.atMs in savedTimes) "saved conversation" else "recent conversation",
                text = listOf(turn.userText, turn.app, turn.summary, turn.agentMessage.orEmpty())
                    .filter { it.isNotBlank() }.joinToString(" | ")
            )
        }
        return LocalContextRag.retrieve(query, docs, limit = 5, maxChars = MAX_RETRIEVED_CHARS)
    }

    /** Deletes both the in-memory conversation and the encrypted archive. */
    @Synchronized
    fun clearSaved() {
        turns.clear()
        archive.clear()
        prefs?.savedConversationHistory = null
    }

    private fun isEnabled() = prefs?.conversationMemoryEnabled != false

    private fun loadArchive() {
        if (!isEnabled()) return
        val raw = runCatching { prefs?.savedConversationHistory }.getOrNull() ?: return
        runCatching {
            val array = JSONArray(raw)
            val start = (array.length() - MAX_SAVED_TURNS).coerceAtLeast(0)
            for (i in start until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val turn = ConversationTurn(
                    userText = item.optString("user"),
                    app = item.optString("app"),
                    summary = item.optString("summary"),
                    agentMessage = item.optString("reply").takeIf { it.isNotBlank() && it != "null" },
                    atMs = item.optLong("at", System.currentTimeMillis()),
                )
                if (isSafeToPersist(turn) && turn.userText.isNotBlank()) archive.addLast(turn)
            }
        }.onFailure {
            L.w("PhoneDive", "Saved conversation memory could not be read: ${it.message}")
        }
    }

    private fun saveArchive() {
        if (!isEnabled()) return
        runCatching {
            val json = JSONArray()
            archive.forEach { turn ->
                json.put(JSONObject()
                    .put("user", turn.userText)
                    .put("app", turn.app)
                    .put("summary", turn.summary)
                    .put("reply", turn.agentMessage.orEmpty())
                    .put("at", turn.atMs))
            }
            prefs?.savedConversationHistory = json.toString()
        }.onFailure {
            L.w("PhoneDive", "Encrypted conversation memory save failed: ${it.message}")
        }
    }

    private fun isSafeToPersist(turn: ConversationTurn): Boolean {
        val text = listOf(turn.userText, turn.summary, turn.agentMessage.orEmpty()).joinToString(" ")
        return !PRIVATE_DATA_RX.containsMatchIn(text)
    }

    private fun line(t: ConversationTurn, detailed: Boolean) = buildString {
        fun clip(s: String, n: Int) = s.replace('\n', ' ').trim().take(n)
        append("- User: \"").append(clip(t.userText, if (detailed) 160 else 80)).append('"')
        if (t.app.isNotBlank()) append(" | App: ").append(clip(t.app, 40))
        if (t.summary.isNotBlank()) append(" | Actions: ").append(clip(t.summary, if (detailed) 160 else 60))
        if (!t.agentMessage.isNullOrBlank()) append(" | JARVIS: \"").append(clip(t.agentMessage, if (detailed) 160 else 60)).append('"')
        append('\n')
    }

    companion object {
        const val MAX_TURNS = 12
        const val DETAILED_TURNS = 4
        const val MAX_AGE_MS = 30 * 60_000L
        const val MAX_CHARS = 2400
        const val MAX_SAVED_TURNS = 300
        const val MAX_RETRIEVED_CHARS = 1600
        const val MAX_SAVED_CONTEXT_CHARS = 1100
        private const val MAX_USER_CHARS = 900
        private const val MAX_APP_CHARS = 100
        private const val MAX_SUMMARY_CHARS = 500
        private const val MAX_REPLY_CHARS = 1400
        private val PRIVATE_DATA_RX = Regex(
            "(?i)\\b(password|passcode|pin|otp|one[ -]?time(?: password| code)?|cvv|cvc|api[ _-]?key|access[ _-]?token|refresh[ _-]?token|private[ _-]?key|secret key|aadhaar|aadhar|passport|credit card|debit card|bank account|account number|phone number|mobile number|email address|home address|personal address|medical record|diagnosis|prescription|medication|religion|religious|ethnicity|race|political affiliation|political party|sexual orientation|criminal record|trade union|union membership|pregnancy|disability|blood group|health condition|mental health)\\b" +
                "|\\b(?:AIza[0-9A-Za-z_-]{20,}|sk-[A-Za-z0-9]{20,}|Bearer\\s+[A-Za-z0-9._-]{16,})\\b" +
                "|\\b[6-9]\\d{9}\\b|\\b\\d{12,19}\\b|\\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}\\b"
        )
    }
}

/** Collects one Live turn from separate transcript, tool and reply events. */
class LiveTurnRecorder {
    private var startedAt = System.currentTimeMillis()
    private var user = ""
    private val actions = ArrayList<String>()
    private var said = ""
    private var confirmAnswer = false

    @Synchronized
    fun begin(isConfirmAnswer: Boolean = false, nowMs: Long = System.currentTimeMillis()) {
        confirmAnswer = isConfirmAnswer
        if (isConfirmAnswer) return
        startedAt = nowMs
        user = ""
        actions.clear()
        said = ""
    }

    @Synchronized fun heard(text: String) { if (!confirmAnswer) user = text }

    @Synchronized
    fun did(commands: String) {
        val one = commands.lines().filter { it.isNotBlank() }.joinToString("; ")
        if (one.isNotEmpty()) actions += one
    }

    @Synchronized fun answered(text: String) { said = text }

    @Synchronized
    fun turn(app: String): ConversationTurn? {
        if (user.isEmpty() || (actions.isEmpty() && said.isEmpty())) return null
        return ConversationTurn(user, app, actions.takeLast(4).joinToString("; "), said.ifEmpty { null }, startedAt)
    }
}

/** Bounds the size of each live session; the persistent archive is retrieved separately. */
object LiveContextLimit {
    const val TRIGGER_TOKENS = 32_000
    const val TARGET_TOKENS = 16_000
}
