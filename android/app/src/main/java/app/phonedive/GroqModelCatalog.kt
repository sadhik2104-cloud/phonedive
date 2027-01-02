package app.phonedive

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Loads the chat-capable models exposed by Groq for the saved API key.
 * The server's /models response is authoritative; the picker cache is only a convenience.
 */
internal object GroqModelCatalog {
    const val MODELS_ENDPOINT = "https://api.groq.com/openai/v1/models"
    const val CHAT_COMPLETIONS_ENDPOINT = "https://api.groq.com/openai/v1/chat/completions"
    const val DEFAULT_MODEL = "openai/gpt-oss-120b"

    private val nonChatModelHints = listOf(
        "whisper", "transcribe", "translation", "tts", "speech", "audio",
        "embedding", "embed", "prompt-guard", "guard", "safeguard", "moderation",
    )
    private val modelIdPattern = Regex("[A-Za-z0-9][A-Za-z0-9._-]*(/[A-Za-z0-9][A-Za-z0-9._-]*)?")

    fun isValidModelId(id: String): Boolean =
        id.length in 1..128 && modelIdPattern.matches(id)

    fun supportsReasoningEffort(id: String): Boolean {
        val normalized = id.lowercase(Locale.ROOT)
        return normalized.startsWith("openai/gpt-oss-") ||
            normalized == "qwen/qwen3.8-27b" ||
            normalized == "meta-models/muse-spark-open"
    }

    fun parseModels(json: String): List<Assistants.Model> = runCatching {
        val data = JSONObject(json).optJSONArray("data") ?: JSONArray()
        buildList {
            for (index in 0 until data.length()) {
                val item = data.optJSONObject(index) ?: continue
                val id = item.optString("id").trim()
                if (!isValidModelId(id)) continue
                val normalized = id.lowercase(Locale.ROOT)
                if (nonChatModelHints.any { normalized.contains(it) }) continue
                val objectType = item.optString("object", "model")
                if (objectType.isNotBlank() && objectType != "model") continue
                val owner = item.optString("owned_by").trim()
                add(
                    Assistants.Model(
                        id = id,
                        name = Assistants.displayName("groq", id),
                        note = owner.takeIf { it.isNotBlank() } ?: "Groq hosted model",
                    )
                )
            }
        }.distinctBy { it.id }.sortedWith(
            compareBy<Assistants.Model>({ it.id != DEFAULT_MODEL }, { it.id.lowercase(Locale.ROOT) })
        )
    }.getOrDefault(emptyList())

    fun encodeModels(models: List<Assistants.Model>): String =
        JSONArray().apply {
            models.forEach { model ->
                put(
                    JSONObject()
                        .put("id", model.id)
                        .put("name", model.name)
                        .put("note", model.note)
                )
            }
        }.toString()

    fun cachedModels(json: String): List<Assistants.Model> = runCatching {
        val array = JSONArray(json)
        buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val id = item.optString("id").trim()
                if (!isValidModelId(id)) continue
                add(
                    Assistants.Model(
                        id = id,
                        name = item.optString("name").ifBlank { Assistants.displayName("groq", id) },
                        note = item.optString("note"),
                    )
                )
            }
        }.distinctBy { it.id }
    }.getOrDefault(emptyList())

    fun modelsForPicker(cache: String, selectedModel: String): List<Assistants.Model> {
        val available = cachedModels(cache).ifEmpty {
            listOf(
                Assistants.Model(
                    DEFAULT_MODEL,
                    Assistants.displayName("groq", DEFAULT_MODEL),
                    "Default Groq model",
                )
            )
        }.toMutableList()
        if (selectedModel.isNotBlank() && available.none { it.id == selectedModel }) {
            available += Assistants.Model(
                selectedModel,
                Assistants.displayName("groq", selectedModel),
                "Currently selected model",
            )
        }
        return available
    }

    suspend fun fetchModels(apiKey: String): List<Assistants.Model> = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isBlank()) throw PlannerError("Add a Groq API key before refreshing models.")
        val request = Request.Builder()
            .url(MODELS_ENDPOINT)
            .header("Authorization", "Bearer $key")
            .header("Accept", "application/json")
            .get()
            .build()
        Http.auth.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val detail = runCatching {
                    JSONObject(body).optJSONObject("error")?.optString("message")
                }.getOrNull().orEmpty().ifBlank { body.take(240) }
                throw PlannerError("Groq models HTTP ${response.code}: ${detail.take(240)}")
            }
            parseModels(body).also { models ->
                if (models.isEmpty()) {
                    throw PlannerError("Groq returned no chat-capable models for this API key.")
                }
            }
        }
    }
}
