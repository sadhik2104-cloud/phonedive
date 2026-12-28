package app.phonedive

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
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

/**
 * Natural multilingual Voice Output Engine:
 * - "off": Quiet text-card mode (like Skydive's silent execution).
 * - "gemini_tts": Studio-quality `gemini-3.8-flash-tts` (Free AI Studio tier, native Arabic + English PCM).
 * - "system": Android TextToSpeech, with support for selecting an installed offline neural engine
 *   such as Sherpa-ONNX Jordanian Arabic (`vits-piper-ar_JO-kareem-medium`).
 */
class TtsEngine(private val context: Context, private val prefs: Prefs) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())
    private var sysTts: TextToSpeech? = null
    private var sysReady = false
    private var activeEnginePkg: String = ""
    private var playJob: Job? = null
    private var activeTrack: AudioTrack? = null

    @Volatile var speaking = false
        private set(value) {
            field = value
            main.post { onSpeakingChanged?.invoke(value) }
        }
    @Volatile var onSpeakingChanged: ((Boolean) -> Unit)? = null
    @Volatile var onAudioLevelChanged: ((Float) -> Unit)? = null
    private var onDone: (() -> Unit)? = null

    init { initSystemTts() }

    fun initSystemTts() {
        val pkg = prefs.ttsEnginePkg.trim()
        if (sysTts != null && pkg == activeEnginePkg) return
        runCatching { sysTts?.shutdown() }
        sysReady = false
        activeEnginePkg = pkg
        val listener = TextToSpeech.OnInitListener { status ->
            sysReady = status == TextToSpeech.SUCCESS
            if (sysReady) sysTts?.setSpeechRate(prefs.voiceSpeed)
        }
        sysTts = if (pkg.isNotEmpty()) TextToSpeech(context, listener, pkg) else TextToSpeech(context, listener)
        sysTts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onAudioAvailable(id: String?, audio: ByteArray?) {
                if (audio != null && audio.size >= 2) {
                    val level = pcmLevel(audio, 0, audio.size)
                    onAudioLevelChanged?.let { callback -> main.post { callback(level) } }
                }
            }
            override fun onDone(id: String?) {
                onAudioLevelChanged?.let { callback -> main.post { callback(0f) } }
                finish()
            }
            @Deprecated("Deprecated in Java") override fun onError(id: String?) { finish() }
            override fun onStop(id: String?, interrupted: Boolean) { finish() }
        })
    }

    fun applyVoiceSettings() {
        main.post { if (sysReady) runCatching { sysTts?.setSpeechRate(prefs.voiceSpeed) } }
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

    /** Lists all installed Android TTS engines (including Sherpa-ONNX offline Jordanian Arabic if installed). */
    fun installedEngines(): List<Pair<String, String>> =
        runCatching { sysTts?.engines?.map { it.name to it.label }.orEmpty() }.getOrDefault(emptyList())

    /** Speaks a brief offline system voice cue (0ms, no network) for safety confirmation prompts. */
    fun speakCue(text: String, after: (() -> Unit)? = null) {
        if (text.isBlank()) {
            after?.invoke()
            return
        }
        main.post {
            stop()
            speaking = true
            onDone = after
            speakSystem(text)
        }
    }

    fun speak(text: String, force: Boolean = false, after: (() -> Unit)? = null) {
        val mode = prefs.ttsMode
        if ((!force && mode == "off") || text.isBlank()) {
            after?.invoke()
            return
        }
        stop()
        speaking = true
        onDone = after
        val useGemini = (mode == "gemini_tts" || (force && prefs.geminiKey != null)) && !prefs.geminiKey.isNullOrBlank()
        if (useGemini) {
            playJob = scope.launch {
                val ok = speakGemini(text)
                if (!ok) main.post { speakSystem(text) } else finish()
            }
        } else {
            main.post { speakSystem(text) }
        }
    }

    fun stop() {
        playJob?.cancel(); playJob = null
        runCatching { activeTrack?.stop(); activeTrack?.release() }; activeTrack = null
        runCatching { sysTts?.stop() }
        speaking = false
        onAudioLevelChanged?.let { callback -> main.post { callback(0f) } }
        onDone = null
    }

    fun release() {
        stop()
        runCatching { sysTts?.shutdown() }; sysTts = null
        scope.cancel()
    }

    private fun finish() {
        main.post {
            if (!speaking) return@post
            speaking = false
            val cb = onDone; onDone = null
            cb?.invoke()
        }
    }

    private fun speakSystem(text: String) {
        initSystemTts()
        val eng = sysTts
        if (eng == null || !sysReady) { finish(); return }
        eng.language = Locale.forLanguageTag(
            VoiceLanguages.ttsLocaleForText(prefs.languageMode, text)
        )
        eng.speak(text, TextToSpeech.QUEUE_FLUSH, null, "u" + System.nanoTime())
    }

    /** Calls `gemini-3.8-flash-tts` over pooled OkHttp and plays raw 24kHz PCM directly on AudioTrack. */
    private fun speakGemini(text: String): Boolean {
        val key = prefs.geminiKey ?: return false
        val model = prefs.geminiTtsModel
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$key"
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject()
                    .put("voiceConfig", JSONObject()
                        .put("prebuiltVoiceConfig", JSONObject().put("voiceName", prefs.geminiVoice)))))
            .toString()

        val req = Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return runCatching {
            Http.cloud.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return false
                val raw = res.body?.string() ?: return false
                val parts = JSONObject(raw).getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts")
                val inline = parts.getJSONObject(0).getJSONObject("inlineData")
                val pcm = Base64.decode(inline.getString("data"), Base64.DEFAULT)
                playPcm24k(pcm)
                true
            }
        }.getOrDefault(false)
    }

    private fun playPcm24k(pcm: ByteArray) {
        // Strip 44-byte WAV header if present.
        val offset = if (pcm.size > 44 && pcm[0] == 'R'.code.toByte() && pcm[1] == 'I'.code.toByte()) 44 else 0
        val len = pcm.size - offset
        if (len <= 0) return
        val rate = 24000
        val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build())
            .setAudioFormat(AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build())
            .setBufferSizeInBytes(maxOf(minBuf, len))
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        activeTrack = track
        try {
            track.write(pcm, offset, len)
            track.play()
            // Follow the actual PCM samples as the speaker plays them, so the avatar reacts to
            // the spoken voice instead of running a decorative animation at a fixed speed.
            var lastLevelAt = 0L
            val totalFrames = len / 2L
            val startedAt = SystemClock.uptimeMillis()
            while (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                val playedFrames = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                val sampleStart = (offset + playedFrames * 2L).toInt().coerceAtMost(pcm.size)
                val now = SystemClock.uptimeMillis()
                if (sampleStart < offset + len && now - lastLevelAt >= 36L) {
                    val sampleCount = minOf(4096, offset + len - sampleStart)
                    val level = pcmLevel(pcm, sampleStart, sampleCount)
                    onAudioLevelChanged?.let { callback -> main.post { callback(level) } }
                    lastLevelAt = now
                }
                if (playedFrames >= totalFrames || now - startedAt > 31_000L) break
                Thread.sleep(24L)
            }
        } finally {
            onAudioLevelChanged?.let { callback -> main.post { callback(0f) } }
            runCatching { if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.stop(); track.release() }
            if (activeTrack === track) activeTrack = null
        }
    }
}
