package app.phonedive

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Natural multilingual Voice Output Engine.
 * Each playback owns a generation token, so callbacks from a stopped utterance cannot finish a
 * newer answer. Long Gemini replies are synthesised and played in bounded, sentence-aware chunks.
 */
class TtsEngine(private val context: Context, private val prefs: Prefs) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())
    private val generation = AtomicLong(0L)
    private val songAccompaniment = SongAccompaniment()
    private var sysTts: TextToSpeech? = null
    @Volatile private var sysReady = false
    private var activeEnginePkg: String = ""
    @Volatile private var playJob: Job? = null
    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var activeSystemUtteranceId: String? = null
    @Volatile private var activeSystemToken: Long = -1L
    private val pendingSystemChunks = java.util.concurrent.ConcurrentLinkedQueue<String>()

    @Volatile var speaking = false
        private set(value) {
            field = value
            main.post { onSpeakingChanged?.invoke(value) }
        }
    @Volatile var onSpeakingChanged: ((Boolean) -> Unit)? = null
    @Volatile var onAudioLevelChanged: ((Float) -> Unit)? = null
    private var onDone: (() -> Unit)? = null

    private data class GeminiSpeechOutcome(
        val completed: Boolean,
        val fallbackText: String? = null,
    )


    fun initSystemTts() {
        val pkg = prefs.ttsEnginePkg.trim()
        if (sysTts != null && pkg == activeEnginePkg) return
        activeSystemUtteranceId = null
        activeSystemToken = -1L
        runCatching { sysTts?.shutdown() }
        sysReady = false
        activeEnginePkg = pkg
        val listener = TextToSpeech.OnInitListener { status ->
            sysReady = status == TextToSpeech.SUCCESS
            if (sysReady) runCatching { sysTts?.setSpeechRate(prefs.voiceSpeed) }
        }
        sysTts = if (pkg.isNotEmpty()) TextToSpeech(context, listener, pkg) else TextToSpeech(context, listener)
        sysTts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}

            override fun onAudioAvailable(id: String?, audio: ByteArray?) {
                if (id == null || id != activeSystemUtteranceId ||
                    activeSystemToken != generation.get() || audio == null || audio.size < 2) return
                val level = pcmLevel(audio, 0, audio.size)
                onAudioLevelChanged?.let { callback -> main.post {
                    if (id == activeSystemUtteranceId && activeSystemToken == generation.get()) callback(level)
                } }
            }

            private fun complete(id: String?, continueQueue: Boolean) {
                if (id == null) return
                main.post {
                    if (id != activeSystemUtteranceId) return@post
                    val token = activeSystemToken
                    if (token != generation.get()) return@post
                    activeSystemUtteranceId = null
                    activeSystemToken = -1L
                    onAudioLevelChanged?.let { callback -> callback(0f) }
                    if (continueQueue && isCurrent(token)) {
                        speakNextSystemChunk(token)
                    } else {
                        pendingSystemChunks.clear()
                        finish(token)
                    }
                }
            }

            override fun onDone(id: String?) = complete(id, continueQueue = true)
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) = complete(id, continueQueue = false)
            override fun onError(id: String?, errorCode: Int) = complete(id, continueQueue = false)
            override fun onStop(id: String?, interrupted: Boolean) = complete(id, continueQueue = false)
        })
    }

    fun applyVoiceSettings() {
        main.post { if (sysReady) runCatching { sysTts?.setSpeechRate(prefs.voiceSpeed) } }
    }

    /** Plays a short real Gemini neural-voice sample without changing the user's TTS mode. */
    fun previewGeminiVoice(voiceName: String, onResult: ((Boolean) -> Unit)? = null): Boolean {
        val key = prefs.geminiKey?.takeIf { it.isNotBlank() } ?: return false
        main.post {
            stop()
            val token = generation.incrementAndGet()
            speaking = true
            onDone = null
            playJob = scope.launch {
                val sample = "வணக்கம்! I'm SADHIK JARVIS. I can speak Tamil and English clearly and naturally."
                val outcome = speakGemini(sample, token, voiceName)
                if (!isCurrent(token)) return@launch
                val ok = outcome.completed && outcome.fallbackText == null
                finish(token)
                onResult?.let { callback -> main.post { callback(ok) } }
            }
        }
        return true
    }

    private fun pcmLevel(data: ByteArray, offset: Int, length: Int): Float {
        var sum = 0.0
        var count = 0
        var i = offset
        val end = (offset + length).coerceAtMost(data.size - 1)
        while (i < end) {
            val sample = ((data[i + 1].toInt() shl 8) or (data[i].toInt() and 0xff)).toShort().toInt()
            sum += sample.toDouble() * sample.toDouble()
            count++
            i += 2
        }
        return if (count == 0) 0f else (kotlin.math.sqrt(sum / count) / 32768.0).toFloat().coerceIn(0f, 1f)
    }

    fun installedEngines(): List<Pair<String, String>> =
        runCatching { sysTts?.engines?.map { it.name to it.label }.orEmpty() }.getOrDefault(emptyList())

    fun speakCue(text: String, after: (() -> Unit)? = null) {
        SongRequestPolicy.extractMarked(text)?.let { lyrics -> speakSong(lyrics, after); return }
        if (text.isBlank()) {
            after?.invoke()
            return
        }
        if (prefs.ttsMode == "elevenlabs_tts") {
            speakElevenLabsOnly(text, after)
            return
        }
        if (prefs.provider == "gemini_live") {
            if (prefs.ttsMode == "off" || prefs.geminiKey.isNullOrBlank()) {
                main.post { after?.invoke() }
            } else {
                speakGeminiOnly(text, after)
            }
            return
        }
        main.post {
            stop()
            val token = generation.incrementAndGet()
            speaking = true
            onDone = after
            speakSystem(text, token)
        }
    }

    /** Gemini Live sessions must never fall back to the phone's offline/system voice. */
    private fun speakGeminiOnly(text: String, after: (() -> Unit)? = null) {
        if (text.isBlank() || prefs.geminiKey.isNullOrBlank()) {
            main.post { after?.invoke() }
            return
        }
        main.post {
            stop()
            val token = generation.incrementAndGet()
            speaking = true
            onDone = after
            playJob = scope.launch {
                val outcome = speakGemini(text, token, prefs.geminiVoice)
                if (!isCurrent(token)) return@launch
                if (!outcome.completed) {
                    L.w(TAG, "Gemini neural speech unavailable; offline voice fallback is disabled for Gemini Live")
                }
                finish(token)
            }
        }
    }

    fun speak(text: String, force: Boolean = false, after: (() -> Unit)? = null) {
        val mode = prefs.ttsMode
        SongRequestPolicy.extractMarked(text)?.let { lyrics ->
            if (force || mode != "off") speakSong(lyrics, after) else after?.invoke()
            return
        }
        if ((!force && mode == "off") || text.isBlank()) {
            after?.invoke()
            return
        }
        if (mode == "elevenlabs_tts") {
            speakElevenLabsOnly(text, after)
            return
        }
        stop()
        val token = generation.incrementAndGet()
        speaking = true
        onDone = after
        val geminiLive = prefs.provider == "gemini_live"
        val useGemini = !prefs.geminiKey.isNullOrBlank() &&
            (geminiLive || mode == "gemini_tts" || force)
        if (useGemini) {
            playJob = scope.launch {
                val outcome = speakGemini(text, token, prefs.geminiVoice)
                if (!isCurrent(token)) return@launch
                val fallback = outcome.fallbackText
                if (fallback != null) {
                    if (geminiLive) {
                        L.w(TAG, "Gemini speech failed; offline Android TTS fallback is disabled for Gemini Live")
                        finish(token)
                    } else {
                        main.post { if (isCurrent(token)) speakSystem(fallback, token) }
                    }
                } else if (outcome.completed) {
                    finish(token)
                }
            }
        } else if (geminiLive) {
            // No Gemini key means no cloud voice; never silently switch to an offline speaker.
            main.post { if (isCurrent(token)) finish(token) }
        } else {
            main.post { if (isCurrent(token)) speakSystem(text, token) }
        }
    }

    fun stop() {
        songAccompaniment.stop()
        // Invalidate first: delayed TTS callbacks and PCM loops must see the stop immediately.
        generation.incrementAndGet()
        activeSystemUtteranceId = null
        activeSystemToken = -1L
        pendingSystemChunks.clear()
        val job = playJob
        playJob = null
        job?.cancel()
        val track = activeTrack
        activeTrack = null
        runCatching { track?.pause(); track?.flush(); track?.stop(); track?.release() }
        runCatching { sysTts?.stop() }
        speaking = false
        onAudioLevelChanged?.let { callback -> main.post { callback(0f) } }
        onDone = null
    }

    fun release() {
        stop()
        runCatching { sysTts?.shutdown() }
        sysTts = null
        scope.cancel()
    }

    private fun isCurrent(token: Long): Boolean = speaking && generation.get() == token

    private fun finish(token: Long) {
        main.post {
            if (!isCurrent(token)) return@post
            songAccompaniment.stop()
            speaking = false
            activeSystemUtteranceId = null
            activeSystemToken = -1L
            pendingSystemChunks.clear()
            val callback = onDone
            onDone = null
            callback?.invoke()
        }
    }

    private fun speakSystem(text: String, token: Long, attempt: Int = 0) {
        if (!isCurrent(token)) return
        initSystemTts()
        val engine = sysTts
        if (engine == null || !sysReady) {
            // Android TTS initialises asynchronously; retry instead of dropping a first answer.
            if (attempt < 30) main.postDelayed({ speakSystem(text, token, attempt + 1) }, 100L)
            else finish(token)
            return
        }

        pendingSystemChunks.clear()
        pendingSystemChunks.addAll(
            SpeechTextChunks.split(text, maxChars = minOf(360, TextToSpeech.getMaxSpeechInputLength()))
        )
        speakNextSystemChunk(token)
    }

    /** Speaks one bounded chunk at a time; only the final callback ends the answer. */
    private fun speakNextSystemChunk(token: Long) {
        if (!isCurrent(token)) return
        val engine = sysTts
        if (engine == null || !sysReady) {
            pendingSystemChunks.clear()
            finish(token)
            return
        }
        val chunk = pendingSystemChunks.poll()
        if (chunk.isNullOrBlank()) {
            finish(token)
            return
        }

        val utteranceId = "u${token}_${System.nanoTime()}"
        activeSystemToken = token
        activeSystemUtteranceId = utteranceId
        val status = runCatching {
            val requested = Locale.forLanguageTag(
                VoiceLanguages.ttsLocaleForText(prefs.languageMode, chunk)
            )
            // Some Android phones do not have the requested Tamil/Arabic voice data installed.
            // Select the requested locale when available; otherwise prefer a supported Indian
            // English voice, then the system default instead of silently dropping speech.
            val candidates = listOf(
                requested,
                Locale.forLanguageTag(requested.language),
                Locale.forLanguageTag("en-IN"),
                Locale.US,
                Locale.getDefault(),
                engine.defaultLanguage ?: Locale.US,
            ).distinct()
            val selected = candidates.firstOrNull { locale ->
                runCatching { engine.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE }
                    .getOrDefault(false)
            } ?: (engine.defaultLanguage ?: Locale.getDefault())
            engine.language = selected
            engine.setSpeechRate(prefs.voiceSpeed)
            engine.speak(chunk, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        }.getOrDefault(TextToSpeech.ERROR)
        if (status == TextToSpeech.ERROR && activeSystemUtteranceId == utteranceId) {
            activeSystemUtteranceId = null
            activeSystemToken = -1L
            pendingSystemChunks.clear()
            finish(token)
        }
    }
    /** Plays a short sample through the selected user-owned ElevenLabs voice. */
    fun previewElevenLabsVoice(onResult: ((Boolean) -> Unit)? = null): Boolean {
        if (prefs.elevenLabsKey.isNullOrBlank() || !validElevenLabsVoiceId(prefs.elevenLabsVoiceId)) return false
        speakElevenLabsOnly(
            "வணக்கம்! I'm your assistant. I can help you naturally in Tamil and English.",
            after = { onResult?.invoke(true) },
        )
        return true
    }

    private fun validElevenLabsVoiceId(id: String): Boolean =
        id.matches(Regex("[A-Za-z0-9_-]{10,80}"))

    private fun speakElevenLabsOnly(text: String, after: (() -> Unit)? = null) {
        val key = prefs.elevenLabsKey?.takeIf { it.isNotBlank() }
        val voiceId = prefs.elevenLabsVoiceId.trim()
        if (key == null || !validElevenLabsVoiceId(voiceId)) {
            // Keep the app audible while credentials / a custom voice are being configured.
            main.post {
                stop()
                val token = generation.incrementAndGet()
                speaking = true
                onDone = after
                speakSystem(text, token)
            }
            return
        }
        main.post {
            stop()
            val token = generation.incrementAndGet()
            speaking = true
            onDone = after
            playJob = scope.launch {
                val outcome = speakElevenLabs(text, token, key, voiceId)
                if (!isCurrent(token)) return@launch
                val fallback = outcome.fallbackText
                if (fallback != null) {
                    L.w(TAG, "ElevenLabs Free TTS unavailable; using local voice fallback")
                    main.post { if (isCurrent(token)) speakSystem(fallback, token) }
                } else if (outcome.completed) {
                    finish(token)
                } else {
                    finish(token)
                }
            }
        }
    }

    private data class ElevenLabsSpeechOutcome(
        val completed: Boolean,
        val fallbackText: String? = null,
    )

    private fun speakElevenLabs(
        text: String,
        token: Long,
        key: String,
        voiceId: String,
    ): ElevenLabsSpeechOutcome {
        val chunks = SpeechTextChunks.split(text, maxChars = 220)
        if (chunks.isEmpty()) return ElevenLabsSpeechOutcome(true)
        for (index in chunks.indices) {
            if (!isCurrent(token)) return ElevenLabsSpeechOutcome(false)
            val pcm = requestElevenLabsPcm(chunks[index], key, voiceId) ?: run {
                if (!isCurrent(token)) return ElevenLabsSpeechOutcome(false)
                return ElevenLabsSpeechOutcome(false, chunks.drop(index).joinToString(" "))
            }
            if (!playPcm24k(pcm, token)) {
                if (!isCurrent(token)) return ElevenLabsSpeechOutcome(false)
                return ElevenLabsSpeechOutcome(false, chunks.drop(index).joinToString(" "))
            }
        }
        return ElevenLabsSpeechOutcome(true)
    }

    /**
     * Strict Free-tier guard: read the account subscription before every chunk and never extend
     * quota, buy credits, or send requests on a paid tier. Free API cannot use Community Library IDs.
     */
    private fun requestElevenLabsPcm(text: String, key: String, voiceId: String): ByteArray? {
        if (!validElevenLabsVoiceId(voiceId)) return null
        return runCatching {
            val usageRequest = Request.Builder()
                .url("https://api.elevenlabs.io/v1/user/subscription")
                .header("xi-api-key", key)
                .get()
                .build()
            val remaining = Http.cloud.newCall(usageRequest).execute().use { response ->
                if (!response.isSuccessful) return null
                val usage = JSONObject(response.body?.string() ?: return null)
                val tier = usage.optString("tier")
                val used = usage.optInt("character_count", -1)
                val limit = usage.optInt("character_limit", -1)
                val requested = text.codePointCount(0, text.length)
                if (!ElevenLabsFreePolicy.canSynthesize(tier, used, limit, requested)) {
                    L.i(TAG, "ElevenLabs request blocked: Free tier or monthly character allowance unavailable")
                    return null
                }
                limit - used
            }
            if (remaining < text.codePointCount(0, text.length)) return null

            val profile = ExpressiveSpeech.profile(
                text = text,
                responseStyle = prefs.responseStyle,
                adaptive = prefs.affectiveAdaptationEnabled,
                voiceSpeed = prefs.voiceSpeed,
            )
            // Keep the same text-conditioned emotional/prosody policy across Gemini and ElevenLabs.
            val stability = when (profile.emotion) {
                "serious and alert" -> 0.62
                "gentle and empathetic" -> 0.52
                "calm, reassuring and warm" -> 0.48
                "positive and warmly confident" -> 0.38
                "curious and attentive" -> 0.42
                else -> 0.45
            }
            val style = when (profile.emotion) {
                "serious and alert" -> 0.22
                "gentle and empathetic" -> 0.38
                "calm, reassuring and warm" -> 0.40
                "positive and warmly confident" -> 0.58
                "curious and attentive" -> 0.48
                else -> 0.35
            }
            val body = JSONObject()
                .put("text", text)
                .put("model_id", prefs.elevenLabsModel)
                .put("voice_settings", JSONObject()
                    .put("stability", stability)
                    .put("similarity_boost", 0.78)
                    .put("style", style)
                    .put("use_speaker_boost", true))
            if (text.any { it.code in 0x0B80..0x0BFF }) body.put("language_code", "ta")
            else if (text.any { it.isLetter() }) body.put("language_code", "en")

            val request = Request.Builder()
                .url("https://api.elevenlabs.io/v1/text-to-speech/$voiceId/stream?output_format=pcm_24000")
                .header("xi-api-key", key)
                .header("Accept", "application/octet-stream")
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            Http.cloud.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    L.w(TAG, "ElevenLabs TTS HTTP ${response.code}; falling back without paid retry")
                    return null
                }
                response.body?.bytes()?.takeIf { it.size >= 2 }
            }
        }.getOrNull()
    }

    private fun speakSong(text: String, after: (() -> Unit)? = null) {
        if (text.isBlank()) { after?.invoke(); return }
        main.post {
            stop()
            val token = generation.incrementAndGet()
            speaking = true
            onDone = after
            songAccompaniment.start(text)
            if (prefs.geminiKey.isNullOrBlank()) {
                L.w(TAG, "No Gemini neural voice key; using local speech over the free local backing track")
                speakSystem(text, token)
                return@post
            }
            playJob = scope.launch {
                val outcome = speakGemini(text, token, prefs.geminiVoice, singing = true)
                if (!isCurrent(token)) return@launch
                val fallback = outcome.fallbackText
                if (fallback != null) {
                    songAccompaniment.stop()
                    main.post { if (isCurrent(token)) speakSystem(fallback, token) }
                } else finish(token)
            }
        }
    }

    private fun speakGemini(
        text: String,
        token: Long,
        voiceName: String,
        singing: Boolean = false,
    ): GeminiSpeechOutcome {
        val key = prefs.geminiKey ?: return GeminiSpeechOutcome(false, text)
        val chunks = SpeechTextChunks.split(text, maxChars = 220)
        if (chunks.isEmpty()) return GeminiSpeechOutcome(true)
        for (index in chunks.indices) {
            if (!isCurrent(token)) return GeminiSpeechOutcome(false)
            val pcm = requestGeminiPcm(chunks[index], key, voiceName, singing) ?: run {
                if (!isCurrent(token)) return GeminiSpeechOutcome(false)
                return GeminiSpeechOutcome(false, chunks.drop(index).joinToString(" "))
            }
            if (!playPcm24k(pcm, token)) {
                if (!isCurrent(token)) return GeminiSpeechOutcome(false)
                return GeminiSpeechOutcome(false, chunks.drop(index).joinToString(" "))
            }
        }
        return GeminiSpeechOutcome(true)
    }

    private fun requestGeminiPcm(
        text: String,
        key: String,
        voiceName: String,
        singing: Boolean = false,
    ): ByteArray? {
        val model = prefs.geminiTtsModel
        val style = ExpressiveSpeech.metadataStyle(
            text = text,
            responseStyle = prefs.responseStyle,
            adaptive = prefs.affectiveAdaptationEnabled,
            voiceSpeed = prefs.voiceSpeed,
            singing = singing,
        )
        val contentPart = JSONObject()
            .put("type", "text")
            .put("text", text)
            .put("annotations", JSONArray().put(
                JSONObject()
                    .put("type", "speech_metadata")
                    .put("style", style)
            ))
        val body = JSONObject()
            .put("model", model)
            .put("input", JSONArray().put(
                JSONObject()
                    .put("type", "user_input")
                    .put("content", JSONArray().put(contentPart))
            ))
            .put("response_format", JSONObject()
                .put("type", "audio")
                .put("mime_type", "audio/l16")
                .put("sample_rate", 24000))
            .put("generation_config", JSONObject().put(
                "speech_config",
                JSONArray().put(JSONObject().put("voice", voiceName))
            ))
            .toString()
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/interactions")
            .header("x-goog-api-key", key)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return runCatching {
            Http.cloud.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val raw = response.body?.string() ?: return null
                extractGeminiAudio(JSONObject(raw))
            }
        }.getOrNull()
    }

    /** Handles the Gemini Interactions API audio block and older generateContent replies. */
    private fun extractGeminiAudio(root: JSONObject): ByteArray? {
        fun decode(obj: JSONObject?): ByteArray? {
            val encoded = obj?.optString("data")?.takeIf { it.isNotBlank() } ?: return null
            return runCatching { Base64.decode(encoded, Base64.DEFAULT) }.getOrNull()
        }

        decode(root.optJSONObject("output_audio"))?.let { return it }

        for (arrayName in listOf("steps", "outputs")) {
            val items = root.optJSONArray(arrayName) ?: continue
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val content = item.optJSONArray("content") ?: continue
                for (j in 0 until content.length()) {
                    val part = content.optJSONObject(j) ?: continue
                    if (part.optString("type") == "audio" || part.has("data")) {
                        decode(part)?.let { return it }
                    }
                }
            }
        }

        val candidates = root.optJSONArray("candidates")
        val parts = candidates?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val inline = parts.optJSONObject(i)?.optJSONObject("inlineData")
                decode(inline)?.let { return it }
            }
        }
        return null
    }

    private fun playPcm24k(pcm: ByteArray, token: Long): Boolean {
        val offset = if (pcm.size > 44 && pcm[0] == 'R'.code.toByte() && pcm[1] == 'I'.code.toByte()) 44 else 0
        val length = pcm.size - offset
        if (length <= 0 || !isCurrent(token)) return false
        val sampleRate = 24000
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer < 0) return false
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build())
                .setAudioFormat(AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build())
                .setBufferSizeInBytes(maxOf(minBuffer, length))
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
        }.getOrNull() ?: return false

        activeTrack = track
        try {
            if (!isCurrent(token) || track.state != AudioTrack.STATE_INITIALIZED) return false
            var written = 0
            while (written < length && isCurrent(token)) {
                val count = track.write(pcm, offset + written, length - written, AudioTrack.WRITE_BLOCKING)
                if (count <= 0) return false
                written += count
            }
            if (!isCurrent(token)) return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                runCatching {
                    track.playbackParams = PlaybackParams()
                        .setSpeed(VoiceSpeedPolicy.normalize(prefs.voiceSpeed))
                        .setPitch(1.0f)
                }.onFailure {
                    L.w(TAG, "PCM playback speed control unavailable: ${it.message}")
                }
            }
            track.play()
            val totalFrames = length / 2L
            val expectedMs = (totalFrames * 1000L / sampleRate).coerceAtLeast(1L)
            val deadline = SystemClock.uptimeMillis() + expectedMs + maxOf(5_000L, expectedMs / 2L)
            var lastLevelAt = 0L
            while (isCurrent(token)) {
                val playedFrames = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                if (playedFrames >= totalFrames) return true
                if (track.playState == AudioTrack.PLAYSTATE_STOPPED) return false
                val now = SystemClock.uptimeMillis()
                if (now > deadline) return false
                val sampleStart = (offset + playedFrames * 2L).toInt().coerceAtMost(pcm.size)
                if (sampleStart < offset + length && now - lastLevelAt >= 36L) {
                    val sampleCount = minOf(4096, offset + length - sampleStart)
                    val level = pcmLevel(pcm, sampleStart, sampleCount)
                    onAudioLevelChanged?.let { callback -> main.post {
                        if (isCurrent(token)) callback(level)
                    } }
                    lastLevelAt = now
                }
                Thread.sleep(20L)
            }
            return false
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return false
        } catch (_: Throwable) {
            return false
        } finally {
            onAudioLevelChanged?.let { callback -> main.post { callback(0f) } }
            if (activeTrack === track) activeTrack = null
            runCatching { if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.stop(); track.release() }
        }
    }

    companion object {
        private const val TAG = "PhoneDiveTts"
    }
}

internal object SpeechTextChunks {
    private val sentenceEnds = setOf('.', '?', '!', '。', '？', '！', '\n')

    fun split(text: String, maxChars: Int = 360): List<String> {
        require(maxChars >= 40) { "maxChars must be at least 40" }
        val source = text.trim()
        if (source.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        var cursor = 0
        while (cursor < source.length) {
            var end = minOf(cursor + maxChars, source.length)
            if (end < source.length) {
                val minimumBreak = cursor + (maxChars * 2 / 3)
                var sentenceBreak = -1
                for (i in end - 1 downTo minimumBreak) {
                    if (source[i] in sentenceEnds) { sentenceBreak = i + 1; break }
                }
                if (sentenceBreak > cursor) end = sentenceBreak
                else {
                    var wordBreak = -1
                    for (i in end - 1 downTo minimumBreak) {
                        if (source[i].isWhitespace()) { wordBreak = i; break }
                    }
                    if (wordBreak > cursor) end = wordBreak
                }
            }
            val part = source.substring(cursor, end).trim()
            if (part.isNotEmpty()) out += part
            cursor = end
            while (cursor < source.length && source[cursor].isWhitespace()) cursor++
        }
        return out
    }
}
