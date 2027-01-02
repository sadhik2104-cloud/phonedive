package app.phonedive

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

/**
 * Encrypted settings & preferences.
 * Preserves the original "phonedive.secrets" Keystore alias and "dsk" key so existing keys stay intact.
 */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("phonedive", Context.MODE_PRIVATE)

    // One-time migration away from ChatGPT-plan-only providers when the user selects the free setup path.
    init {
        // Disable the old always-on Hey Nova recognizer on existing installations.
        if (sp.getString("mic_mode", null) == "wake") sp.edit().putString("mic_mode", "smart").apply()

        if (!sp.getBoolean("free_gemini_provider_migrated", false)) {
            val selectedProvider = sp.getString("provider", null)
            if (selectedProvider == "chatgpt" || selectedProvider == "skydive") {
                sp.edit().putString("provider", "gemini_flash").apply()
            }
            sp.edit().putBoolean("free_gemini_provider_migrated", true).apply()
        }
        // Gemini 4 Live Free Tier: LOW + NON_BLOCKING tool declarations can stall without emitting toolCall.
        // Use MINIMAL for fast, reliable phone-tool execution. Keep a short speech endpoint by default.
        if (!sp.getBoolean("gemini4_live_fast_tools_migrated", false)) {
            val liveModel = sp.getString("gemini_live_model", "gemini-4-live")
            if (liveModel == "gemini-4-live") {
                sp.edit().putString("gemini_live_reasoning", "MINIMAL").apply()
            }
            if (!sp.contains("pause_ms")) sp.edit().putInt("pause_ms", 400).apply()
            sp.edit().putBoolean("gemini4_live_fast_tools_migrated", true).apply()
        }

        // The requested default voice output speed is 1.5x. Apply once to existing installs.
        if (!sp.getBoolean("voice_speed_150_v1955", false)) {
            sp.edit()
                .putInt("voice_speed_percent", 150)
                .putBoolean("voice_speed_150_v1955", true)
                .apply()
        }

        // Tamil-first bilingual recognition and a slightly safer fast endpoint improve Tanglish capture.
        if (!sp.getBoolean("clear_tanglish_speech_v1955", false)) {
            val savedPauseMs = sp.getInt("pause_ms", 350)
            val savedLanguages = sp.getString("languages", null)
            val editor = sp.edit()
            if (!sp.contains("pause_ms") || savedPauseMs == 300 || savedPauseMs == 400) {
                editor.putInt("pause_ms", 350)
            }
            if (savedLanguages == null || savedLanguages == "en-US,ta-IN,ar-JO") {
                editor.putString("languages", "ta-IN,en-US,ar-JO")
            }
            editor.putBoolean("clear_tanglish_speech_v1955", true).apply()
        }

        // Restore spoken answers for this upgrade. Some existing installs retained "off"
        // even though the user had selected a voice-first JARVIS experience.
        if (!sp.getBoolean("spoken_reply_recovery_v1934", false)) {
            sp.edit()
                .putString("tts_mode", "system")
                .putBoolean("speak_replies", true)
                .putBoolean("spoken_reply_recovery_v1934", true)
                .apply()
        }

        // Restore audible replies on upgrade if an older preference left speech disabled.
        if (!sp.getBoolean("voice_output_v1931_migrated", false)) {
            if (sp.getString("tts_mode", "system") == "off") {
                sp.edit()
                    .putString("tts_mode", "system")
                    .putBoolean("speak_replies", true)
                    .apply()
            }
            sp.edit().putBoolean("voice_output_v1931_migrated", true).apply()
        }

        // Prefer hands-free listening only while the user has explicitly started a session.
        // Keep wake-word listening disabled (battery-sensitive) and use Android's speech service
        // as the reliable fallback for Tamil/Tanglish input on OEM devices.
        if (!sp.getBoolean("voice_input_recovery_v1935", false)) {
            sp.edit()
                .putString("mic_mode", "live")
                .putString("stt_engine", "android")
                .putBoolean("voice_input_recovery_v1935", true)
                .apply()
        }

        // Move the user's requested default to Gemini 4 Live, with fast tool execution and spoken progress.
        if (!sp.getBoolean("gemini4_live_migrated", false)) {
            sp.edit()
                .putString("provider", "gemini_live")
                .putString("gemini_live_model", GeminiLiveModels.DEFAULT_MODEL)
                .putString("gemini_live_reasoning", "MINIMAL")
                .putBoolean("quiet_after_actions", false)
                .putBoolean("yolo_mode", false)
                .putString("tts_mode", "system")
                .putBoolean("speak_replies", true)
                .putInt("voice_speed_percent", 120)
                .putBoolean("gemini4_live_migrated", true)
                .apply()
        }

        // v1.9.43: restore the user's voice-first Gemini 4 experience.
        // Older upgrades accidentally selected Gemini 3.8, forced a strict language lock, and could
        // leave Voice typing / Type mode enabled, which bypasses the Gemini Live audio conversation.
        if (!sp.getBoolean("voice_first_live_recovery_v1943", false)) {
            sp.edit()
                .putString("provider", "gemini_live")
                .putString("gemini_live_model", GeminiLiveModels.DEFAULT_MODEL)
                .putString("language_mode", VoiceLanguages.AUTO_CODE)
                .putString("mic_mode", "live")
                .putBoolean("live_dictation_enabled", false)
                .putBoolean("voice_flow_enabled", true)
                .putBoolean("quiet_after_actions", false)
                .putString("tts_mode", "gemini_tts")
                .putBoolean("speak_replies", true)
                .putBoolean("voice_first_live_recovery_v1943", true)
                .apply()
        }

        // v1.9.37: use the selected Gemini neural voice by default when a Gemini key is saved.
        // Android TTS remains the automatic fallback inside TtsEngine if the cloud request fails.
        if (!sp.getBoolean("neural_voice_default_v1937", false)) {
            val preferredTts = if (!geminiKey.isNullOrBlank()) "gemini_tts" else "system"
            sp.edit()
                .putString("tts_mode", preferredTts)
                .putBoolean("speak_replies", true)
                .putBoolean("neural_voice_default_v1937", true)
                .apply()
        }

        // Remove the duplicate 0.3 s speech-end choices and use the requested 0.2 s default.
        if (!sp.getBoolean("fast_pause_020_v1937", false)) {
            sp.edit()
                .putInt("pause_ms", 200)
                .putBoolean("fast_pause_020_v1937", true)
                .apply()
        }

        // v1.9.65: prefer natural conversational speed instead of the old forced 1.5x default.
        if (!sp.getBoolean("natural_voice_speed_v1965", false)) {
            val oldSpeed = sp.getInt("voice_speed_percent", VoiceSpeedPolicy.DEFAULT_PERCENT)
            sp.edit()
                .putInt("voice_speed_percent", if (oldSpeed >= 145) 112 else oldSpeed.coerceIn(85, 150))
                .putBoolean("natural_voice_speed_v1965", true)
                .apply()
        }
    }

    private fun str(name: String, default: String) = sp.getString(name, default) ?: default
    private fun put(name: String, value: String) = sp.edit().putString(name, value).apply()
    private fun bool(name: String, default: Boolean) = sp.getBoolean(name, default)
    private fun put(name: String, value: Boolean) = sp.edit().putBoolean(name, value).apply()
    private fun int(name: String, default: Int) = sp.getInt(name, default)
    private fun put(name: String, value: Int) = sp.edit().putInt(name, value).apply()
    private fun long(name: String, default: Long) = sp.getLong(name, default)
    private fun put(name: String, value: Long) = sp.edit().putLong(name, value).apply()

    // ---- Active AI Provider ----
    // "skydive" | "gemini_live" | "openai_realtime" | "openrouter" | "chatgpt" | "deepseek" | "gemini_flash" | "claude"
    var provider: String
        get() {
            val stored = sp.getString("provider", null) ?: return "gemini_flash"
            val normalized = Assistants.normalizeProviderId(stored)
            if (normalized != stored) sp.edit().putString("provider", normalized).apply()
            return normalized
        }
        set(v) = put("provider", Assistants.normalizeProviderId(v))

    /** Encrypted-at-rest checkpoint used to safely resume an interrupted autonomous task. */
    var autonomousTaskSnapshot: String?
        get() = getSecret("autonomous_task_snapshot")
        set(v) = setSecret("autonomous_task_snapshot", v)

    /** Bounded encrypted audit history for action approvals and execution results. */
    var actionAuditTrail: String?
        get() = getSecret("action_audit_trail")
        set(v) = setSecret("action_audit_trail", v)

    /** Personal memory, app notes and recorded skills are encrypted with Android Keystore. */
    var savedPersonalMemory: String?
        get() = getSecret("personal_memory")
        set(v) = setSecret("personal_memory", v)
    var savedAppNotes: String?
        get() = getSecret("app_notes")
        set(v) = setSecret("app_notes", v)
    var savedSkillMacros: String?
        get() = getSecret("skill_macros")
        set(v) = setSecret("skill_macros", v)
    var savedConversationTurns: String?
        get() = getSecret("conversation_turns")
        set(v) = setSecret("conversation_turns", v)

    /** Export memory into one AES-GCM ciphertext for same-device LAN backup. */
    fun createEncryptedMemoryBackup(): String {
        val payload = JSONObject()
            .put("personal_memory", savedPersonalMemory ?: JSONObject.NULL)
            .put("app_notes", savedAppNotes ?: JSONObject.NULL)
            .put("skill_macros", savedSkillMacros ?: JSONObject.NULL)
            .put("conversation_turns", savedConversationTurns ?: JSONObject.NULL)
            .put("autonomous_task_snapshot", autonomousTaskSnapshot ?: JSONObject.NULL)
            .put("action_audit_trail", actionAuditTrail ?: JSONObject.NULL)
        return encrypt(payload.toString())
    }

    /** Restore only a snapshot encrypted by this phone's Android Keystore key. */
    fun restoreEncryptedMemoryBackup(blob: String) {
        val payload = JSONObject(decrypt(blob))
        fun read(name: String): String? = if (payload.isNull(name)) null else payload.optString(name)
        savedPersonalMemory = read("personal_memory")
        savedAppNotes = read("app_notes")
        savedSkillMacros = read("skill_macros")
        savedConversationTurns = read("conversation_turns")
        autonomousTaskSnapshot = read("autonomous_task_snapshot")
        actionAuditTrail = read("action_audit_trail")
    }

    /** Persist and recall recent conversation history between app sessions. */
    var conversationMemoryEnabled: Boolean
        get() = bool("conversation_memory_enabled", true)
        set(v) = put("conversation_memory_enabled", v)

    /** Automatic backup failover for turn-based providers: "auto" | "off" | provider id. */
    var backupProvider: String
        get() {
            val stored = str("backup_provider", "off")
            if (stored == "freemodel") {
                put("backup_provider", "off")
                return "off"
            }
            return stored
        }
        set(v) = put("backup_provider", if (v == "freemodel") "off" else v)

    // ---- Models per provider ----
    var geminiLiveReasoning: String get() = str("gemini_live_reasoning", "MINIMAL"); set(v) = put("gemini_live_reasoning", v)
    var geminiLiveModel: String
        get() = GeminiLiveModels.normalize(str("gemini_live_model", GeminiLiveModels.DEFAULT_MODEL))
        set(v) = put("gemini_live_model", GeminiLiveModels.normalize(v))
    var openaiRealtimeModel: String
        get() = when (val m = str("openai_realtime_model", "gpt-realtime-2.1")) {
            "", "gpt-realtime" -> "gpt-realtime-2.1"
            "gpt-realtime-mini" -> "gpt-realtime-2.1-mini"
            else -> m
        }
        set(v) = put("openai_realtime_model", v)
    var openaiVoice: String get() = str("openai_voice", "marin"); set(v) = put("openai_voice", v)
    var geminiFlashModel: String
        get() = when (val model = str("gemini_flash_model", "gemini-helium")) {
            "gemini-3.8-flash", "gemini-3.7-flash" -> "gemini-helium"
            else -> model
        }
        set(v) = put("gemini_flash_model", v)
    var geminiTtsModel: String get() = str("gemini_tts_model", "gemini-3.8-flash-tts"); set(v) = put("gemini_tts_model", v)
    var geminiVoice: String get() = str("gemini_voice", "Charon").let { if (it == "Kore") "Charon" else it }; set(v) = put("gemini_voice", v)
    /** Gemini Live: true = no speech after a phone action (speak only for a question). */
    var quietAfterActions: Boolean get() = bool("quiet_after_actions", false); set(v) = put("quiet_after_actions", v)
    /** Microphone for Live mode: "mic" (default — clean full-gain wideband mic, muted while model speaks) | "comm" (VoIP AEC). */
    var liveMicSource: String get() = str("live_mic_source", "mic"); set(v) = put("live_mic_source", v)
    var chatGptModel: String get() = str("chatgpt_model", ChatGptAuth.DEFAULT_MODEL); set(v) = put("chatgpt_model", v)
    /** The model list from the last sign-in or refresh, as JSON (see ChatGptModelInfo). */
    var chatGptModelsJson: String get() = str("chatgpt_models_json", ""); set(v) = put("chatgpt_models_json", v)
    /** The reasoning level that the user chose for one model, or null for the model default. */
    fun chatGptEffort(model: String): String? = sp.getString("chatgpt_effort_$model", null)
    fun setChatGptEffort(model: String, effort: String) = put("chatgpt_effort_$model", effort)
    val chatGptModels: List<ChatGptModelInfo> get() = ChatGptModelInfo.listFromJson(chatGptModelsJson)
    /** The reasoning level to send: the user's choice if supported, else fastest (`none`/`minimal`/`low`) for Skydive-like speed. */
    fun chatGptEffectiveEffort(model: String): String {
        val info = chatGptModels.firstOrNull { it.id == model }
        val allowed = info?.efforts?.ifEmpty { null } ?: ChatGptModelInfo.STANDARD_EFFORTS
        val chosen = chatGptEffort(model)
        if (chosen != null && chosen in allowed) return chosen
        for (fast in listOf("none", "minimal", "low")) {
            if (fast in allowed) return fast
        }
        return when {
            info?.defaultEffort != null && info.defaultEffort in allowed -> info.defaultEffort
            else -> allowed.first()
        }
    }
    var chatGptModelsCache: String get() = str("chatgpt_models_cache", ""); set(v) = put("chatgpt_models_cache", v)
    var deepseekModel: String get() = str("deepseek_model", "deepseek-flash"); set(v) = put("deepseek_model", v)
    var groqModel: String get() = str("groq_model", "openai/gpt-oss-120b"); set(v) = put("groq_model", v.trim().ifBlank { "openai/gpt-oss-120b" })
    var groqModelsJson: String get() = str("groq_models_json", ""); set(v) = put("groq_models_json", v)
    var freeModelModel: String get() = str("freemodel_model", "deepseek-v4.1-flash-1017"); set(v) = put("freemodel_model", v)
    var openrouterModel: String get() = str("openrouter_model", OpenRouterCatalog.DEFAULT_MODEL); set(v) = put("openrouter_model", v)
    var openrouterBackupModel: String get() = str("openrouter_backup_model", ""); set(v) = put("openrouter_backup_model", v)
    var openrouterModelsJson: String get() = str("openrouter_models_json", ""); set(v) = put("openrouter_models_json", v)
    val openrouterModels: List<OpenRouterModelInfo>
        get() = OpenRouterModelInfo.listFromJson(openrouterModelsJson).ifEmpty { OpenRouterCatalog.curated }
    /** Adaptive reasoning mode for turn-based planners (OpenRouter, DeepSeek, Gemini Flash, ChatGPT): "auto" | "off" | "low". */
    /** What a new request does while a task runs: "steer" (change the task) or "queue" (wait for its end). */
    var whileBusy: String get() = str("while_busy", "steer"); set(v) = put("while_busy", v)
    var thinkingMode: String get() = str("thinking_mode", "auto"); set(v) = put("thinking_mode", v)
    var claudeModel: String get() = str("claude_model", "sonnet"); set(v) = put("claude_model", v)
    var claudeEffort: String get() = str("claude_effort", "low"); set(v) = put("claude_effort", v)
    var bridgeUrl: String get() = str("bridge_url", "http://127.0.0.1:8765"); set(v) = put("bridge_url", v)

    // ---- App UI Language ----
    // "en" (English, default) | "ar" (Arabic)
    var appLanguage: String
        get() = Strings.normalize(sp.getString("app_language", null) ?: Strings.deviceDefault())
        set(v) = put("app_language", Strings.normalize(v))

    // ---- Speaking & Voice UX ----
    // "live" (continuous conversation) | "smart" (Tap/Hold PTT + follow-up) | "type"
    var micMode: String
        get() = sp.getString("mic_mode", null) ?: "smart"
        set(v) = put("mic_mode", v)
    /** Routes streaming speech hypotheses into the focused app text field instead of command execution. */
    var dictationModeEnabled: Boolean get() = bool("live_dictation_enabled", false); set(v) = put("live_dictation_enabled", v)
    var followUpSeconds: Int get() = int("follow_up_sec", 20); set(v) = put("follow_up_sec", v.coerceIn(0, 60))
    var volumePtt: Boolean get() = bool("volume_ptt", true); set(v) = put("volume_ptt", v)
    /** Natural spoken style and answer depth are applied to both live and turn-based AI prompts. */
    var responseStyle: String get() = str("response_style", "natural"); set(v) = put("response_style", v)
    var responseLength: String get() = str("response_length", "balanced"); set(v) = put("response_length", v)
    /** Adapts wording to the current text request only; no voice/emotion biometrics are analysed. */
    var affectiveAdaptationEnabled: Boolean get() = bool("affective_adaptation", true); set(v) = put("affective_adaptation", v)
    /** Android TTS speed; live neural provider speech also receives pace instructions. */
    var voiceSpeed: Float
        get() = VoiceSpeedPolicy.normalize(int("voice_speed_percent", VoiceSpeedPolicy.DEFAULT_PERCENT) / 100f)
        set(v) = put("voice_speed_percent", (VoiceSpeedPolicy.normalize(v) * 100f).toInt())
    var voiceFlowEnabled: Boolean get() = bool("voice_flow_enabled", true); set(v) = put("voice_flow_enabled", v)
    var cameraPermissionAsked: Boolean get() = bool("camera_permission_asked", false); set(v) = put("camera_permission_asked", v)
    /** Object-detection confidence threshold for live camera labels and boxes. */
    var cameraConfidenceThreshold: Float
        get() = int("camera_confidence_percent", 55).coerceIn(20, 90) / 100f
        set(v) = put("camera_confidence_percent", (v.coerceIn(0.20f, 0.90f) * 100f).toInt())
    var languages: String get() = str("languages", "ta-IN,en-US,ar-JO"); set(v) = put("languages", v)
    /** Strict spoken/audio-input & reply language mode: "en" (default, "auto" on an Arabic phone), or any preset/custom BCP-47 code. */
    var languageMode: String
        get() = VoiceLanguages.normalize(sp.getString("language_mode", null) ?: "auto")
        set(v) = put("language_mode", VoiceLanguages.normalize(v))
    val language get() = languageList.first()
    val languageList get() = languages.split(',').map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("en-US", "ar-JO") }
    var onDeviceSpeech: Boolean get() = bool("on_device_speech", true); set(v) = put("on_device_speech", v)
    /** Android 13+ hardware AEC pipe for SpeechRecognizer so voice works while videos/TTS play out loud. */
    var nativeAecEnabled: Boolean get() = bool("native_aec_enabled", true); set(v) = put("native_aec_enabled", v)
    /** Speech-to-text: "gemini" (Arabic + English; falls back to Android with no key or no network) | "android". */
    var sttEngine: String get() = str("stt_engine", "gemini"); set(v) = put("stt_engine", v)
    var sttModel: String get() = str("stt_model", "gemini-transcribe-live-1"); set(v) = put("stt_model", v)
    /** Silence that ends an utterance, in milliseconds. Used by the Gemini speech-to-text. */
    var pauseMs: Int get() = int("pause_ms", 200).coerceIn(200, 5000); set(v) = put("pause_ms", v.coerceIn(200, 5000))

    /** Appearance: font family name ("" keeps the default) and spacing factor in percent. */
    var uiFont: String get() = str("ui_font", ""); set(v) = put("ui_font", v)
    var uiAccent: Int get() = int("ui_accent", 0).coerceIn(0, 4); set(v) = put("ui_accent", v)
    var uiSpacing: Int get() = int("ui_spacing", 100).coerceIn(70, 140); set(v) = put("ui_spacing", v.coerceIn(70, 140))

    // ---- Natural Voice Output (TTS) ----
    // "off" (quiet, text card only) | "gemini_tts" (free Gemini neural Arabic+English) | "system" (Android / Sherpa-ONNX engine)
    var ttsMode: String
        get() {
            val stored = str("tts_mode", if (bool("speak_replies", false)) "system" else "off")
            // Gemini Live uses Gemini neural speech; migrate the old phone/offline voice choice.
            return if (provider == "gemini_live" && stored == "system") "gemini_tts" else stored
        }
        set(v) {
            val selected = if (provider == "gemini_live" && v == "system") "gemini_tts" else v
            put("tts_mode", selected)
            put("speak_replies", selected != "off")
        }
    var speakReplies: Boolean get() = ttsMode != "off"; set(v) {
        if (!v) ttsMode = "off" else if (ttsMode == "off") ttsMode = if (geminiKey != null) "gemini_tts" else "system"
    }
    /** Optional explicit Android TTS engine package (e.g. Sherpa-ONNX Jordanian ar_JO-kareem engine). */
    var ttsEnginePkg: String get() = str("tts_engine_pkg", ""); set(v) = put("tts_engine_pkg", v)

    /** ElevenLabs API key is encrypted at rest with the existing Android Keystore AES-GCM vault. */
    var elevenLabsKey: String? get() = getSecret("elevenlabs_api_key"); set(v) = setSecret("elevenlabs_api_key", v)
    /** User-owned Voice Design / custom voice ID. Community Voice Library IDs are blocked on Free API. */
    var elevenLabsVoiceId: String get() = str("elevenlabs_voice_id", "XwasWglmspdWOr0Tjtg8"); set(v) = put("elevenlabs_voice_id", v.trim())
    /** Human-like multilingual output; v3 prioritizes natural expressive delivery. */
    var elevenLabsModel: String get() = str("elevenlabs_model", "eleven_v3"); set(v) = put("elevenlabs_model", if (v in setOf("eleven_v3", "eleven_multilingual_v2", "eleven_flash_v2_5")) v else "eleven_v3")
    /** Explicit RLHF-inspired feedback signals; encrypted with the existing Android Keystore vault. */
    var preferenceFeedbackJson: String? get() = getSecret("preference_feedback"); set(v) = setSecret("preference_feedback", v)

    // ---- Vision & Capabilities ----
    /** auto (smart 960px + SoM when tree is sparse/stuck), always, or never. */
    var screenshots: String get() = str("screenshots_mode", "auto"); set(v) = put("screenshots_mode", v)
    var setOfMarks: Boolean get() = bool("set_of_marks", true); set(v) = put("set_of_marks", v)
    var phoneBrainEnabled: Boolean get() = bool("phone_brain", true); set(v) = put("phone_brain", v)
    var teleportEnabled: Boolean get() = bool("teleport", true); set(v) = put("teleport", v)
    var macroReplayEnabled: Boolean get() = bool("macro_replay", true); set(v) = put("macro_replay", v)
    var fastScreenCapture: Boolean get() = bool("fast_screen_capture", false); set(v) = put("fast_screen_capture", v)
    /** Ends a Skydive session after 2 minutes with no use. */
    var quietAutoEnd: Boolean get() = bool("quiet_auto_end", true); set(v) = put("quiet_auto_end", v)
    /** When true, skip all Yes/No confirmation dialogs and execute user commands directly. */
    var yoloMode: Boolean get() = bool("yolo_mode", false); set(v) = put("yolo_mode", v)

    /** Wall-clock time until which a session auto-resumes after vivo pauses Accessibility in Settings. */
    var resumeUntil: Long get() = long("resume_until", 0L); set(v) = put("resume_until", v)
    var verifiedTapMs: Long get() = sp.getLong("verified_tap_ms", -1L); set(v) = put("verified_tap_ms", v)
    /** The step of the restricted-settings guide: 0 tap the grey switch, 1 allow in App info, 2 turn on the switch. */
    var restrictedStage: Int get() = sp.getInt("restricted_stage", 0); set(v) { sp.edit().putInt("restricted_stage", v).apply() }
    var tapChecked: Boolean get() = bool("tap_checked", false); set(v) = put("tap_checked", v)
    var finishedPractice: Boolean get() = bool("finished_practice", false); set(v) = put("finished_practice", v)
    var screenshotConsent: Boolean get() = bool("screenshot_consent", false); set(v) = put("screenshot_consent", v)
    var dismissedShortcutTip: Boolean get() = bool("dismissed_shortcut_tip", false); set(v) = put("dismissed_shortcut_tip", v)
    var dismissedBatteryTip: Boolean get() = bool("dismissed_battery_tip", false); set(v) = put("dismissed_battery_tip", v)
    var updateCheckedAt: Long get() = long("update_checked_at", 0L); set(v) = put("update_checked_at", v)
    var latestVersion: String get() = str("latest_version", ""); set(v) = put("latest_version", v)
    /** The version that the user chose to install later. */
    var laterVersion: String get() = str("later_version", ""); set(v) = put("later_version", v)
    /** The time when the setup sent the user to the Accessibility settings. 0 = not waiting. */
    var accessSetupAt: Long
        get() = sp.getLong("access_setup_at", 0L)
        set(v) { sp.edit().putLong("access_setup_at", v).apply() }

    // ---- Official ChatGPT Sign-In (SIWC) Registration Metadata ----
    var chatGptHostId: String
        get() = sp.getString("cg_host", null) ?: "urn:uuid:${UUID.randomUUID()}".also { put("cg_host", it) }
        set(v) = put("cg_host", v)
    var chatGptClientId: String? get() = sp.getString("cg_client", null); set(v) = setOrRemove("cg_client", v)
    var chatGptPendingClient: String? get() = sp.getString("cg_pending_client", null); set(v) = setOrRemove("cg_pending_client", v)
    var chatGptSubjectHash: String? get() = sp.getString("cg_subject", null); set(v) = setOrRemove("cg_subject", v)
    var chatGptExpiresAt: Long get() = long("cg_exp", 0L); set(v) = put("cg_exp", v)
    val chatGptSignedIn: Boolean get() = !chatGptAccessToken.isNullOrBlank() && !chatGptClientId.isNullOrBlank()

    // ---- Skydive (ChatGPT Realtime WebRTC) Metadata ----
    var skydiveAccountId: String? get() = sp.getString("sd_acct", null); set(v) = setOrRemove("sd_acct", v)
    var skydiveExpiresAt: Long get() = long("sd_exp", 0L); set(v) = put("sd_exp", v)
    val skydiveSignedIn: Boolean get() = !skydiveAccessToken.isNullOrBlank()

    val hasActiveCredentials: Boolean
        get() = when (provider) {
            "skydive" -> skydiveSignedIn
            "gemini_live", "gemini_flash" -> !geminiKey.isNullOrBlank()
            "openai_realtime" -> !openaiKey.isNullOrBlank()
            "openrouter" -> !openrouterKey.isNullOrBlank()
            "chatgpt" -> chatGptSignedIn
            "deepseek" -> !deepseekKey.isNullOrBlank()
            "groq" -> !groqKey.isNullOrBlank()
            "claude" -> bridgeUrl.isNotBlank()
            else -> true
        }

    fun hasCredentialsFor(providerId: String): Boolean = when (providerId) {
        "skydive" -> skydiveSignedIn
        "gemini_live", "gemini_flash" -> !geminiKey.isNullOrBlank()
        "openai_realtime" -> !openaiKey.isNullOrBlank()
        "openrouter" -> !openrouterKey.isNullOrBlank()
        "chatgpt" -> chatGptSignedIn
        "deepseek" -> !deepseekKey.isNullOrBlank()
        "groq" -> !groqKey.isNullOrBlank()
        "claude" -> bridgeUrl.isNotBlank()
        else -> false
    }

    // ---- Encrypted Secrets (Android Keystore AES-GCM) ----
    /** Personal device gate for the SpatialReal token endpoint; encrypted with Android Keystore. */
    var spatialRealAccessKey: String?
        get() = getSecret("spatialreal_gate")
        set(v) = setSecret("spatialreal_gate", v)

    var deepseekKey: String?
        get() = getSecret("dsk") ?: BuildConfig.SEED_DEEPSEEK_KEY.takeIf { it.isNotBlank() }?.also { setSecret("dsk", it) }
        set(v) = setSecret("dsk", v)

    // Optional third-party credentials, encrypted with Android Keystore AES-GCM.
    var groqKey: String? get() = getSecret("groq_api_key"); set(v) = setSecret("groq_api_key", v)
    var homeAssistantToken: String? get() = getSecret("ha_token"); set(v) = setSecret("ha_token", v)
    var pushbulletToken: String? get() = getSecret("pushbullet_token"); set(v) = setSecret("pushbullet_token", v)
    var pushoverAppToken: String? get() = getSecret("pushover_app"); set(v) = setSecret("pushover_app", v)
    var pushoverUserKey: String? get() = getSecret("pushover_user"); set(v) = setSecret("pushover_user", v)
    var notificationWebhookSecret: String? get() = getSecret("notification_webhook_secret"); set(v) = setSecret("notification_webhook_secret", v)
    var lanBackupToken: String? get() = getSecret("lan_backup_token"); set(v) = setSecret("lan_backup_token", v)
    var graylogToken: String? get() = getSecret("graylog_token"); set(v) = setSecret("graylog_token", v)
    var twilioAccountSid: String? get() = getSecret("twilio_sid"); set(v) = setSecret("twilio_sid", v)
    var twilioAuthToken: String? get() = getSecret("twilio_auth"); set(v) = setSecret("twilio_auth", v)

    var homeAssistantUrl: String get() = str("ha_url", ""); set(v) = put("ha_url", v.trim().trimEnd('/'))
    var notificationWebhookUrl: String get() = str("notification_webhook_url", ""); set(v) = put("notification_webhook_url", v.trim())
    var lanBackupUrl: String get() = str("lan_backup_url", ""); set(v) = put("lan_backup_url", v.trim())
    var graylogGelfUrl: String get() = str("graylog_gelf_url", ""); set(v) = put("graylog_gelf_url", v.trim())
    var twilioFrom: String get() = str("twilio_from", ""); set(v) = put("twilio_from", v.trim())
    var twilioTo: String get() = str("twilio_to", ""); set(v) = put("twilio_to", v.trim())
    var notificationsEnabled: Boolean get() = bool("notifications_enabled", false); set(v) = put("notifications_enabled", v)
    var autoLanBackupEnabled: Boolean get() = bool("auto_lan_backup_enabled", false); set(v) = put("auto_lan_backup_enabled", v)
    var remoteLoggingEnabled: Boolean get() = bool("remote_logging_enabled", false); set(v) = put("remote_logging_enabled", v)
    var localGatewayDns: String get() = str("local_gateway_dns", "1.1.1.1"); set(v) = put("local_gateway_dns", v.trim())
    var localGatewayBlockedDomains: String get() = str("local_gateway_blocklist", ""); set(v) = put("local_gateway_blocklist", v.trim())
    var localNetworkLearningEnabled: Boolean get() = bool("local_gateway_learning_enabled", false); set(v) = put("local_gateway_learning_enabled", v)
    var networkApiHosts: String get() = str("network_api_hosts", ""); set(v) = put("network_api_hosts", v)
    var networkProxyEndpoints: String get() = str("network_proxy_endpoints", ""); set(v) = put("network_proxy_endpoints", v)
    var networkSessionEnabled: Boolean get() = bool("network_session_enabled", false); set(v) = put("network_session_enabled", v)
    var networkApiBearerToken: String? get() = getSecret("network_api_bearer"); set(v) = setSecret("network_api_bearer", v)

    var geminiKey: String?
        get() = getSecret("gmk") ?: BuildConfig.SEED_GEMINI_KEY.takeIf { it.isNotBlank() }?.also { setSecret("gmk", it) }
        set(v) = setSecret("gmk", v)
    var openaiKey: String? get() = getSecret("oak"); set(v) = setSecret("oak", v)
    var openrouterKey: String? get() = getSecret("ork"); set(v) = setSecret("ork", v)
    var freeModelKey: String? get() = getSecret("fmk"); set(v) = setSecret("fmk", v)
    var chatGptAccessToken: String? get() = getSecret("cg_at"); set(v) = setSecret("cg_at", v)
    var chatGptRefreshToken: String? get() = getSecret("cg_rt"); set(v) = setSecret("cg_rt", v)
    var skydiveAccessToken: String? get() = getSecret("sd_at"); set(v) = setSecret("sd_at", v)
    var skydiveRefreshToken: String? get() = getSecret("sd_rt"); set(v) = setSecret("sd_rt", v)

    fun clearChatGptTokens() {
        chatGptAccessToken = null
        chatGptRefreshToken = null
        chatGptExpiresAt = 0L
    }

    fun clearSkydiveTokens() {
        skydiveAccessToken = null
        skydiveRefreshToken = null
        skydiveAccountId = null
        skydiveExpiresAt = 0L
    }

    private fun setOrRemove(name: String, v: String?) {
        if (v.isNullOrBlank()) sp.edit().remove(name).apply() else sp.edit().putString(name, v).apply()
    }

    private fun getSecret(name: String): String? =
        sp.getString(name, null)?.let { runCatching { decrypt(it) }.getOrNull() }

    private fun setSecret(name: String, v: String?) {
        if (v.isNullOrBlank()) sp.edit().remove(name).apply()
        else sp.edit().putString(name, encrypt(v.trim())).apply()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    private fun encrypt(text: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(data: String): String {
        val bytes = Base64.decode(data, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return String(cipher.doFinal(bytes, 12, bytes.size - 12))
    }

    private companion object { const val ALIAS = "phonedive.secrets" }
}
