package app.phonedive

import org.json.JSONArray
import org.json.JSONObject

/**
 * Encrypted, single-task checkpoint journal.
 *
 * A running task is never resumed automatically after process death. It is marked interrupted
 * and can only continue after the user says "resume"; the planner first receives a fresh screen
 * observation and a warning about any action that may have been in flight.
 */
data class TaskCheckpoint(
    val id: String,
    val request: String,
    val status: String,
    val stage: String,
    val history: List<String>,
    val failures: Map<String, Int>,
    val pendingAction: String?,
    val lastApp: String,
    val summary: String,
    val updatedAt: Long,
)

object TaskCheckpointCodec {
    fun encode(checkpoint: TaskCheckpoint): String {
        val history = JSONArray().apply {
            checkpoint.history.takeLast(TaskJournal.MAX_HISTORY).forEach { put(it.take(700)) }
        }
        val failures = JSONObject().apply {
            checkpoint.failures.entries.toList().takeLast(TaskJournal.MAX_FAILURE_KEYS).forEach { (key, count) ->
                put(key.take(500), count.coerceAtLeast(0))
            }
        }
        return JSONObject()
            .put("id", checkpoint.id)
            .put("request", checkpoint.request.take(2000))
            .put("status", checkpoint.status)
            .put("stage", checkpoint.stage)
            .put("history", history)
            .put("failures", failures)
            .put("pendingAction", checkpoint.pendingAction)
            .put("lastApp", checkpoint.lastApp.take(160))
            .put("summary", checkpoint.summary.take(700))
            .put("updatedAt", checkpoint.updatedAt)
            .toString()
    }

    fun decode(raw: String?): TaskCheckpoint? = runCatching {
        if (raw.isNullOrBlank()) return null
        val json = JSONObject(raw)
        val historyJson = json.optJSONArray("history") ?: JSONArray()
        val history = buildList {
            for (i in 0 until historyJson.length()) {
                historyJson.optString(i).takeIf { it.isNotBlank() }?.let(::add)
            }
        }
        val failureJson = json.optJSONObject("failures") ?: JSONObject()
        val failures = LinkedHashMap<String, Int>()
        val keys = failureJson.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            failures[key] = failureJson.optInt(key, 0).coerceAtLeast(0)
        }
        val id = json.optString("id", "")
        val request = json.optString("request", "")
        if (id.isBlank() || request.isBlank()) return null
        TaskCheckpoint(
            id = id,
            request = request,
            status = json.optString("status", "interrupted"),
            stage = json.optString("stage", "unknown"),
            history = history,
            failures = failures,
            pendingAction = json.optString("pendingAction").takeIf { it.isNotBlank() && it != "null" },
            lastApp = json.optString("lastApp", ""),
            summary = json.optString("summary", ""),
            updatedAt = json.optLong("updatedAt", 0L),
        )
    }.getOrNull()
}

class TaskJournal(private val prefs: Prefs) {
    @Synchronized
    fun load(): TaskCheckpoint? = TaskCheckpointCodec.decode(prefs.autonomousTaskSnapshot)

    @Synchronized
    fun begin(task: Task) {
        save(task, status = "running", stage = "planning", summary = "")
    }

    @Synchronized
    fun checkpoint(task: Task, stage: String) {
        val previous = load()
        if (previous?.id == task.id && previous.status != "running") return
        save(task, status = "running", stage = stage, summary = task.log.lastOrNull().orEmpty())
    }

    @Synchronized
    fun finish(task: Task, status: String, summary: String) {
        save(task, status = status, stage = status, summary = summary)
    }

    /** Converts a stale running marker into a resumable interruption; never executes anything. */
    @Synchronized
    fun markRunningAsInterrupted(): TaskCheckpoint? {
        val previous = load() ?: return null
        if (previous.status != "running") return previous
        val interrupted = previous.copy(
            status = "interrupted",
            stage = "interrupted",
            summary = "The app stopped while this task was running. Say resume to continue safely.",
            updatedAt = System.currentTimeMillis(),
        )
        prefs.autonomousTaskSnapshot = TaskCheckpointCodec.encode(interrupted)
        return interrupted
    }

    @Synchronized
    fun resumable(): TaskCheckpoint? = load()?.takeIf { isResumable(it.status) }

    private fun save(task: Task, status: String, stage: String, summary: String) {
        val checkpoint = TaskCheckpoint(
            id = task.id,
            request = task.text,
            status = status,
            stage = stage,
            history = task.log.takeLast(MAX_HISTORY),
            failures = task.failureCounts.toMap(),
            pendingAction = task.pendingAction,
            lastApp = task.lastApp,
            summary = summary,
            updatedAt = System.currentTimeMillis(),
        )
        prefs.autonomousTaskSnapshot = TaskCheckpointCodec.encode(checkpoint)
    }

    companion object {
        const val MAX_HISTORY = 24
        const val MAX_FAILURE_KEYS = 16

        fun isResumable(status: String): Boolean =
            status in setOf("paused", "interrupted", "blocked", "failed")
    }
}
