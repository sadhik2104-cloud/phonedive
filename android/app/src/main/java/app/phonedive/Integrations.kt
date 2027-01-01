package app.phonedive

import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class HomeAssistantCommand(val target: String, val action: String)

/** Narrow parser for reversible smart-home commands. */
object HomeAssistantVoiceCommand {
    private val prefix = Regex("(?i)^(?:please\\s+)?(?:turn|switch)\\s+(on|off|toggle)\\s+(?:the\\s+)?(.+?)[.!?]*$")
    private val objectSuffix = Regex("(?i)^(?:turn|switch)\\s+(?:the\\s+)?(.+?)\\s+(on|off|toggle)(?:\\s+(?:please|pannu|panunga|pannunga))?[.!?]*$")
    private val suffix = Regex("(?i)^(.+?)\\s+(on|off|toggle)(?:\\s+(?:please|pannu|panunga|pannunga))?[.!?]*$")

    fun parse(input: String): HomeAssistantCommand? {
        val text = input.trim().replace(Regex("(?i)^hey\\s+jarvis[, ]*"), "").trim()
        val first = prefix.matchEntire(text)
        val middle = if (first == null) objectSuffix.matchEntire(text) else null
        val last = if (first == null && middle == null) suffix.matchEntire(text) else null
        val action = first?.groupValues?.get(1)?.lowercase(Locale.ROOT)
            ?: middle?.groupValues?.get(2)?.lowercase(Locale.ROOT)
            ?: last?.groupValues?.get(2)?.lowercase(Locale.ROOT)
            ?: return null
        val rawTarget = first?.groupValues?.get(2) ?: middle?.groupValues?.get(1) ?: last?.groupValues?.get(1)
        val target = rawTarget?.trim()?.replace(Regex("(?i)^(?:the|my)\\s+"), "")?.trim()?.trimEnd('.', '?', '!')
            ?.replace(Regex("(?i)\\s+(?:ah|a)$"), "")
            ?.takeIf { it.length in 2..80 } ?: return null
        if (target.split(Regex("\\s+")).any { it.lowercase(Locale.ROOT) in setOf("all", "everything") }) return null
        return HomeAssistantCommand(target, action)
    }
}

/** External integrations; notification messages, backups and telemetry exclude spoken commands. */
object JARVISIntegrations {
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private fun isHttps(value: String): Boolean {
        val uri = runCatching { Uri.parse(value) }.getOrNull() ?: return false
        return uri.scheme.equals("https", true) && !uri.host.isNullOrBlank()
    }

    private suspend fun execute(request: Request): Pair<Int, String> = withContext(Dispatchers.IO) {
        Http.research.newCall(request).execute().use { response ->
            response.code to response.body?.string().orEmpty().take(5000)
        }
    }

    private fun haBase(prefs: Prefs): String {
        val base = prefs.homeAssistantUrl.trimEnd('/')
        require(isHttps(base)) { "Home Assistant needs an HTTPS base URL." }
        require(!prefs.homeAssistantToken.isNullOrBlank()) { "Add a Home Assistant long-lived access token in Settings." }
        return base
    }

    private fun haRequest(url: String, token: String): Request.Builder =
        Request.Builder().url(url).header("Authorization", "Bearer " + token).header("Accept", "application/json")

    suspend fun testHomeAssistant(prefs: Prefs): String = withContext(Dispatchers.IO) {
        runCatching {
            val (code, body) = execute(haRequest(haBase(prefs) + "/api/", prefs.homeAssistantToken!!).get().build())
            if (code in 200..299) "Home Assistant connected."
            else "Home Assistant HTTP " + code + ": " + body.take(180)
        }.getOrElse { "Home Assistant test failed: " + (it.message ?: "unknown error") }
    }

    suspend fun controlHomeAssistant(prefs: Prefs, command: HomeAssistantCommand): String = withContext(Dispatchers.IO) {
        runCatching {
            val base = haBase(prefs)
            val token = prefs.homeAssistantToken!!
            val (stateCode, stateBody) = execute(haRequest(base + "/api/states", token).get().build())
            require(stateCode in 200..299) { "Home Assistant states request returned HTTP " + stateCode }
            val states = JSONArray(stateBody)
            val query = normalize(command.target)
            val matches = ArrayList<Pair<JSONObject, Boolean>>()
            for (i in 0 until states.length()) {
                val item = states.optJSONObject(i) ?: continue
                val entityId = item.optString("entity_id")
                val domain = entityId.substringBefore('.', "")
                if (domain !in setOf("light", "switch", "fan", "climate", "input_boolean")) continue
                val attributes = item.optJSONObject("attributes") ?: JSONObject()
                val friendly = attributes.optString("friendly_name", entityId.substringAfter('.').replace('_', ' '))
                val exact = normalize(friendly) == query || normalize(entityId.substringAfter('.')) == query
                val partial = normalize(friendly).contains(query) || normalize(entityId.substringAfter('.')).contains(query)
                if (exact || partial) matches += item to exact
            }
            val exact = matches.filter { it.second }
            val candidates = if (exact.isNotEmpty()) exact else matches
            require(candidates.isNotEmpty()) { "No matching Home Assistant light, switch, fan or climate entity was found for " + command.target + "." }
            require(candidates.size == 1) { "More than one Home Assistant entity matches " + command.target + ". Use its exact friendly name." }
            val selected = candidates.first().first
            val entityId = selected.optString("entity_id")
            val domain = entityId.substringBefore('.')
            val previous = selected.optString("state")
            val effectiveAction = if (command.action == "toggle") {
                if (previous == "off") "on" else "off"
            } else command.action
            val service = when (effectiveAction) {
                "on" -> "turn_on"
                "off" -> "turn_off"
                else -> error("Unsupported action")
            }
            val body = JSONObject().put("entity_id", entityId).toString().toRequestBody(jsonType)
            val (serviceCode, serviceBody) = execute(
                haRequest(base + "/api/services/" + domain + "/" + service, token).post(body).build()
            )
            require(serviceCode in 200..299) { "Home Assistant service returned HTTP " + serviceCode + ": " + serviceBody.take(180) }
            var verified = false
            repeat(5) {
                if (!verified) {
                    delay(250)
                    val (verifyCode, verifyBody) = execute(haRequest(base + "/api/states/" + entityId, token).get().build())
                    if (verifyCode in 200..299) {
                        val state = JSONObject(verifyBody).optString("state")
                        verified = when (effectiveAction) {
                            "on" -> state != "off" && state != "unavailable"
                            "off" -> state == "off"
                            else -> false
                        }
                    }
                }
            }
            require(verified) { "Home Assistant accepted the request, but the final device state could not be verified." }
            "Verified: " + entityId + " is " + effectiveAction + "."
        }.getOrElse { "Home Assistant control failed: " + (it.message ?: "unknown error") }
    }

    private fun normalize(value: String): String =
        value.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]"), "")

    suspend fun sendTestNotification(prefs: Prefs): String =
        sendNotification(prefs, "JARVIS integration test", "Your configured notification connection is working.")

    suspend fun onTaskFinished(prefs: Prefs, success: Boolean) {
        val title = if (success) "JARVIS task completed" else "JARVIS task needs attention"
        val message = if (success) "A task finished and its result was verified." else "A task stopped before completion could be verified."
        if (prefs.notificationsEnabled) {
            runCatching { sendNotification(prefs, title, message) }
                .onFailure { L.w("PhoneDive", "notification delivery failed: " + (it.message ?: it.javaClass.simpleName)) }
        }
        if (prefs.remoteLoggingEnabled) {
            runCatching { sendGraylogEvent(prefs, if (success) "task.completed" else "task.blocked", if (success) 6 else 4) }
                .onFailure { L.w("PhoneDive", "Graylog delivery failed: " + (it.message ?: it.javaClass.simpleName)) }
        }
        if (success && prefs.autoLanBackupEnabled && prefs.lanBackupUrl.isNotBlank()) {
            runCatching { backupNow(prefs) }
                .onFailure { L.w("PhoneDive", "LAN backup failed: " + (it.message ?: it.javaClass.simpleName)) }
        }
    }

    private suspend fun sendNotification(prefs: Prefs, title: String, message: String): String = withContext(Dispatchers.IO) {
        val delivered = ArrayList<String>()
        val failures = ArrayList<String>()
        val pushbullet = prefs.pushbulletToken
        if (!pushbullet.isNullOrBlank()) {
            runCatching {
                val body = JSONObject().put("type", "note").put("title", title).put("body", message).toString().toRequestBody(jsonType)
                val request = Request.Builder().url("https://api.pushbullet.com/v2/pushes").header("Access-Token", pushbullet).post(body).build()
                val (code, _) = execute(request)
                require(code in 200..299) { "Pushbullet HTTP " + code }
                delivered += "Pushbullet"
            }.onFailure { failures += "Pushbullet: " + (it.message ?: "failed") }
        }
        val appToken = prefs.pushoverAppToken
        val userKey = prefs.pushoverUserKey
        if (!appToken.isNullOrBlank() && !userKey.isNullOrBlank()) {
            runCatching {
                val body = FormBody.Builder().add("token", appToken).add("user", userKey).add("title", title).add("message", message).build()
                val (code, _) = execute(Request.Builder().url("https://api.pushover.net/1/messages.json").post(body).build())
                require(code in 200..299) { "Pushover HTTP " + code }
                delivered += "Pushover"
            }.onFailure { failures += "Pushover: " + (it.message ?: "failed") }
        }
        val webhook = prefs.notificationWebhookUrl
        if (webhook.isNotBlank()) {
            runCatching {
                require(isHttps(webhook)) { "Notification webhook URL must use HTTPS" }
                val body = JSONObject().put("event", "jarvis.notification").put("title", title).put("message", message).toString().toRequestBody(jsonType)
                val builder = Request.Builder().url(webhook).post(body)
                prefs.notificationWebhookSecret?.takeIf { it.isNotBlank() }?.let { builder.header("Authorization", "Bearer " + it) }
                val (code, _) = execute(builder.build())
                require(code in 200..299) { "Webhook HTTP " + code }
                delivered += "webhook"
            }.onFailure { failures += "webhook: " + (it.message ?: "failed") }
        }
        val sid = prefs.twilioAccountSid
        val auth = prefs.twilioAuthToken
        val from = prefs.twilioFrom
        val to = prefs.twilioTo
        if (!sid.isNullOrBlank() && !auth.isNullOrBlank() && from.isNotBlank() && to.isNotBlank()) {
            runCatching {
                val credentials = Base64.encodeToString((sid + ":" + auth).toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                val body = FormBody.Builder().add("From", from).add("To", to).add("Body", title + ": " + message).build()
                val request = Request.Builder()
                    .url("https://api.twilio.com/2010-04-01/Accounts/" + sid + "/Messages.json")
                    .header("Authorization", "Basic " + credentials).post(body).build()
                val (code, _) = execute(request)
                require(code in 200..299) { "Twilio HTTP " + code }
                delivered += "Twilio SMS"
            }.onFailure { failures += "Twilio: " + (it.message ?: "failed") }
        }
        when {
            delivered.isNotEmpty() && failures.isEmpty() -> "Notification sent via " + delivered.joinToString(", ") + "."
            delivered.isNotEmpty() -> "Sent via " + delivered.joinToString(", ") + "; some destinations failed: " + failures.joinToString("; ")
            failures.isNotEmpty() -> "All configured notification destinations failed: " + failures.joinToString("; ")
            else -> "No notification destination is configured. Add Pushbullet, Pushover, a webhook or Twilio in Settings > Integrations."
        }
    }

    suspend fun backupNow(prefs: Prefs): String = withContext(Dispatchers.IO) {
        runCatching {
            val url = prefs.lanBackupUrl.trim()
            require(isHttps(url)) { "LAN backup receiver must use HTTPS." }
            val body = JSONObject()
                .put("schema_version", 1)
                .put("application", "SADHIK JARVIS")
                .put("version", BuildConfig.VERSION_NAME)
                .put("created_at_epoch_ms", System.currentTimeMillis())
                .put("encrypted_memory_blob", prefs.createEncryptedMemoryBackup())
                .put("included_api_keys", false)
                .put("included_raw_voice_transcripts", false)
                .toString().toRequestBody(jsonType)
            val builder = Request.Builder().url(url).post(body)
            prefs.lanBackupToken?.takeIf { it.isNotBlank() }?.let { builder.header("Authorization", "Bearer " + it) }
            val (code, response) = execute(builder.build())
            require(code in 200..299) { "Backup receiver returned HTTP " + code + ": " + response.take(160) }
            "Encrypted JARVIS memory snapshot uploaded successfully."
        }.getOrElse { "LAN backup failed: " + (it.message ?: "unknown error") }
    }

    suspend fun restoreLatestBackup(prefs: Prefs): String = withContext(Dispatchers.IO) {
        runCatching {
            val url = prefs.lanBackupUrl.trimEnd('/') + "/latest"
            require(isHttps(url)) { "LAN backup receiver must use HTTPS." }
            val builder = Request.Builder().url(url).get()
            prefs.lanBackupToken?.takeIf { it.isNotBlank() }?.let { builder.header("Authorization", "Bearer " + it) }
            val (code, body) = execute(builder.build())
            require(code in 200..299) { "Restore receiver returned HTTP " + code + ": " + body.take(160) }
            val blob = JSONObject(body).optString("encrypted_memory_blob")
            require(blob.isNotBlank()) { "Latest backup did not contain an encrypted memory blob." }
            prefs.restoreEncryptedMemoryBackup(blob)
            "JARVIS memory restored. Restart the JARVIS session to reload it."
        }.getOrElse { "LAN restore failed: " + (it.message ?: "unknown error") }
    }

    suspend fun sendGraylogTest(prefs: Prefs): String {
        if (!prefs.remoteLoggingEnabled) return "Enable remote Graylog logging first."
        return runCatching {
            sendGraylogEvent(prefs, "integration.test", 6)
            "Graylog test event sent."
        }.getOrElse { "Graylog test failed: " + (it.message ?: "unknown error") }
    }

    private suspend fun sendGraylogEvent(prefs: Prefs, event: String, level: Int) = withContext(Dispatchers.IO) {
        val endpoint = prefs.graylogGelfUrl.trim()
        require(isHttps(endpoint)) { "Graylog GELF endpoint must use HTTPS." }
        val body = JSONObject()
            .put("version", "1.1")
            .put("host", "sadhik-jarvis-android")
            .put("short_message", event)
            .put("timestamp", System.currentTimeMillis() / 1000.0)
            .put("level", level)
            .put("_app_version", BuildConfig.VERSION_NAME)
            .toString().toRequestBody(jsonType)
        val builder = Request.Builder().url(endpoint).post(body)
        prefs.graylogToken?.takeIf { it.isNotBlank() }?.let { builder.header("Authorization", "Bearer " + it) }
        val (code, response) = execute(builder.build())
        require(code in 200..299) { "Graylog HTTP " + code + ": " + response.take(160) }
    }
}
