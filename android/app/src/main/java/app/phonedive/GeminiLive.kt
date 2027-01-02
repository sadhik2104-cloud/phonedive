package app.phonedive

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt

/**
 * Live voice agent on Gemini 4 Live (`BidiGenerateContent`).
 * One model hears the audio, sees the screen, speaks, and calls the phone tools. It can act on the first part
 * of a sentence while the user still speaks.
 *
 * - The server finds the end of speech (automatic activity detection).
 * - The connection opens when the microphone opens, and it closes after [DISCONNECT_IDLE_MS] with no activity.
 *   Each connection counts as one request against the daily limit of the Free Tier.
 * - With [autoSleep] the microphone closes after [sleepAfterMs] with no speech and no model activity.
 * - Screen frames go to the model only while a conversation is active.
 * - A risky action (send, pay, delete, install) waits for a "yes" from the user: a tap or a spoken answer.
 */
class GeminiLiveClient(
    private val svc: AgentService,
    private val apiKey: String,
    private val model: String,
    private val voiceName: String,
    /** true in Smart and Hey Jarvis modes. false in Live mode: the microphone stays open. */
    private val autoSleep: Boolean,
    private val sleepAfterMs: Long,
    private val onState: (AgentState, String?) -> Unit,
    private val onUserTranscript: (String) -> Unit,
    private val onAgentTranscript: (String) -> Unit,
    private val onRms: (Float) -> Unit,
    private val onMicSleep: () -> Unit,
    private val onError: (String) -> Unit,
    /** The shared conversation memory as text. Each new connection puts it in the system instruction. */
    private val conversationContext: () -> String,
    /** A turn has new content. The same turn can arrive more than one time while it grows. */
    private val onTurnRecorded: (ConversationTurn) -> Unit,
    /** Called with a complete side-question spoken while a phone tool is still running. */
    private val onUserTurnEnded: (String) -> Unit = {},
    /** Defer initial microphone capture until the local activation acknowledgement completes. */
    private val startMicOnStart: Boolean = true,
) : LiveSession {
    private val recorder = LiveTurnRecorder()
    private val songAccompaniment = SongAccompaniment()
    @Volatile private var singingTurnActive = false

    private fun activateSongModeIfRequested(text: String) {
        if (!singingTurnActive && SongRequestPolicy.isSingingRequest(text)) {
            singingTurnActive = true
            songAccompaniment.start(text)
            L.i(TAG, "live: original song mode activated with local instrumental backing")
        }
    }

    private fun recordTurn() { recorder.turn(lastObservedTree?.app.orEmpty())?.let(onTurnRecorded) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var ws: WebSocket? = null
    @Volatile private var sockId = 0
    @Volatile private var setupReady = false
    @Volatile private var closed = false
    private val pending = ArrayDeque<String>() // Messages that wait for the connection. Guarded by itself.
    private var connectStartedAt = 0L
    private var failures = 0
    private var resumptionHandle: String? = null
    private var handleAt = 0L
    private var lastPromptTokens = 0

    private var recorderJob: Job? = null
    private var watchdogJob: Job? = null
    private var audioTrack: AudioTrack? = null
    private val playQueue = LinkedBlockingQueue<ByteArray>()
    // One fallback text entry is paired with every zero-length end-of-turn marker.
    private val playbackFallbacks = LinkedBlockingQueue<String>()
    private var playThread: Thread? = null
    @Volatile private var playbackEndsAt = 0L
    @Volatile private var turnHadAudioPlayback = false

    private var trailingFrame: Job? = null
    private var lastFrameAt = 0L
    private var lastFrameFingerprint = 0
    private var screenSeq = 0
    private var lastObservedTree: Observation? = null

    @Volatile override var micStreaming = false
        private set
    @Volatile private var holdOpen = false
    @Volatile private var userSpeaking = false
    @Volatile private var userSpeakingSince = 0L
    @Volatile private var modelBusy = false
    private val tools = AtomicInteger(0)
    private val toolsRunning get() = tools.get()
    @Volatile private var lastActivityAt = 0L
    @Volatile private var lastKeepAliveAt = 0L
    // Per-turn timing markers help isolate speech recognition, model generation and audio output latency.
    @Volatile private var activeSpeechStartedAt = 0L
    @Volatile private var firstInputTranscriptLogged = false
    @Volatile private var firstOutputTextLogged = false
    @Volatile private var firstModelAudioLogged = false
    @Volatile private var firstAudioPlaybackLogged = false

    private val userTurn = StringBuilder()
    private val agentTurn = StringBuilder()
    private var turnEnded = true
    private var userLogged = ""
    // True from a phone action until the next sentence of the user. The app then plays no voice and shows no answer card.
    @Volatile private var actionMode = false
    @Volatile private var locallyHandledCommandTurn = false
    private var freshUtterance = false
    @Volatile private var turnHadAudioOutput = false
    @Volatile private var confirmBox: CompletableDeferred<Boolean>? = null
    @Volatile private var confirmListeningAt = 0L
    private val cancelledToolCallIds = java.util.Collections.synchronizedSet(HashSet<String>())
    @Volatile private var activeToolCallId: String? = null
    @Volatile private var sideQuestionDuringTool = false
    @Volatile private var sideQuestionDelivered = false
    private val sideUtterance = StringBuilder()
    private var sideQuestionEnd: Runnable? = null

    /** Debounces streaming transcription so the separate planner receives one complete utterance. */
    private fun scheduleSideQuestion() {
        if (!sideQuestionDuringTool || toolsRunning == 0 || confirmBox != null || sideQuestionDelivered) return
        sideQuestionEnd?.let(main::removeCallbacks)
        val callback = Runnable {
            sideQuestionEnd = null
            deliverSideQuestionIfNeeded()
        }
        sideQuestionEnd = callback
        main.postDelayed(callback, 850L)
    }

    private fun deliverSideQuestionIfNeeded() {
        if (!sideQuestionDuringTool || confirmBox != null || sideQuestionDelivered) return
        val text = synchronized(sideUtterance) { sideUtterance.toString().trim() }
        if (text.isNotBlank()) {
            sideQuestionDelivered = true
            L.i(TAG, "live: answering a side-question independently while phone action continues")
            onUserTurnEnded(text)
        }
    }

    override fun start() {
        closed = false
        lastActivityAt = SystemClock.uptimeMillis()
        // Pre-connect while the user is getting ready to speak, including Smart mode.
        // Build the PCM output path at the same time so the first model audio packet can play immediately.
        scope.launch { runCatching { initAudioOut() }.onFailure { L.w(TAG, "live: audio output warm-up failed: ${it.message}") } }
        ensureConnected()
        if (!autoSleep && startMicOnStart) setMicActive(true)
    }

    /** Opens or closes the microphone. [hold] keeps it open until [releaseHold] (push-to-talk). */
    override fun setMicActive(active: Boolean, hold: Boolean) {
        if (active && svc.prefs.micMode == "type") return
        holdOpen = active && hold
        if (micStreaming == active) return
        micStreaming = active
        lastActivityAt = SystemClock.uptimeMillis()
        L.i(TAG, "live microphone state=$active (fgsReady=${VoiceService.micFgsReady.value}, permission=${svc.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED})")
        if (active) {
            // Prewarm audio playback in parallel with WebSocket setup and microphone capture.
            scope.launch { runCatching { initAudioOut() }.onFailure { L.w(TAG, "live: audio output warm-up failed: ${it.message}") } }
            svc.wake.stop() // The wake word must release the microphone first.
            svc.voice.stop() // Exactly one input engine owns the microphone at a time.
            userSpeaking = false
            actionMode = false
            stopPlayback()
            ensureConnected()
            startMicLoop()
            onState(AgentState.LISTENING, null)
            pushScreenIfChanged(force = true)
        } else {
            recorderJob?.cancel()
            recorderJob = null
            send("{\"realtimeInput\":{\"audioStreamEnd\":true}}")
            if (!modelBusy && toolsRunning == 0) onState(AgentState.IDLE, null)
        }
    }

    /** Push-to-talk released. The microphone stays open for a follow-up, then sleeps by itself. */
    override fun releaseHold() {
        holdOpen = false
        lastActivityAt = SystemClock.uptimeMillis()
    }

    /** Sends a typed message into the live session. */
    private val intentRevision = java.util.concurrent.atomic.AtomicLong()

    override fun sendText(text: String) {
        intentRevision.incrementAndGet()
        recorder.begin()
        recorder.heard(text)
        turnHadAudioOutput = false
        stopPlayback()
        activateSongModeIfRequested(text)
        ensureConnected()
        lastActivityAt = SystemClock.uptimeMillis()
        modelBusy = true
        actionMode = false
        pushScreenIfChanged(force = true)
        send(JSONObject().put("clientContent", JSONObject()
            .put("turns", JSONArray().put(JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .put("turnComplete", true)).toString())
        onState(AgentState.THINKING, null)
    }

    override fun confirmTapped(yes: Boolean) { confirmBox?.complete(yes) }

    /** Sends a screen frame when the screen changed. Only while a conversation is active (maximum 1 frame a second). */
    override fun pushScreenIfChanged(force: Boolean) {
        if (!setupReady || closed) return
        if (!force && ((!micStreaming && !modelBusy) || toolsRunning != 0)) return
        val now = SystemClock.uptimeMillis()
        val remaining = 1100L - (now - lastFrameAt)
        if (!force && remaining > 0) {
            if (trailingFrame?.isActive != true) {
                trailingFrame = scope.launch(Dispatchers.Main) {
                    delay(remaining)
                    trailingFrame = null
                    pushScreenIfChanged(false)
                }
            }
            return
        }
        lastFrameAt = now
        // The capture hides the overlay for a moment, so it must run on the main thread.
        scope.launch(Dispatchers.Main) { pushScreenNow(force) }
    }

    /**
     * Captures and sends one frame, and returns after the send. A tool result must come after the
     * frame of the new screen: when the frame came later, the model read the old screen and retried.
     * 768 px at quality 75 gave the best tap accuracy in the iPhone vision test.
     */
    private suspend fun pushScreenNow(force: Boolean, snapshot: Observation? = null): Int = withContext(Dispatchers.Main) {
        if (!setupReady || closed) return@withContext 0
        val sourceSocket = sockId
        val obs = snapshot ?: svc.screen.tree()
        if (!force && obs.fingerprint == lastFrameFingerprint) return@withContext 0
        lastFrameAt = SystemClock.uptimeMillis()
        val b64 = svc.screen.captureClean(maxDim = 768, quality = 75, somFor = if (svc.prefs.setOfMarks && snapshot != null) obs else null)
        if (b64 == null) L.w(TAG, "live: screenshot capture returned no frame; accessibility tree remains available")
        if (b64 != null && !closed && sourceSocket == sockId && svc.windowSerial == obs.windowSerial && (force || toolsRunning == 0)) {
            lastFrameFingerprint = obs.fingerprint
            send("{\"realtimeInput\":{\"video\":{\"mimeType\":\"image/jpeg\",\"data\":\"$b64\"}}}")
            b64.length * 3 / 4
        } else 0
    }

    override fun suppressCurrentTurnForLocalCommand() {
        locallyHandledCommandTurn = true
        actionMode = true
        stopPlayback()
    }

    override fun stopPlayback() {
        singingTurnActive = false
        songAccompaniment.stop()
        MainActivity.interruptSpatialRealAvatar()
        playQueue.clear()
        playbackFallbacks.clear()
        turnHadAudioPlayback = false
        playbackEndsAt = 0L
        setOutputSpeaking(false)
        runCatching {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.play()
        }
    }

    override fun close() {
        singingTurnActive = false
        songAccompaniment.stop()
        closed = true
        micStreaming = false
        confirmBox?.complete(false)
        recorderJob?.cancel()
        watchdogJob?.cancel()
        disconnect()
        MainActivity.interruptSpatialRealAvatar()
        setOutputSpeaking(false)
        playThread?.interrupt()
        playThread = null
        runCatching { audioTrack?.stop(); audioTrack?.release() }
        audioTrack = null
        scope.cancel()
    }

    // ---- Connection ----

    private fun send(json: String) {
        synchronized(pending) {
            if (setupReady) ws?.send(json)
            else {
                pending.addLast(json)
                while (pending.size > MAX_PENDING) pending.removeFirst()
            }
        }
    }

    private fun ensureConnected() {
        if (ws == null && !closed) connect()
        if (watchdogJob?.isActive != true) startWatchdog()
    }

    private fun connect() {
        if (closed) return
        val id = ++sockId
        setupReady = false
        connectStartedAt = SystemClock.uptimeMillis()
        val url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta." +
            "GenerativeService.BidiGenerateContent?key=$apiKey"
        L.i(TAG, "live: connecting ($model)")
        ws = Http.cloud.newWebSocket(Request.Builder().url(url).build(), Listener(id))
    }

    private fun disconnect() {
        trailingFrame?.cancel()
        trailingFrame = null
        lastFrameFingerprint = 0
        sockId++ // Events of the old socket are ignored from now.
        setupReady = false
        userSpeaking = false
        modelBusy = false
        lastObservedTree = null
        quietAudio.reset()
        cancelledToolCallIds.clear()
        activeToolCallId = null
        synchronized(pending) { pending.clear() }
        runCatching { ws?.close(1000, "idle") }
        ws = null
    }

    private fun startWatchdog() {
        watchdogJob = scope.launch {
            while (isActive && !closed) {
                delay(400)
                val now = SystemClock.uptimeMillis()

                // Fail fast if the WebSocket opens but the server never completes Live setup.
                // Without this guard the mic could stay open forever while the blue flow stays idle.
                if (!setupReady && ws != null && now - connectStartedAt > SETUP_TIMEOUT_MS && micStreaming) {
                    val detail = "No setupComplete response from Gemini Live within ${SETUP_TIMEOUT_MS / 1000} seconds."
                    L.w(TAG, "live: setup handshake timed out ($model)")
                    resumptionHandle = null
                    disconnect()
                    main.post {
                        if (closed) return@post
                        micStreaming = false
                        recorderJob?.cancel()
                        recorderJob = null
                        onState(AgentState.IDLE, null)
                        onError("Gemini Live connection timed out. Check internet, API key access, and selected model.")
                    }
                    continue
                }

                // A lost "end of activity" message must not keep the microphone open for all time.
                if (userSpeaking && now - userSpeakingSince > 60_000) userSpeaking = false
                val idleFor = now - maxOf(lastActivityAt, playbackEndsAt)
                if (modelBusy && toolsRunning == 0 && confirmBox == null && idleFor > 20_000) {
                    L.w(TAG, "live: no answer for ${idleFor} ms, back to ready")
                    modelBusy = false
                    main.post {
                        if (!closed) onState(if (micStreaming) AgentState.LISTENING else AgentState.IDLE, null)
                    }
                }
                val quiet = !userSpeaking && !modelBusy && toolsRunning == 0 && confirmBox == null
                if (micStreaming && autoSleep && !holdOpen && quiet && idleFor > sleepAfterMs) {
                    L.i(TAG, "live: microphone sleeps after ${idleFor} ms with no activity")
                    main.post {
                        if (closed || !micStreaming) return@post
                        setMicActive(false)
                        onMicSleep()
                    }
                }
                if (!micStreaming && ws != null && setupReady && quiet) {
                    if (idleFor > DISCONNECT_IDLE_MS) {
                        L.i(TAG, "live: disconnecting after ${idleFor} ms idle")
                        disconnect()
                    } else if (now - lastKeepAliveAt >= 50_000) {
                        lastKeepAliveAt = now
                        send("{\"realtimeInput\":{\"audio\":{\"mimeType\":\"audio/pcm;rate=16000\",\"data\":\"$SILENT_FRAME_PCM\"}}}")
                    }
                }
            }
        }
    }

    private val reasoning = LiveReasoning.level(model, svc.prefs.geminiLiveReasoning)
    private val quietAudio = java.io.ByteArrayOutputStream()

    private fun buildSetupFrame(): String {
        // Run phone tools synchronously: a tool call must finish before Gemini continues the user turn.
        // Gemini 4 Live Free Tier can stall with LOW + NON_BLOCKING and emit no toolCall at all.
        val behavior = if (model == "gemini-4-live") "BLOCKING"
            else if (reasoning == "MINIMAL") "BLOCKING" else "NON_BLOCKING"
        val sys = LivePrompt.systemInstruction(
            ModelPromptProfile.GEMINI_LIVE, svc.prefs.quietAfterActions, svc.prefs.languageMode, svc.prefs.yoloMode,
            svc.prefs.responseStyle, svc.prefs.responseLength, (svc.prefs.voiceSpeed * 100f).toInt()
        ) +
            conversationContext().let { if (it.isEmpty()) "" else "\n\n$it" }

        val tools = JSONArray().put(JSONObject().put("functionDeclarations", JSONArray()
            .put(JSONObject()
                .put("name", "read_screen")
                .put("description", LivePrompt.READ_SCREEN_DESC)
                .put("behavior", behavior)
                .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject())))
            .put(JSONObject()
                .put("name", "list_apps")
                .put("description", LivePrompt.LIST_APPS_DESC)
                .put("behavior", behavior)
                .put("parameters", JSONObject()
                    .put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("query", JSONObject().put("type", "STRING").put("description", "Optional app name or localized/phonetic alias to search.")))))
            .put(JSONObject()
                .put("name", "device_info")
                .put("description", LivePrompt.DEVICE_INFO_DESC)
                .put("behavior", behavior)
                .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject())))
            .put(JSONObject()
                .put("name", "scan_qr")
                .put("description", ModelPrompts.QR_SCAN_DESC)
                .put("behavior", behavior)
                .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject())))
            .put(JSONObject()
                .put("name", "run_commands")
                .put("description", LivePrompt.RUN_COMMANDS_DESC)
                .put("behavior", behavior)
                .put("parameters", JSONObject()
                    .put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("commands", JSONObject().put("type", "STRING").put("description", "Newline-separated PhoneDive commands.")))
                    .put("required", JSONArray().put("commands"))))
            .put(JSONObject()
                .put("name", "phone_brain")
                .put("description", LivePrompt.PHONE_BRAIN_DESC)
                .put("behavior", behavior)
                .put("parameters", JSONObject()
                    .put("type", "OBJECT")
                    .put("properties", JSONObject()
                        .put("source", JSONObject().put("type", "STRING").put("description", "notifications | otp | clipboard")))
                    .put("required", JSONArray().put("source"))))
        ))

        val silenceMs = svc.prefs.pauseMs.coerceIn(200, 1200)
        val vad = JSONObject()
            .put("disabled", false)
            .put("endOfSpeechSensitivity", "END_SENSITIVITY_HIGH")
            .put("prefixPaddingMs", 300)
            .put("silenceDurationMs", silenceMs)

        val handle = resumptionHandle?.takeIf { SystemClock.uptimeMillis() - handleAt < HANDLE_MAX_AGE_MS }
        val setup = JSONObject()
            .put("model", "models/$model")
            // Gemini 4 Live runs in its native low-latency mode. The Live API does not
            // accept the generic thinkingConfig used by text-generation models.
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject()
                    .put("voiceConfig", JSONObject()
                        .put("prebuiltVoiceConfig", JSONObject().put("voiceName", voiceName)))))
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sys))))
            .put("tools", tools)
            .put("realtimeInputConfig", JSONObject()
                .put("automaticActivityDetection", vad)
                .put("activityHandling", "START_OF_ACTIVITY_INTERRUPTS"))
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
            .put("contextWindowCompression", JSONObject()
                .put("triggerTokens", LiveContextLimit.TRIGGER_TOKENS.toString())
                .put("slidingWindow", JSONObject().put("targetTokens", LiveContextLimit.TARGET_TOKENS.toString())))
            .put("sessionResumption", JSONObject().apply { handle?.let { put("handle", it) } })

        return JSONObject().put("setup", setup).toString()
    }

    private inner class Listener(private val id: Int) : WebSocketListener() {
        private var sawGoAway = false

        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (id != sockId) return
            webSocket.send(buildSetupFrame())
        }

        // The Live API sends its JSON messages as binary frames.
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onJson(webSocket, bytes.utf8())
        override fun onMessage(webSocket: WebSocket, text: String) = onJson(webSocket, text)

        private fun onJson(webSocket: WebSocket, raw: String) {
            if (id != sockId) return
            val msg = runCatching { JSONObject(raw) }.getOrNull() ?: return
            val now = SystemClock.uptimeMillis()

            // The Live API reports rejected setup frames as JSON error envelopes. Previously these
            // were ignored, leaving the app looking active while no session or audio could start.
            val apiError = msg.optJSONObject("error") ?: msg.optJSONObject("setupError")
            if (apiError != null) {
                val code = apiError.optInt("code", 0)
                val status = apiError.optString("status").takeIf { it.isNotBlank() }
                val message = apiError.optString("message").ifBlank { "The Live API rejected the session setup." }
                val detail = buildString {
                    if (code > 0) append("HTTP ").append(code).append(": ")
                    if (status != null) append(status).append(" — ")
                    append(message.take(240))
                }
                L.w(TAG, "live: server rejected setup: $detail")
                resumptionHandle = null
                disconnect()
                main.post {
                    if (closed) return@post
                    micStreaming = false
                    recorderJob?.cancel()
                    recorderJob = null
                    onState(AgentState.IDLE, null)
                    onError("Gemini Live setup failed: $detail")
                }
                return
            }

            if (msg.has("setupComplete")) {
                failures = 0
                lastKeepAliveAt = now
                L.i(TAG, "live: connected in ${now - connectStartedAt} ms ($model)")
                initAudioOut()
                synchronized(pending) {
                    setupReady = true
                    for (m in pending) webSocket.send(m)
                    pending.clear()
                }
                // A preconnected but idle Smart session does not need a screenshot yet.
                // Send one fresh frame when the user opens the mic or submits a typed request.
                if (micStreaming || modelBusy) pushScreenIfChanged(force = true)
                return
            }
            msg.optJSONObject("usageMetadata")?.optInt("promptTokenCount")?.takeIf { it > 0 }?.let { lastPromptTokens = it }
            msg.optJSONObject("sessionResumptionUpdate")?.let { upd ->
                val h = upd.optString("newHandle")
                if (h.isNotBlank() && upd.optBoolean("resumable", true)) { resumptionHandle = h; handleAt = now }
            }
            if (msg.has("goAway")) {
                L.i(TAG, "live: server asked to reconnect (goAway)")
                sawGoAway = true
                val active = micStreaming || modelBusy || toolsRunning > 0
                disconnect()
                if (active) scope.launch { delay(200); if (!closed && ws == null) connect() }
                return
            }
            msg.optJSONObject("voiceActivity")?.optString("type")?.let { type ->
                lastActivityAt = now
                if (type == "ACTIVITY_START") {
                    userSpeaking = true
                    userSpeakingSince = now
                    activeSpeechStartedAt = now
                    firstInputTranscriptLogged = false
                    firstOutputTextLogged = false
                    firstModelAudioLogged = false
                    firstAudioPlaybackLogged = false
                    // An answer to the confirm card is not a new request.
                    freshUtterance = confirmBox == null
                    if (toolsRunning > 0 && confirmBox == null) {
                        sideQuestionDuringTool = true
                        sideQuestionDelivered = false
                        synchronized(sideUtterance) { sideUtterance.setLength(0) }
                    }
                    // A spoken answer counts only when the user starts to speak after the question is on the screen.
                    if (confirmBox != null && confirmListeningAt > 0L && now >= confirmListeningAt) {
                        userTurn.setLength(0)
                        turnEnded = false
                        recorder.begin(isConfirmAnswer = true)
                    }
                } else if (type == "ACTIVITY_END") {
                    userSpeaking = false
                    scheduleSideQuestion()
                }
            }
            msg.optJSONObject("toolCallCancellation")?.let { cancel ->
                val arr = cancel.optJSONArray("ids") ?: cancel.optJSONArray("functionIds")
                if (arr != null && arr.length() > 0) {
                    val ids = ArrayList<String>(arr.length())
                    for (i in 0 until arr.length()) {
                        val cid = arr.optString(i)
                        if (cid.isNotBlank()) {
                            ids += cid
                            if (sideQuestionDuringTool && toolsRunning > 0) {
                                L.i(TAG, "live: preserving active phone tool after user side-question ($cid)")
                            } else {
                                cancelledToolCallIds.add(cid)
                            }
                        }
                    }
                    if (cancelledToolCallIds.size > 200) {
                        synchronized(cancelledToolCallIds) {
                            cancelledToolCallIds.clear()
                            cancelledToolCallIds.addAll(ids)
                        }
                    }
                    L.i(TAG, "live: server cancelled tool calls: ${ids.joinToString(", ")}")
                    if (activeToolCallId != null && activeToolCallId in cancelledToolCallIds) {
                        confirmBox?.complete(false)
                    }
                }
            }
            msg.optJSONObject("toolCall")?.let { tc ->
                modelBusy = true
                lastActivityAt = now
                if (svc.prefs.quietAfterActions && isPhoneAction(tc) && !actionMode) {
                    // The rule of the app: an action gets no spoken reply. The model does not obey this rule by itself.
                    actionMode = true
                    stopPlayback()
                    svc.overlay.hideAnswer()
                }
                freshUtterance = false
                handleToolCalls(tc)
            }
            val sc = msg.optJSONObject("serverContent") ?: return
            if (sc.optBoolean("interrupted", false)) {
                quietAudio.reset()
                stopPlayback()
                if (confirmBox == null && toolsRunning == 0) {
                    intentRevision.incrementAndGet()
                    agentTurn.setLength(0)
                } else if (toolsRunning > 0) {
                    // A user side-question must not cancel the phone action already in progress.
                    L.i(TAG, "live: keeping phone tool execution active after spoken interruption")
                }
            }
            sc.optJSONObject("inputTranscription")?.optStringOrNull("text")?.takeIf { it.isNotEmpty() }?.let { piece ->
                lastActivityAt = now
                if (activeSpeechStartedAt == 0L) activeSpeechStartedAt = now
                if (!firstInputTranscriptLogged) {
                    firstInputTranscriptLogged = true
                    L.i(TAG, "live: first input transcript after ${now - activeSpeechStartedAt} ms")
                }
                if (freshUtterance) {
                    freshUtterance = false
                    turnHadAudioOutput = false
                    turnHadAudioPlayback = false
                    if (toolsRunning == 0) {
                        actionMode = false
                        locallyHandledCommandTurn = false
                        quietAudio.reset()
                    }
                }
                if (sideQuestionDuringTool && confirmBox == null) {
                    synchronized(sideUtterance) { sideUtterance.append(piece) }
                    scheduleSideQuestion()
                }
                if (turnEnded) {
                    userTurn.setLength(0)
                    turnEnded = false
                    recorder.begin(isConfirmAnswer = confirmBox != null)
                }
                userTurn.append(piece)
                val text = userTurn.toString().trim()
                if (text.isNotEmpty()) {
                    val box = confirmBox
                    // A confirmation answer belongs to the pending authorization only; do not
                    // feed "yes" or "no" back to the model as a fresh command.
                    if (box == null) {
                        activateSongModeIfRequested(text)
                        onUserTranscript(text)
                    }
                    recorder.heard(text)
                    // The mic is reopened only after the prompt ends. Do not depend on a
                    // separate ACTIVITY_START packet: some Live sessions deliver transcription
                    // without that event, which previously left the authorization waiting forever.
                    if (box != null && confirmListeningAt > 0L && now >= confirmListeningAt) {
                        spokenAnswer(text)?.let { box.complete(it) }
                    }
                }
            }
            sc.optJSONObject("outputTranscription")?.optStringOrNull("text")?.takeIf { it.isNotEmpty() }?.let { piece ->
                if (!firstOutputTextLogged) {
                    firstOutputTextLogged = true
                    val elapsed = if (activeSpeechStartedAt > 0L) now - activeSpeechStartedAt else -1L
                    L.i(TAG, "live: first reply text after ${elapsed} ms")
                }
                agentTurn.append(piece)
                val text = agentTurn.toString().trim()
                if (text.isNotEmpty() && !actionMode) onAgentTranscript(text)
            }
            val parts = sc.optJSONObject("modelTurn")?.optJSONArray("parts")
            if (parts != null) {
                modelBusy = true
                lastActivityAt = now
                for (i in 0 until parts.length()) {
                    val inline = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
                    if (inline.optString("mimeType").startsWith("audio/pcm")) {
                        if (!firstModelAudioLogged) {
                            firstModelAudioLogged = true
                            val elapsed = if (activeSpeechStartedAt > 0L) now - activeSpeechStartedAt else -1L
                            L.i(TAG, "live: first reply audio packet after ${elapsed} ms")
                        }
                        val pcm = Base64.decode(inline.getString("data"), Base64.DEFAULT)
                        // A non-empty PCM packet can still be digital silence; only count audible energy.
                        if (pcm.isNotEmpty() && audioOutputLevel(pcm) > 0.005f) turnHadAudioOutput = true
                        if (!actionMode) playPcm(pcm)
                        else if (quietAudio.size() + pcm.size <= 480_000) quietAudio.write(pcm)
                    }
                }
            }
            val status = sc.optString("interactionStatus")
            val utteranceEnded = sc.optBoolean("turnComplete", false)
            if (status == "IN_PROGRESS") { modelBusy = true; lastActivityAt = now }
            val finished = LiveReasoning.finished(reasoning, status, utteranceEnded)
            if (utteranceEnded || finished) {
                lastActivityAt = now
                val heard = userTurn.toString().trim()
                if (heard.isNotEmpty() && heard != userLogged) {
                    userLogged = heard
                    L.i(TAG, "live: user said: \"${heard.take(300)}\"")
                }
                val said = agentTurn.toString().trim()
                var localFallbackText = ""
                if (said.isNotEmpty()) {
                    val question = actionMode && LiveQuestionDetector.isClarifyingQuestion(said)
                    if (!actionMode || question) localFallbackText = said
                    val how = if (!actionMode) "spoken" else if (question) "clarification" else "muted after an action"
                    L.i(TAG, "live: model said ($how): \"${said.take(300)}\"")
                    if (question) {
                        onAgentTranscript(said)
                        if (quietAudio.size() > 0) playPcm(quietAudio.toByteArray())
                    }
                    // Fallback is decided after queued PCM reaches AudioTrack. Receiving an
                    // audio packet alone does not prove that Android actually played it.
                    if (!actionMode || question) recorder.answered(said)
                }
                quietAudio.reset()
                agentTurn.setLength(0)
                if (!finished) return
                // Keep this marker behind all PCM frames. The playback thread will speak the
                // transcript locally only if no frame from this turn was successfully written.
                playbackFallbacks.offer(localFallbackText)
                playQueue.offer(ByteArray(0))
                modelBusy = false
                turnEnded = true
                recordTurn()
                if (lastPromptTokens > 0) L.i(TAG, "live: input tokens of this turn: $lastPromptTokens")
                if (toolsRunning == 0 && confirmBox == null) {
                    onState(if (micStreaming) AgentState.LISTENING else AgentState.IDLE, null)
                }
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            dropped("${t.javaClass.simpleName} ${t.message ?: "HTTP ${response?.code}"}")
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (code != 1000 || reason.isNotBlank()) dropped("$code ${reason.take(180)}".trim()) else dropped("")
        }

        private fun dropped(detail: String) {
            if (id != sockId || closed || sawGoAway) return
            val active = micStreaming || modelBusy || toolsRunning > 0
            // The server refused the setup. The resume handle can be too old, so the next try starts a new session.
            // The system instruction still holds the conversation memory.
            if (!setupReady) resumptionHandle = null
            disconnect()
            if (detail.isEmpty() && !active) return
            L.w(TAG, "live: connection dropped: ${detail.ifEmpty { "closed by the server" }} (active=$active)")
            if (!active) return
            failures++
            if (failures <= MAX_RETRIES && !detail.contains("quota", true) && !detail.contains("credits", true) &&
                !detail.contains("API key", true) && !detail.contains("not found", true)) {
                scope.launch { delay(600L * failures); if (!closed && ws == null) connect() }
            } else {
                failures = 0
                resumptionHandle = null
                main.post {
                    if (closed) return@post
                    if (micStreaming) { setMicActive(false); onMicSleep() }
                    onError("Gemini Live: ${detail.ifEmpty { "connection closed" }}")
                }
            }
        }
    }

    // ---- Tools ----

    private fun isPhoneAction(tc: JSONObject): Boolean {
        val calls = tc.optJSONArray("functionCalls") ?: return false
        for (i in 0 until calls.length()) {
            val c = calls.getJSONObject(i)
            if (c.optString("name") != "run_commands") continue
            val lines = c.optJSONObject("args")?.optString("commands").orEmpty().let(Grammar::splitCommands)
            if (lines.any { line -> Grammar.parse(line)?.let { it.verb !in MARK_VERBS } == true }) return true
        }
        return false
    }

    private val toolLock = Mutex()

    private fun handleToolCalls(tc: JSONObject) {
        val calls = tc.optJSONArray("functionCalls") ?: return
        val sock = sockId
        val revision = intentRevision.get()
        tools.incrementAndGet()
        scope.launch(Dispatchers.Main) {
            // One tool call at a time: two calls that ran together sent colliding gestures.
            try { toolLock.lock() } catch (e: kotlinx.coroutines.CancellationException) { tools.decrementAndGet(); throw e }
            try {
                if (revision != intentRevision.get() || sock != sockId || closed) return@launch
                val responses = JSONArray()
                for (i in 0 until calls.length()) {
                    if (revision != intentRevision.get() || sock != sockId || closed) break
                    val c = calls.getJSONObject(i)
                    val id = c.optString("id")
                    val name = c.optString("name")
                    val args = c.optJSONObject("args") ?: JSONObject()
                    if (id.isNotBlank() && id in cancelledToolCallIds) {
                        L.i(TAG, "live: skipping cancelled tool call $name ($id)")
                        continue
                    }
                    activeToolCallId = id
                    val resultText = try {
                        L.i(TAG, "live: tool call: $name($args)")
                        onState(AgentState.ACTING, name)
                        when (name) {
                            "read_screen" -> {
                                val obs = svc.screen.tree(forceFresh = true)
                                val imageBytes = pushScreenNow(force = true, snapshot = obs)
                                val sid = stampScreen(obs)
                                val visualStatus = if (imageBytes > 0) {
                                    "A fresh screenshot was attached."
                                } else {
                                    "Screenshot unavailable; use the fresh accessibility element table below. Do not claim the whole phone is inaccessible when this table contains controls."
                                }
                                "[Screen #$sid] App: ${obs.app} (${obs.pkg}), keyboard=${obs.keyboard}. $visualStatus\n${obs.describe()}"
                            }
                            "list_apps" -> svc.apps.formatListResponse(args.optString("query"), limit = 25)
                            "device_info" -> LocalTools.deviceSummary(svc, svc.screen.tree().app)
                            "scan_qr" -> QrScreenScanner.describeScreenScan(QrScreenScanner.scanScreen(svc.screen))
                            "phone_brain" -> when (args.optString("source")) {
                                "otp" -> PhoneBrain.latestOtp() ?: "No recent OTP found in notifications."
                                "clipboard" -> PhoneBrain.readClipboard(svc)
                                else -> PhoneBrain.formatNotifications(12)
                            }
                            "run_commands" -> if (locallyHandledCommandTurn) {
                                "The Spotify request was already handled locally by the Android fast path. Do not repeat it or take another action."
                            } else runCommands(args.optString("commands"), callId = id).also {
                                recordTurn()
                            }
                            else -> "Unknown tool $name"
                        }
                    } finally {
                        if (activeToolCallId == id) activeToolCallId = null
                    }
                    if (id.isNotBlank() && id in cancelledToolCallIds) {
                        L.i(TAG, "live: dropping toolResponse for cancelled call $name ($id)")
                        continue
                    }
                    L.i(TAG, "live: tool result: ${resultText.lineSequence().take(4).joinToString(" | ").take(260)}")
                    responses.put(JSONObject()
                        .put("id", id)
                        .put("name", name)
                        .put("response", JSONObject().put("result", resultText)))
                }
                if (revision == intentRevision.get() && sock == sockId && responses.length() > 0) {
                    send(JSONObject().put("toolResponse", JSONObject().put("functionResponses", responses)).toString())
                }
            } finally {
                toolLock.unlock()
                tools.decrementAndGet()
                lastActivityAt = SystemClock.uptimeMillis()
                if (toolsRunning == 0) {
                    sideQuestionEnd?.let(main::removeCallbacks)
                    sideQuestionEnd = null
                    deliverSideQuestionIfNeeded()
                    sideQuestionDuringTool = false
                    onState(if (modelBusy) AgentState.THINKING else if (micStreaming) AgentState.LISTENING else AgentState.IDLE, null)
                }
            }
        }
    }

    private fun stampScreen(obs: Observation): Int {
        screenSeq++
        lastObservedTree = obs
        return screenSeq
    }

    /** Rejects `#N` actions when the screen already changed since the last element table sent to the model. */
    private fun staleRefReason(cmd: Cmd, live: Observation): String? {
        if (cmd.verb in setOf("tap", "double", "long", "swipe", "drag") && cmd.nums.isNotEmpty() &&
            lastFrameFingerprint != live.fingerprint) return "the displayed image changed before the gesture"
        val refs = listOfNotNull(cmd.ref, cmd.ref2)
        if (refs.isEmpty()) return null
        val old = lastObservedTree ?: return "read the screen before using element IDs"
        return if (refs.all { live.sameTarget(it, old) }) null else "missing or changed target"
    }

    private suspend fun runCommands(raw: String, callId: String = ""): String {
        val t0 = SystemClock.uptimeMillis()
        val revision = intentRevision.get()
        val socket = sockId
        fun interrupted() = revision != intentRevision.get() || socket != sockId || closed || (callId.isNotBlank() && callId in cancelledToolCallIds)
        val parsed = ArrayList<Cmd>()
        val log = ArrayList<String>()
        for (line in Grammar.splitCommands(raw)) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val cmd = Grammar.parse(trimmed)
            if (cmd == null) {
                log += "$trimmed -> NOT RUN: invalid command syntax. Use valid grammar (e.g. open \"App\", tap #3, type \"text\", key clear, back, home)."
            } else {
                parsed += cmd
            }
        }
        if (parsed.isEmpty() || log.isNotEmpty()) {
            return "Nothing ran (invalid command syntax):\n${log.joinToString("\n")}"
        }

        val health = svc.checkExecutionHealth(voiceRequired = micStreaming)
        if (health is ExecutionHealthVerdict.Paused) {
            return "Actions paused (${health.reason}). No commands ran."
        }
        val initialObs = svc.screen.tree()
        parsed.firstNotNullOfOrNull { staleRefReason(it, initialObs) }?.let { reason ->
            pushScreenNow(force = true, snapshot = initialObs)
            val sid = stampScreen(initialObs)
            return "STALE SCREEN: $reason. Nothing ran. Use the fresh [Screen #$sid] table below:\n" +
                "Current app: ${initialObs.app}\n${initialObs.describe()}"
        }

        var currentObs = initialObs
        for ((idx, cmd) in parsed.withIndex()) {
            if (interrupted() || (cmd.verb !in Cmd.DRAWING && svc.windowSerial != currentObs.windowSerial)) {
                log += "stopped: interrupted or window changed"
                break
            }
            val stepHealth = svc.checkExecutionHealth(voiceRequired = micStreaming)
            if (stepHealth is ExecutionHealthVerdict.Paused) {
                log += "paused before ${cmd.raw}: ${stepHealth.reason}"
                break
            }
            val builtIn = JarvisBuiltInToolRouter.match(cmd.raw)
            if (builtIn != null) {
                svc.openBuiltInTool(builtIn)
                log += "${cmd.raw} -> opened JARVIS ${builtIn.name.lowercase().replace('_', ' ')}"
                break
            }
            when (cmd.verb) {
                "point" -> {
                    svc.executor.target(cmd, currentObs)?.let { (x, y) -> svc.overlay.mark(x, y, cmd.text) }
                    log += "${cmd.raw} -> shown"
                }
                "arrow" -> {
                    val a = cmd.ref?.let { currentObs.element(it)?.bounds }
                    val b = cmd.ref2?.let { currentObs.element(it)?.bounds }
                    if (a != null && b != null) svc.overlay.arrow(a.exactCenterX(), a.exactCenterY(), b.exactCenterX(), b.exactCenterY(), cmd.text)
                    log += "${cmd.raw} -> arrow drawn"
                }
                "box" -> {
                    cmd.ref?.let { currentObs.element(it)?.bounds }?.let { svc.overlay.box(it, cmd.text) }
                    log += "${cmd.raw} -> box drawn"
                }
                "clear" -> { svc.overlay.clearMarks(); log += "cleared" }
                else -> {
                    // Executor is the single source of truth for safety, fresh-state validation,
                    // spoken confirmation and audit. Do not run a second Live-specific confirmation.
                    if (interrupted()) break
                    val out = svc.executor.run(cmd, currentObs)
                    if (out.ok && !interrupted()) recorder.did(cmd.raw)
                    log += "${cmd.raw} -> ${out.note}"
                    if (!out.ok || interrupted()) break
                }
            }
            if (idx + 1 < parsed.size && (cmd.verb in Cmd.SCREEN_CHANGING || cmd.verb in Cmd.DRAWING)) {
                val next = parsed[idx + 1]
                val fresh = if (cmd.verb in Cmd.DRAWING && next.verb in Cmd.DRAWING) currentObs else svc.screen.tree(forceFresh = true)
                if (BatchPolicy.canContinue(cmd, next, currentObs, fresh)) {
                    currentObs = fresh
                    continue
                }
                log += "stopped before ${next.raw}: inspect the updated screen and continue"
                break
            }
        }
        if (interrupted()) return "Interrupted. Check the current screen before continuing."
        val tAct = SystemClock.uptimeMillis()
        svc.awaitIdle(quietMs = 200, maxMs = 1100)
        val tSettle = SystemClock.uptimeMillis()
        var after = svc.screen.tree(forceFresh = true)
        // 1-shot safe missed-tap verification & recovery (Action #14).
        if (parsed.size == 1 && parsed[0].verb == "tap" &&
            after.pkg == initialObs.pkg && after.fingerprint == initialObs.fingerprint &&
            after.windowSerial == initialObs.windowSerial &&
            Safety.risk(parsed[0], initialObs, svc) == null
        ) {
            val orig = parsed[0].ref?.let { initialObs.element(it) } ?: parsed[0].text?.let { initialObs.findByLabel(it) }
            val freshEl = orig?.let { o -> after.element(o.id)?.takeIf { it.label == o.label && "disabled" !in it.flags } ?: after.findByLabel(o.label) }
            if (freshEl != null && !interrupted()) {
                val retryCmd = Cmd("tap", ref = freshEl.id, raw = "tap #${freshEl.id}")
                val retryOut = svc.executor.run(retryCmd, after)
                if (retryOut.ok) {
                    log += "auto-retry ${retryCmd.raw} -> ${retryOut.note}"
                    svc.awaitIdle(quietMs = 180, maxMs = 900)
                    after = svc.screen.tree(forceFresh = true)
                }
            } else {
                log += "verify: no visible or state change after tap"
            }
        }
        val bytes = pushScreenNow(force = true, snapshot = after)
        val sid = stampScreen(after)
        val tEnd = SystemClock.uptimeMillis()
        L.i(TAG, "BENCH[gemini-live]: cmd=\"${raw.replace('\n', ';').take(80)}\" act_ms=${tAct - t0} settle_ms=${tSettle - tAct} frame_ms=${tEnd - tSettle} total_ms=${tEnd - t0} kb=${"%.1f".format(bytes / 1024.0)}")
        return "[Screen #$sid] Executed:\n${log.joinToString("\n")}\nScreen diff: ${Observation.diff(initialObs, after)}\n" +
            "Current app: ${after.app}\n${after.describe()}"
    }

    /**
     * A spoken "no" in any form declines. A spoken "yes" must be the full utterance and a clear yes word.
     * Words such as "install" or "send" do not count, because they are also in the request.
     */
    private fun spokenAnswer(text: String): Boolean? = Words.strictSpokenConfirm(text)

    /** Uses Gemini Live's existing microphone for a spoken yes/no; no popup or tap fallback. */
    suspend fun confirmByVoice(question: String): Boolean {
        if (svc.prefs.micMode == "type") return false
        val box = CompletableDeferred<Boolean>()
        confirmListeningAt = 0L
        confirmBox = box
        userTurn.setLength(0)
        onState(AgentState.WAITING, null)
        // Avoid the model hearing its own confirmation question, then reopen the same Live mic.
        if (micStreaming) setMicActive(false)
        svc.voice.say(question, force = true) {
            if (!closed && svc.prefs.micMode != "type") {
                // Accept only speech captured after the confirmation prompt has finished.
                confirmListeningAt = SystemClock.uptimeMillis()
                setMicActive(true)
            }
        }
        val approved = try {
            withTimeoutOrNull(CONFIRM_TIMEOUT_MS) { box.await() } ?: false
        } finally {
            if (confirmBox === box) confirmBox = null
            confirmListeningAt = 0L
            lastActivityAt = SystemClock.uptimeMillis()
            if (!closed) onState(if (micStreaming) AgentState.LISTENING else AgentState.IDLE, null)
        }
        L.i(TAG, "live: spoken confirmation result: ${if (approved) "approved" else "cancelled"}")
        return approved
    }

    // ---- Audio out ----

    @Synchronized
    private fun initAudioOut() {
        if (audioTrack != null) return
        val sampleRate = 24000
        val minBuf = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val comm = svc.prefs.liveMicSource == "comm"
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                // USAGE_MEDIA follows the phone's normal media-volume route on OEM Android builds.
                .setUsage(if (comm) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build())
            .setAudioFormat(AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build())
            .setBufferSizeInBytes(maxOf(minBuf * 2, 16384))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build().apply { play() }
        audioTrack = track
        // A separate thread writes the audio, so a "stop" message from the server is never behind queued audio.
        playThread = Thread({
            try {
                while (!closed) {
                    val bytes = playQueue.poll(40, TimeUnit.MILLISECONDS)
                    if (bytes == null) {
                        if (outputSpeaking && SystemClock.uptimeMillis() >= playbackEndsAt + 100L) setOutputSpeaking(false)
                        continue
                    }
                    if (bytes.isEmpty()) {
                        MainActivity.endSpatialRealTurn()
                        val wasSinging = singingTurnActive
                        singingTurnActive = false
                        if (wasSinging) songAccompaniment.stop()
                        val rawFallback = playbackFallbacks.poll().orEmpty()
                        val fallback = if (wasSinging && rawFallback.isNotBlank()) {
                            SongRequestPolicy.mark(rawFallback)
                        } else rawFallback
                        // AudioTrack.write() accepting bytes does not prove the PCM contains audible speech.
                        // If the Live stream is silent (or the device rejects playback), speak its text locally.
                        if (fallback.isNotBlank() && (!turnHadAudioOutput || !turnHadAudioPlayback)) {
                            L.w(TAG, "live: no audible PCM playback confirmed; using local TTS fallback")
                            svc.voice.sayLocal(fallback)
                        }
                        turnHadAudioPlayback = false
                        turnHadAudioOutput = false
                        continue
                    }
                    setOutputSpeaking(true)
                    svc.overlay.level(audioOutputLevel(bytes))
                    val delivered = if (MainActivity.sendSpatialRealAudio(bytes)) {
                        true
                    } else {
                        runCatching {
                            track.write(bytes, 0, bytes.size, AudioTrack.WRITE_BLOCKING) == bytes.size
                        }.getOrDefault(false)
                    }
                    if (delivered) {
                        turnHadAudioPlayback = true
                        if (!firstAudioPlaybackLogged) {
                            firstAudioPlaybackLogged = true
                            val elapsed = if (activeSpeechStartedAt > 0L) SystemClock.uptimeMillis() - activeSpeechStartedAt else -1L
                            L.i(TAG, "live: first reply audio played after ${elapsed} ms")
                        }
                    } else {
                        L.w(TAG, "live: AudioTrack failed to accept an output PCM frame (${bytes.size} bytes)")
                    }
                }
            } catch (_: InterruptedException) {
            }
        }, "PhoneDive-LiveAudio").apply { start() }
    }

    @Volatile private var outputSpeaking = false

    private fun setOutputSpeaking(value: Boolean) {
        if (outputSpeaking == value) return
        outputSpeaking = value
        main.post {
            if (value && closed) return@post
            // When native speech recognition is the fallback mic, pause it during speaker
            // playback so JARVIS cannot transcribe its own spoken answer.
            if (svc.isLiveTextFallbackActive() && svc.sessionOn && !closed) {
                if (value) svc.voice.stop()
                else if (!svc.voice.listening) svc.voice.start(oneShot = false)
            }
            svc.overlay.voiceActivity(value)
            if (!value) svc.overlay.level(0f)
        }
    }

    private fun audioOutputLevel(bytes: ByteArray): Float {
        var sum = 0.0
        var count = 0
        var i = 0
        while (i + 1 < bytes.size) {
            val sample = ((bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xff)).toShort().toDouble()
            sum += sample * sample
            count++
            i += 2
        }
        return if (count == 0) 0f else (sqrt(sum / count) / 1800.0).toFloat().coerceIn(0f, 1f)
    }

    private fun playPcm(bytes: ByteArray) {
        val now = SystemClock.uptimeMillis()
        playbackEndsAt = maxOf(playbackEndsAt, now) + bytes.size / 48L // 24 kHz, 16 bit: 48 bytes for each ms
        playQueue.offer(bytes)
    }

    // ---- Audio in ----

    @SuppressLint("MissingPermission")
    private fun startMicLoop() {
        recorderJob?.cancel()
        recorderJob = scope.launch {
            val rate = 16000
            val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val chunkBytes = 3200 // 100 ms of 16 kHz 16-bit mono PCM
            var rec: AudioRecord? = null
            // "comm": VOICE_COMMUNICATION, with echo cancellation from the phone, but a low level for far speech.
            // "mic": the plain microphone at full level. The app then mutes the stream while the model speaks.
            val comm = svc.prefs.liveMicSource == "comm"
            val source = if (comm) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION
            // VOICE_RECOGNITION is the Android speech-oriented capture source; retry if the OEM
            // audio stack is still releasing a previous microphone owner.
            for (attempt in 0 until 6) {
                val candidate = runCatching {
                    AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf * 2, chunkBytes * 4))
                }.getOrNull()
                if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) { rec = candidate; break }
                runCatching { candidate?.release() }
                delay(150)
            }
            if (rec == null) {
                L.w(TAG, "live: AudioRecord could not initialise after six attempts; switching to Android speech recognition")
                main.post {
                    if (!closed && micStreaming) {
                        setMicActive(false, false)
                        svc.startLiveTextFallback("AudioRecord could not open the microphone")
                    }
                }
                return@launch
            }
            val aec = if (comm && AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true } else null
            val ns = if (comm && NoiseSuppressor.isAvailable()) NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true } else null
            L.i(TAG, "live: microphone open (source=${if (comm) "comm" else "mic"})")
            val buf = ByteArray(chunkBytes)
            var peak = 0.0
            var quietWindows = 0
            var captureFailed = false
            var lastLogAt = SystemClock.uptimeMillis()
            try {
                rec.startRecording()
                if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    throw IllegalStateException("AudioRecord did not enter RECORDSTATE_RECORDING")
                }
                while (isActive && !closed && micStreaming) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n < 0) {
                        captureFailed = true
                        L.w(TAG, "live: AudioRecord.read failed with code $n")
                        break
                    }
                    if (n == 0) continue
                    var sumSq = 0.0
                    var i = 0
                    while (i + 1 < n) {
                        val s = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort().toDouble()
                        sumSq += s * s
                        i += 2
                    }
                    val rms = sqrt(sumSq / (n / 2).coerceAtLeast(1))
                    if (rms > peak) peak = rms
                    onRms((rms / 900.0).toFloat().coerceIn(0f, 10f))
                    val now = SystemClock.uptimeMillis()
                    if (now - lastLogAt > 5000) {
                        L.d(TAG, "live: mic peak rms ${peak.toInt()} in the last 5 s (speaking=$userSpeaking, model busy=$modelBusy)")
                        if (peak < 18.0) quietWindows++ else quietWindows = 0
                        peak = 0.0
                        lastLogAt = now
                        // Some OEM audio drivers can return a live but permanently silent recorder.
                        // Hand off after two quiet windows; the user can continue speaking naturally.
                        if (quietWindows >= 2) {
                            captureFailed = true
                            L.w(TAG, "live: microphone stream remained silent for 10 seconds; switching to Android speech recognition")
                            break
                        }
                    }
                    // With no echo cancellation, the model must not hear its own voice from the speaker.
                    if (!comm && now < playbackEndsAt + 350) continue
                    val b64 = Base64.encodeToString(buf, 0, n, Base64.NO_WRAP)
                    send("{\"realtimeInput\":{\"audio\":{\"mimeType\":\"audio/pcm;rate=16000\",\"data\":\"$b64\"}}}")
                }
            } catch (e: SecurityException) {
                captureFailed = true
                L.w(TAG, "live: microphone permission/capture error: ${e.message}")
            } catch (e: Exception) {
                captureFailed = true
                L.w(TAG, "live: microphone capture stopped: ${e.message}")
            } finally {
                runCatching { rec.stop() }
                runCatching { rec.release() }
                runCatching { aec?.release() }
                runCatching { ns?.release() }
            }
            if (captureFailed && !closed && micStreaming) {
                main.post {
                    if (!closed && micStreaming) {
                        setMicActive(false, false)
                        svc.startLiveTextFallback("Live microphone capture returned no usable audio")
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "PhoneDiveLive"
        private const val SETUP_TIMEOUT_MS = 12_000L
        private const val DISCONNECT_IDLE_MS = 10 * 60_000L
        private const val HANDLE_MAX_AGE_MS = 30 * 60_000L
        private const val CONFIRM_TIMEOUT_MS = 30_000L
        private const val MAX_RETRIES = 2
        private const val MAX_PENDING = 80
        private val SILENT_FRAME_PCM = Base64.encodeToString(ByteArray(3200), Base64.NO_WRAP)
        private val MARK_VERBS = setOf("point", "arrow", "box", "clear")
    }
}
