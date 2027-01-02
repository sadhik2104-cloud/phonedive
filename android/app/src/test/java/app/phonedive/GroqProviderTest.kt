package app.phonedive

import okhttp3.Request
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GroqProviderTest {
    @Test
    fun parsesActiveChatModelsAndExcludesAudioEmbeddingAndGuardModels() {
        val json = """
            {
              "object": "list",
              "data": [
                {"id":"openai/gpt-oss-120b","object":"model","owned_by":"openai"},
                {"id":"qwen/qwen3.8-27b","object":"model","owned_by":"qwen"},
                {"id":"whisper-large-v3","object":"model","owned_by":"groq"},
                {"id":"playai-tts","object":"model","owned_by":"playai"},
                {"id":"nomic-embed-text","object":"model","owned_by":"nomic"},
                {"id":"meta-llama/llama-guard-4-12b","object":"model","owned_by":"meta"}
              ]
            }
        """.trimIndent()

        val models = GroqModelCatalog.parseModels(json)
        val ids = models.map { it.id }

        assertTrue(ids.contains("openai/gpt-oss-120b"))
        assertTrue(ids.contains("qwen/qwen3.8-27b"))
        assertFalse(ids.contains("whisper-large-v3"))
        assertFalse(ids.contains("playai-tts"))
        assertFalse(ids.contains("nomic-embed-text"))
        assertFalse(ids.contains("meta-llama/llama-guard-4-12b"))
    }

    @Test
    fun cachedModelsRoundTripAndKeepAnUnlistedCurrentSelection() {
        val models = GroqModelCatalog.parseModels(
            """{"data":[{"id":"openai/gpt-oss-120b","object":"model","owned_by":"openai"}]}"""
        )
        val cache = GroqModelCatalog.encodeModels(models)
        val restored = GroqModelCatalog.cachedModels(cache)
        val picker = GroqModelCatalog.modelsForPicker(cache, "my-org/custom-chat-model")

        assertEquals(models.map { it.id }, restored.map { it.id })
        assertTrue(picker.any { it.id == "my-org/custom-chat-model" })
    }

    @Test
    fun chatRequestUsesTheGroqEndpointAndOpenAiCompatiblePayload() {
        val request: Request = buildGroqChatCompletionRequest(
            apiKey = "test-groq-key",
            model = "openai/gpt-oss-120b",
            turn = Turn("task-1", "Be concise.", "Hello", null, thinking = false),
        )
        val buffer = Buffer()
        request.body!!.writeTo(buffer)
        val body = JSONObject(buffer.readUtf8())

        assertEquals(GroqModelCatalog.CHAT_COMPLETIONS_ENDPOINT, request.url.toString())
        assertEquals("Bearer test-groq-key", request.header("Authorization"))
        assertEquals("openai/gpt-oss-120b", body.getString("model"))
        assertTrue(body.getBoolean("stream"))
        assertEquals(1200, body.getInt("max_completion_tokens"))
        assertEquals("low", body.getString("reasoning_effort"))
        assertFalse(body.getBoolean("include_reasoning"))
    }

    @Test
    fun reasoningOptionsAreOmittedForModelsThatDoNotSupportThem() {
        val request = buildGroqChatCompletionRequest(
            apiKey = "test-groq-key",
            model = "llama-3.3-70b-versatile",
            turn = Turn("task-2", "Be concise.", "Hello", null),
        )
        val buffer = Buffer()
        request.body!!.writeTo(buffer)
        val body = JSONObject(buffer.readUtf8())

        assertFalse(body.has("reasoning_effort"))
        assertFalse(body.has("include_reasoning"))
    }

    @Test
    fun rejectsBlankKeysAndMalformedModelIds() {
        val blankKey = runCatching {
            buildGroqChatCompletionRequest("", GroqModelCatalog.DEFAULT_MODEL, Turn("t", "s", "u", null))
        }.exceptionOrNull()
        val badModel = runCatching {
            buildGroqChatCompletionRequest("key", "https://evil.example", Turn("t", "s", "u", null))
        }.exceptionOrNull()

        assertTrue(blankKey is PlannerError)
        assertTrue(badModel is PlannerError)
    }
}
