package app.phonedive

import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One request of the user and what the agent did for it. */
data class ConversationTurn(
    val userText: String,
    val app: String,
    val summary: String,
    val agentMessage: String? = null,
    val atMs: Long = System.currentTimeMillis(),
)

/**
 * The short-term memory that all providers share, so "yes, install it" keeps its meaning after a provider change.
 *
 * The text goes to the model with every step of a task, so its size is a direct cost.
 * The newest turns keep their detail. Older turns are short. [MAX_CHARS] limits the total.
 */
class ConversationMemory(private val prefs: Prefs? = null) {
    private val turns = ArrayDeque<ConversationTurn>()
    private val persistenceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var persistenceJob: Job? = null
    private var persistenceRevision = 0L

    init { restore() }

    @Synchronized private fun restore() {
        if (prefs?.conversationMemoryEnabled == false) return
        val raw = prefs?.savedConversationTurns ?: return
        runCatching {
            val rows = JSONArray(raw)
            val start = (rows.length() - MAX_TURNS).coerceAtLeast(0)
            for (i in start until rows.length()) {
                val row = rows.getJSONObject(i)
                turns.addLast(ConversationTurn(
                    userText = row.optString("u"),
                    app = row.optString("a"),
                    summary = row.optString("s"),
                    agentMessage = row.optString("r").takeIf { it.isNotBlank() },
                    atMs = row.optLong("t", System.currentTimeMillis()),
                ))
            }
        }.onFailure { L.w("PhoneDive", "Conversation memory restore failed: ${it.message}") }
    }

    /**
     * Debounced encrypted persistence. Serialization and Android Keystore AES-GCM work run on
     * Dispatchers.IO so recording a turn never blocks the voice/UI thread.
     */
    @Synchronized private fun persist() {
        if (prefs == null) return
        persistenceRevision++
        if (persistenceJob?.isActive == true) return
        persistenceJob = persistenceScope.launch {
            while (true) {
                delay(PERSIST_DEBOUNCE_MS)
                val (revision, snapshot) = synchronized(this@ConversationMemory) {
                    persistenceRevision to turns.toList()
                }
                runCatching {
                    val rows = JSONArray()
                    snapshot.forEach { turn ->
                        rows.put(JSONObject()
                            .put("u", turn.userText)
                            .put("a", turn.app)
                            .put("s", turn.summary)
                            .put("r", turn.agentMessage.orEmpty())
                            .put("t", turn.atMs))
                    }
                    prefs.savedConversationTurns = rows.toString().takeIf { snapshot.isNotEmpty() }
                }.onFailure { L.w("PhoneDive", "Conversation memory save failed: ${it.message}") }

                // Clear the job while holding the same lock used by record(); a concurrent record
                // then either gets included in this loop or starts a new writer, never gets lost.
                val finished = synchronized(this@ConversationMemory) {
                    if (persistenceRevision == revision) {
                        persistenceJob = null
                        true
                    } else false
                }
                if (finished) break
            }
        }
    }

    val size: Int @Synchronized get() = turns.size

    /** Read-only snapshot for local prediction and speech-context preparation. */
    @Synchronized
    fun recentTurns(limit: Int = 8): List<ConversationTurn> =
        turns.takeLast(limit.coerceIn(0, MAX_TURNS)).toList()

    @Synchronized fun clear() { turns.clear(); persist() }

    /** Adds a turn. A turn with the same start time replaces the last one: a Live turn grows while it runs. */
    @Synchronized
    fun record(turn: ConversationTurn) {
        if (prefs?.conversationMemoryEnabled == false) return
        if (turns.lastOrNull()?.atMs == turn.atMs) turns.removeLast()
        turns.addLast(turn)
        while (turns.size > MAX_TURNS) turns.removeFirst()
        persist()
    }

    /** The memory as prompt text, oldest first. Empty when there is nothing recent. */
    @Synchronized
    fun promptBlock(nowMs: Long = System.currentTimeMillis()): String {
        if (prefs?.conversationMemoryEnabled == false) return ""
        val lines = ArrayList<String>()
        var used = 0
        for ((age, turn) in turns.filter { nowMs - it.atMs <= MAX_AGE_MS }.asReversed().withIndex()) {
            val line = line(turn, detailed = age < DETAILED_TURNS)
            if (used + line.length > MAX_CHARS) break
            used += line.length
            lines += line
        }
        if (lines.isEmpty()) return ""
        return "Recent conversation (oldest first; use it only to resolve \"it\", \"that\", \"yes\" or a follow-up; do not repeat these actions):\n" +
            lines.asReversed().joinToString("")
    }

    /** Relevant historical turns for this question, ranked locally and bounded before prompt injection. */
    @Synchronized
    fun relevantContext(query: String): String {
        if (prefs?.conversationMemoryEnabled == false) return ""
        val docs = turns.mapIndexed { index, turn ->
            ContextDocument(
                id = "turn-$index-${turn.atMs}",
                source = "recent conversation",
                text = listOf(turn.userText, turn.app, turn.summary, turn.agentMessage.orEmpty())
                    .filter { it.isNotBlank() }.joinToString(" | ")
            )
        }
        return LocalContextRag.retrieve(query, docs, limit = 3, maxChars = 800)
    }

    private fun line(t: ConversationTurn, detailed: Boolean) = buildString {
        fun clip(s: String, n: Int) = s.replace('\n', ' ').trim().take(n)
        append("- User: \"").append(clip(t.userText, if (detailed) 160 else 80)).append('"')
        if (t.app.isNotBlank()) append(" | App: ").append(clip(t.app, 40))
        if (t.summary.isNotBlank()) append(" | Actions: ").append(clip(t.summary, if (detailed) 160 else 60))
        if (!t.agentMessage.isNullOrBlank()) append(" | Agent: \"").append(clip(t.agentMessage, if (detailed) 160 else 60)).append('"')
        append('\n')
    }

    companion object {
        const val MAX_TURNS = 300
        const val DETAILED_TURNS = 4
        const val MAX_AGE_MS = 30 * 60_000L
        const val PERSIST_DEBOUNCE_MS = 180L
        const val MAX_CHARS = 2400
    }
}

/** Collects one Live turn from the separate transcript, tool and reply events. */
class LiveTurnRecorder {
    private var startedAt = System.currentTimeMillis()
    private var user = ""
    private val actions = ArrayList<String>()
    private var said = ""
    private var confirmAnswer = false

    /** The user starts to speak or type. The answer to a confirm card belongs to the turn that asked. */
    @Synchronized
    fun begin(isConfirmAnswer: Boolean = false, nowMs: Long = System.currentTimeMillis()) {
        confirmAnswer = isConfirmAnswer
        if (isConfirmAnswer) return
        startedAt = nowMs
        user = ""
        actions.clear()
        said = ""
    }

    @Synchronized
    fun heard(text: String) { if (!confirmAnswer) user = text }

    @Synchronized
    fun did(commands: String) {
        val one = commands.lines().filter { it.isNotBlank() }.joinToString("; ")
        if (one.isNotEmpty()) actions += one
    }

    @Synchronized
    fun answered(text: String) { said = text }

    /** The turn so far, or null when there is nothing useful to remember. */
    @Synchronized
    fun turn(app: String): ConversationTurn? {
        if (user.isEmpty() || (actions.isEmpty() && said.isEmpty())) return null
        return ConversationTurn(user, app, actions.takeLast(4).joinToString("; "), said.ifEmpty { null }, startedAt)
    }
}

/**
 * The size limit of a Live session. The server counts the full session again on each turn,
 * so without a limit the cost of a turn grows up to about 105,000 tokens.
 * At [TRIGGER_TOKENS] the server drops the oldest content down to [TARGET_TOKENS].
 * The system instruction always stays, and it holds the [ConversationMemory] text.
 */
object LiveContextLimit {
    const val TRIGGER_TOKENS = 32_000
    const val TARGET_TOKENS = 16_000
}
