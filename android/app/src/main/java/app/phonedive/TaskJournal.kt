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


/** Minimal encrypted audit record. Message bodies, passwords and typed text are never stored. */
data class ActionAuditRecord(
    val id: String,
    val timestamp: Long,
    val action: String,
    val target: String,
    val app: String,
    val packageName: String,
    val decision: String,
)

object ActionAuditCodec {
    const val MAX_ENTRIES = 100

    fun append(existing: String?, record: ActionAuditRecord): String {
        val previous = runCatching { JSONArray(existing ?: "[]") }.getOrDefault(JSONArray())
        val next = JSONArray()
        val start = (previous.length() - (MAX_ENTRIES - 1)).coerceAtLeast(0)
        for (i in start until previous.length()) {
            val item = previous.optJSONObject(i) ?: continue
            next.put(item)
        }
        next.put(JSONObject()
            .put("id", record.id)
            .put("timestamp", record.timestamp)
            .put("action", record.action.take(40))
            .put("target", record.target.take(120))
            .put("app", record.app.take(100))
            .put("package", record.packageName.take(140))
            .put("decision", record.decision.take(80)))
        return next.toString()
    }

    fun decode(raw: String?): List<ActionAuditRecord> = runCatching {
        val json = JSONArray(raw ?: "[]")
        buildList {
            for (i in 0 until json.length()) {
                val item = json.optJSONObject(i) ?: continue
                add(ActionAuditRecord(
                    id = item.optString("id"),
                    timestamp = item.optLong("timestamp"),
                    action = item.optString("action"),
                    target = item.optString("target"),
                    app = item.optString("app"),
                    packageName = item.optString("package"),
                    decision = item.optString("decision"),
                ))
            }
        }
    }.getOrDefault(emptyList())
}

class ActionAuditJournal(private val prefs: Prefs) {
    @Synchronized
    fun record(record: ActionAuditRecord) {
        prefs.actionAuditTrail = ActionAuditCodec.append(prefs.actionAuditTrail, record)
    }

    @Synchronized
    fun recent(limit: Int = 25): List<ActionAuditRecord> =
        ActionAuditCodec.decode(prefs.actionAuditTrail).takeLast(limit.coerceIn(1, ActionAuditCodec.MAX_ENTRIES))
}

/** Context token used to reject approval when the foreground screen changed while waiting. */
data class ActionStateSnapshot(
    val packageName: String,
    val app: String,
    val windowSerial: Int,
    val fingerprint: String,
)

object ActionStateGuard {
    fun capture(obs: Observation) = ActionStateSnapshot(
        packageName = obs.pkg,
        app = obs.app,
        windowSerial = obs.windowSerial,
        fingerprint = obs.fingerprint,
    )

    fun unchanged(before: ActionStateSnapshot, after: ActionStateSnapshot): Boolean =
        before.packageName.isNotBlank() &&
            before.packageName == after.packageName &&
            before.windowSerial == after.windowSerial &&
            before.fingerprint.isNotBlank() &&
            before.fingerprint == after.fingerprint
}
