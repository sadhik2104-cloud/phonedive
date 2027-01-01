package app.phonedive

import org.json.JSONArray
import org.json.JSONObject

/** Explicit thumbs-up/correction signals; this adjusts local prompting and does not train provider weights. */
internal data class PreferenceFeedbackSignal(val helpful: Boolean)

internal object PreferenceFeedbackCommandParser {
    fun parse(text: String): PreferenceFeedbackSignal? {
        val normalized = Words.norm(text).trim().lowercase()
            .removePrefix("jarvis ")
            .trim()
        return when (normalized) {
            "feedback helpful" -> PreferenceFeedbackSignal(helpful = true)
            "feedback correction" -> PreferenceFeedbackSignal(helpful = false)
            else -> null
        }
    }
}

internal class PreferenceFeedbackMemory(private val prefs: Prefs) {
    @Synchronized
    fun record(signal: PreferenceFeedbackSignal) {
        val votes = readVotes()
        votes.put(JSONObject()
            .put("helpful", signal.helpful)
            .put("at", System.currentTimeMillis()))
        while (votes.length() > MAX_SIGNALS) votes.remove(0)
        prefs.preferenceFeedbackJson = JSONObject().put("votes", votes).toString()
    }

    @Synchronized
    fun promptBlock(): String {
        val votes = readVotes()
        if (votes.length() == 0) return ""
        var helpful = 0
        var corrections = 0
        for (i in 0 until votes.length()) {
            if (votes.optJSONObject(i)?.optBoolean("helpful", false) == true) helpful++ else corrections++
        }
        return buildString {
            append("Explicit local feedback profile (RLHF-inspired preference signals, not model training): ")
            append("$helpful helpful signal(s), $corrections correction signal(s) in the recent feedback window. ")
            append("Use these only as weak guidance to improve response style and task approach; ")
            append("the latest user instruction, accuracy, safety and required consent always take priority.")
        }
    }

    private fun readVotes(): JSONArray = runCatching {
        JSONObject(prefs.preferenceFeedbackJson ?: "{}").optJSONArray("votes") ?: JSONArray()
    }.getOrDefault(JSONArray())

    private companion object {
        const val MAX_SIGNALS = 12
    }
}
