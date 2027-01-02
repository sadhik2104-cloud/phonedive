package app.phonedive

import androidx.annotation.RequiresApi
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.service.quicksettings.TileService
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Core Accessibility Service owning the session:
 * - Android 13+ onCreateInputMethod() for reliable AccessibilityInputConnection typing
 * - Hardware Volume-Down Walkie-Talkie PTT & double-press Emergency Stop (onKeyEvent)
 * - Instant touch takeover (TYPE_TOUCH_INTERACTION_START)
 * - Teach-by-Showing live Accessibility recorder
 * - Auto-resume after vivo pauses Accessibility in Settings
 */
class AgentService : AccessibilityService(), Voice.Listener {
    lateinit var prefs: Prefs
    lateinit var memory: Memory
    lateinit var screen: Screen
    lateinit var executor: Executor
    lateinit var overlay: Overlay
    lateinit var voice: Voice
    lateinit var wake: WakeWord
    lateinit var agent: Agent
    lateinit var apps: Apps
    lateinit var projectionStream: MediaProjectionStream
    private val uncaught = CoroutineExceptionHandler { _, e -> L.w(TAG, "uncaught service coroutine error: ${e.message ?: e.javaClass.simpleName}") }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + uncaught)

    @Volatile var lastEventAt = 0L
    @Volatile var windowSerial = 0
    @Volatile var contentSerial = 0
    @Volatile var ownTouchUntil = 0L
    @Volatile var micHealthy = true
    @Volatile var voiceSessionActive = false
    @Volatile var editorBinding: EditorBinding? = null
    @Volatile var pendingProjectionIntent: Intent? = null
    @Volatile private var liveTextFallbackActive = false
    @Volatile private var liveCameraActive = false
    @Volatile private var liveCameraFrameBase64: String? = null
    @Volatile private var liveCameraFrameAtMs = 0L
    @Volatile private var lastYouTubeAdSkipScanAt = 0L
    @Volatile private var lastYouTubeAdSkipClickAt = 0L

    /** Camera frames stay in memory and are exposed only while the native camera screen is visible. */
    fun setLiveCameraActive(active: Boolean) {
        liveCameraActive = active
        if (!active) {
            liveCameraFrameBase64 = null
            liveCameraFrameAtMs = 0L
        }
    }

    fun updateLiveCameraFrame(frameBase64: String) {
        if (!liveCameraActive || frameBase64.isBlank()) return
        liveCameraFrameBase64 = frameBase64
        liveCameraFrameAtMs = SystemClock.elapsedRealtime()
    }

    fun liveCameraFrameForVision(): String? {
        if (!liveCameraActive) return null
        val ageMs = SystemClock.elapsedRealtime() - liveCameraFrameAtMs
        if (ageMs !in 0..2500) return null
        return liveCameraFrameBase64
    }
    private var treeRefreshJob: kotlinx.coroutines.Job? = null
    private var screenOffRegistered = false
    @Volatile private var wakeAsrActive = false
    @Volatile private var wakeGreetingActive = false
    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!sessionOn) return
            // Keep the user-started microphone foreground session alive when the display turns off.
            // Android remains responsible for the visible foreground-service notification.
            // Screen-dependent actions still pause while the device is locked.
            if (projectionStream.isActive) projectionStream.stop()
            L.i(TAG, "display off: keeping Hey Nova voice standby active")
        }
    }
    private var sessionId = 0L
    var sessionOn = false
        private set

    /** Android's own message when it hides an app from a screen share, in the language of the phone. */
    private val hiddenFromShareText: String?
        get() = runCatching {
            val res = android.content.res.Resources.getSystem()
            res.getString(res.getIdentifier("screen_not_shared_sensitive_content", "string", "android"))
        }.getOrNull()

    /** The app below PhoneDive's own card and pill. */
    fun frontApp(): String? {
        val root = rootInActiveWindow?.packageName?.toString()
        if (root != null && root != packageName) return root
        return runCatching { windows }.getOrDefault(emptyList())
            .filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
            .maxByOrNull { it.layer }?.root?.packageName?.toString() ?: root
    }

    /**
     * Starts or restores microphone listening after the user opens the native camera.
     * Camera use is an explicit request for voice interaction; Smart mode is kept continuous
     * while this screen is active so a second spoken question is not lost.
     */
    fun ensureCameraVoiceSession() {
        if (!prefs.hasActiveCredentials ||
            checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        if (!sessionOn) {
            startSession(listenNow = true)
            return
        }
        if (prefs.micMode == "type") return
        activateMicrophoneAfterForeground(oneShot = false, useLiveClient = true)
    }

    /** Launch PhoneDive's native tools from voice, AI tool calls, or task commands. */
    fun openBuiltInTool(tool: JarvisBuiltInTool): String {
        val label = "JARVIS Live Camera"
        return runCatching {
            ensureCameraVoiceSession()
            startActivity(Intent(this, CameraVisionActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            ))
            "Opened $label."
        }.getOrElse { error ->
            L.w(TAG, "built-in tool launch failed ($label): ${error.message}")
            overlay.agentText("Could not open $label: ${error.message ?: error.javaClass.simpleName}", 4000)
            "Could not open $label: ${error.message ?: error.javaClass.simpleName}"
        }
    }

    fun isDeviceInteractiveAndUnlocked(): Boolean {
        val km = getSystemService(android.app.KeyguardManager::class.java)
        val pm = getSystemService(android.os.PowerManager::class.java)
        return km?.isKeyguardLocked != true && pm?.isInteractive != false
    }

    fun checkExecutionHealth(voiceRequired: Boolean = voiceSessionActive): ExecutionHealthVerdict {
        if (!isDeviceInteractiveAndUnlocked()) {
            return ExecutionHealthVerdict.Paused("screen is locked or off")
        }
        return ExecutionHealthGate.check(
            // Let read_screen/run_commands attempt the real operation. A null active root alone
            // must not make the AI claim the entire phone is inaccessible.
            screenReady = ExecutionHealthGate.canAttemptScreenAccess(accessibilityConnected = instance != null),
            inputReady = instance != null && sessionOn,
            voiceRequired = voiceRequired,
            micHealthy = micHealthy,
        )
    }

    private fun scheduleBackgroundTreeRefresh() {
        if (!sessionOn || !::screen.isInitialized) return
        treeRefreshJob?.cancel()
        treeRefreshJob = scope.launch(Dispatchers.Default) {
            delay(45)
            screen.refreshCacheInBackground()
        }
    }

    // Volume-Down Walkie-Talkie PTT & Double-Tap Emergency Stop state.
    private var volDownAt = 0L
    private var lastVolPressAt = 0L
    private var volPttActive = false

    override fun onServiceConnected() {
        L.init(filesDir)
        prefs = Prefs(this)
        memory = Memory(this, prefs)
        screen = Screen(this)
        executor = Executor(this)
        overlay = Overlay(this)
        apps = Apps(this)
        apps.preload()
        projectionStream = MediaProjectionStream(this)
        voice = Voice(this, prefs, this)
        wake = WakeWord(this) { onWakeWordDetected() }
        agent = Agent(this)
        instance = this
        onStateChanged?.invoke()
        if (BuildConfig.DEBUG) {
            registerReceiver(debug, IntentFilter(DEBUG_ACTION), "android.permission.DUMP", null, Context.RECEIVER_EXPORTED)
        }
        TileService.requestListeningState(this, ComponentName(this, StartTile::class.java))
        L.i(TAG, "PhoneDive 10x service connected")
        // The setup sent the user to the Accessibility settings. Bring PhoneDive back for the next step.
        // The switch works, so a later visit to the setup needs only the last step of the guide.
        prefs.restrictedStage = 2
        val sentAt = prefs.accessSetupAt
        if (sentAt != 0L) {
            prefs.accessSetupAt = 0L
            if (System.currentTimeMillis() - sentAt < 10 * 60_000L) {
                runCatching {
                    startActivity(Intent(this, MainActivity::class.java).addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    ))
                }.onFailure { L.i(TAG, "return to setup failed: ${it.message}") }
            }
        }
        if (prefs.resumeUntil > System.currentTimeMillis()) {
            prefs.resumeUntil = 0
            L.i(TAG, "auto-resuming session after system Settings pause")
            startSession(listenNow = false)
        }
    }

    /** Enables Android 13+ direct AccessibilityInputConnection & tracks EditorBinding for tree-less editors (Joyride pattern). */
    @RequiresApi(33)
    override fun onCreateInputMethod(): InputMethod = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            lastEventAt = SystemClock.uptimeMillis()
            val win = runCatching { windows.firstOrNull { it.isFocused && it.isActive } }.getOrNull()
            val pkg = attribute.packageName
            editorBinding = if (win != null && !pkg.isNullOrBlank()) {
                val cues = listOfNotNull(attribute.hintText, attribute.label, attribute.fieldName)
                    .map { it.toString().trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString(" ")
                EditorBinding(win.id, pkg, attribute.inputType, cues)
            } else {
                null
            }
            // Moving between two inputs in the same window retires cached screen trees immediately.
            contentSerial++
            if (::screen.isInitialized) screen.invalidateCache()
            if (sessionOn) agent.onScreenMutated()
        }

        override fun onFinishInput() {
            super.onFinishInput()
            editorBinding = null
            contentSerial++
            if (sessionOn) agent.onScreenMutated()
        }
    }

    /** Volume-Down Walkie-Talkie PTT (hold >220ms) & Double-Tap Emergency Stop (<380ms). */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (!sessionOn || !prefs.volumePtt || event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return super.onKeyEvent(event)
        val now = SystemClock.uptimeMillis()
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) {
                    if (now - lastVolPressAt < 380 && (agent.busy || agent.waiting)) {
                        lastVolPressAt = 0L
                        agent.stopTask(spoken = false)
                        return true
                    }
                    volDownAt = now
                    lastVolPressAt = now
                } else if (!volPttActive && now - volDownAt > 200) {
                    volPttActive = true
                    agent.pttDown()
                    return true
                }
                if (volPttActive) return true
            }
            KeyEvent.ACTION_UP -> {
                if (volPttActive) {
                    volPttActive = false
                    agent.pttUp()
                    return true
                }
            }
        }
        return super.onKeyEvent(event)
    }

    private fun maybeSkipVisibleYouTubeAd() {
        val now = SystemClock.uptimeMillis()
        if (now - lastYouTubeAdSkipScanAt < 180L) return
        lastYouTubeAdSkipScanAt = now
        if (now - lastYouTubeAdSkipClickAt < 850L) return
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != "com.google.android.youtube") return

        val pending = ArrayList<android.view.accessibility.AccessibilityNodeInfo>()
        pending += root
        var visited = 0
        while (pending.isNotEmpty() && visited++ < 900) {
            val node = pending.removeAt(pending.lastIndex)
            val viewId = node.viewIdResourceName.orEmpty()
            if (YouTubeAdSkipMatcher.matches(node.text?.toString(), node.contentDescription?.toString(), viewId) &&
                node.isVisibleToUser && node.isEnabled) {
                var clickTarget: android.view.accessibility.AccessibilityNodeInfo? = node
                var depth = 0
                while (clickTarget != null && depth < 6 && !clickTarget.isClickable) {
                    clickTarget = clickTarget.parent
                    depth++
                }
                if (clickTarget != null && clickTarget.isEnabled && clickTarget.isVisibleToUser &&
                    clickTarget.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)) {
                    lastYouTubeAdSkipClickAt = now
                    L.i(TAG, "YouTube ad skip activated through accessibility")
                    return
                }
            }
            for (index in 0 until node.childCount) {
                val child = runCatching { node.getChild(index) }.getOrNull()
                if (child != null) pending += child
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg == "com.google.android.youtube" &&
            event.eventType in setOf(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)) {
            maybeSkipVisibleYouTubeAd()
        }
        if (pkg == packageName) return
        lastEventAt = SystemClock.uptimeMillis()
        when (event.eventType) {
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START -> agent.userTouched()
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                val hidden = hiddenFromShareText
                if (sessionOn && hidden != null && event.className == "android.widget.Toast" && event.text.any { it?.toString() == hidden }) {
                    agent.onHiddenFromShare()
                }
                return
            }
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                windowSerial++
                contentSerial++
                if (::screen.isInitialized) screen.invalidateCache()
                if (sessionOn) {
                    agent.onWindowChanged()
                    scheduleBackgroundTreeRefresh()
                }
                if (memory.isRecording && pkg.isNotEmpty()) {
                    val label = runCatching {
                        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
                    }.getOrDefault(pkg)
                    memory.recordAppSwitch(pkg, label)
                }
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                contentSerial++
                if (sessionOn) {
                    agent.onScreenMutated()
                    scheduleBackgroundTreeRefresh()
                }
            }
            // Android 13 and later report a new input through onStartInput.
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> if (Build.VERSION.SDK_INT < 33) {
                contentSerial++
                if (::screen.isInitialized) screen.invalidateCache()
                if (sessionOn) agent.onScreenMutated()
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                if (memory.isRecording) {
                    val src = event.source
                    val label = (src?.text ?: src?.contentDescription ?: event.text.firstOrNull())?.toString()?.trim().orEmpty()
                    val vid = src?.viewIdResourceName.orEmpty()
                    val r = Rect().also { src?.getBoundsInScreen(it) }
                    val (w, h) = screen.size()
                    val gx = if (!r.isEmpty && w > 0) (r.centerX() * 1000 / w) else -1
                    val gy = if (!r.isEmpty && h > 0) (r.centerY() * 1000 / h) else -1
                    memory.recordTap(pkg, label, vid, gx, gy)
                }
            }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                if (memory.isRecording) {
                    val src = event.source
                    if (src != null && !src.isPassword) {
                        val txt = event.text.firstOrNull()?.toString().orEmpty()
                        val label = (src.hintText ?: src.contentDescription)?.toString().orEmpty()
                        memory.recordText(pkg, label, src.viewIdResourceName.orEmpty(), txt)
                    }
                }
            }
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        onStateChanged?.invoke()
        if (BuildConfig.DEBUG) runCatching { unregisterReceiver(debug) }
        if (::agent.isInitialized) {
            if (sessionOn) {
                prefs.resumeUntil = System.currentTimeMillis() + RESUME_WINDOW_MS
                Toast.makeText(
                    applicationContext,
                    Strings.of(applicationContext, prefs).getString(R.string.toast_paused_in_settings),
                    Toast.LENGTH_SHORT
                ).show()
            }
            endSession("service destroyed"); agent.shutdown(); voice.release(); wake.release()
        }
        scope.cancel()
        super.onDestroy()
    }

    /**
     * Open audio input only after Android confirms that the microphone foreground service is active.
     * Android 14 can reject AudioRecord/SpeechRecognizer microphone access while the app is backgrounded
     * if the microphone FGS has not completed startForeground() yet.
     */
    private fun activateMicrophoneAfterForeground(oneShot: Boolean, useLiveClient: Boolean) {
        val id = sessionId
        scope.launch {
            val ready = VoiceService.awaitMicReady()
            if (!sessionOn || sessionId != id) return@launch
            val permission = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!ready || !permission) {
                voiceSessionActive = false
                MainActivity.updateVoiceActivity(false, false)
                L.w(TAG, "microphone activation blocked (foregroundReady=$ready, permission=$permission)")
                android.widget.Toast.makeText(
                    this@AgentService,
                    "JARVIS microphone could not start. Check Microphone permission and try Activate again.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
                overlay.state(AgentState.IDLE)
                return@launch
            }

            wake.stop()
            if (useLiveClient && agent.liveClient != null) {
                agent.liveClient?.setMicActive(true)
                voiceSessionActive = true
            } else {
                voice.start(oneShot = oneShot)
                voiceSessionActive = voice.listening
            }
            MainActivity.updateVoiceActivity(voiceSessionActive, false)
            L.i(TAG, "microphone activation requested (liveClient=${useLiveClient && agent.liveClient != null}, oneShot=$oneShot)")
            overlay.state(AgentState.LISTENING)
        }
    }

    /**
     * Starts a PhoneDive session.
     * In SMART mode (default), mic starts OFF unless [listenNow]=true (e.g. triggered by Assistant/Widget)!
     * When [projectionIntent] is provided, upgrades the foreground service with `mediaProjection` so
     * Skydive gets 30 FPS hardware WebRTC video and all other providers get ~5 ms GPU screenshots.
     */
    fun startSession(listenNow: Boolean = false, projectionIntent: Intent? = null) {
        if (!prefs.hasActiveCredentials) {
            if (sessionOn) endSession("sharing permission needed")
            val intent = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            startActivity(intent)
            return
        }
        if (projectionIntent != null) {
            pendingProjectionIntent = projectionIntent
        }
        val withProjection = pendingProjectionIntent != null || projectionStream.isActive
        if (!sessionOn) {
            sessionId++
            sessionOn = true
            liveTextFallbackActive = false
            lastFault = null
            onStateChanged?.invoke()
            overlay.show()
            if (!screenOffRegistered) {
                runCatching {
                    registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED)
                    screenOffRegistered = true
                }
            }
            // Reset readiness for this session; microphone capture must wait for onStartCommand/startForeground.
            VoiceService.micFgsReady.value = false
            if (!withProjection) VoiceService.projectionFgsReady.value = false
            val vsIntent = Intent(this, VoiceService::class.java)
                .putExtra(VoiceService.EXTRA_WITH_PROJECTION, withProjection)
            runCatching { startForegroundService(vsIntent) }
                .onFailure {
                    L.w(TAG, "foreground service failed: ${it.message}")
                    VoiceService.micFgsReady.value = false
                }
            // Do not hold the first microphone/Live connection behind planner warm-up.
            // Prepare the turn-based fallback after the initial voice path has had time to connect.
            scope.launch {
                delay(700L)
                if (sessionOn) agent.warm()
            }
            apps.preload()
            TileService.requestListeningState(this, ComponentName(this, StartTile::class.java))
            L.i(TAG, "session started (provider=${prefs.provider}, micMode=${prefs.micMode}, projection=$withProjection)")
        } else if (projectionIntent != null) {
            val vsIntent = Intent(this, VoiceService::class.java)
                .putExtra(VoiceService.EXTRA_WITH_PROJECTION, true)
            runCatching { startForegroundService(vsIntent) }
        }
        // For non-Skydive providers, start the shared 30 FPS MediaProjection ImageReader stream if granted.
        if (prefs.provider != "skydive" && pendingProjectionIntent != null && !projectionStream.isActive) {
            val grant = pendingProjectionIntent
            pendingProjectionIntent = null
            if (grant != null) {
                val (w, h) = screen.size()
                val dpi = resources.displayMetrics.densityDpi
                val id = sessionId
                scope.launch {
                    val ready = VoiceService.awaitProjectionReady()
                    if (!sessionOn || sessionId != id || projectionStream.isActive) return@launch
                    val started = ready && projectionStream.start(grant, w, h, dpi) {
                        scope.launch {
                            if (sessionId == id && sessionOn) endSession("screen sharing stopped")
                        }
                    }
                    if (!started) endSession("screen sharing failed")
                }
            }
        }
        val skydiveScreenShareAvailable = prefs.provider != "skydive" ||
            prefs.screenshotConsent || pendingProjectionIntent != null || projectionStream.isActive
        if (!prefs.dictationModeEnabled && skydiveScreenShareAvailable && (
                (prefs.provider == "skydive" && prefs.skydiveSignedIn) ||
                (prefs.provider == "gemini_live" && !prefs.geminiKey.isNullOrBlank()) ||
                (prefs.provider == "openai_realtime" && !prefs.openaiKey.isNullOrBlank())
            )) {
            if (agent.startLiveIfSelected(startMicOnStart = false)) {
                val shouldListen = listenNow || prefs.micMode == "live" || prefs.dictationModeEnabled
                if (shouldListen) {
                    // The Live WebSocket/audio output can preconnect now; only the actual mic waits for FGS readiness.
                    activateMicrophoneAfterForeground(oneShot = false, useLiveClient = true)
                } else if (prefs.micMode == "wake") {
                    // Legacy wake-word mode is disabled; keep the session idle rather than opening an always-on mic.
                    voice.stop()
                    overlay.state(AgentState.IDLE)
                }
                return
            }
        } else if (!prefs.dictationModeEnabled && prefs.provider == "skydive" && prefs.skydiveSignedIn) {
            overlay.agentText(
                "JARVIS is active in voice-only mode. Skydive visual mode needs explicit screen-sharing consent.",
                6000L
            )
        }
        when {
            prefs.dictationModeEnabled -> {
                activateMicrophoneAfterForeground(oneShot = false, useLiveClient = false)
            }
            prefs.micMode == "live" -> {
                activateMicrophoneAfterForeground(oneShot = false, useLiveClient = false)
            }
            prefs.micMode == "type" -> {
                wake.stop()
                voice.stop()
                overlay.state(AgentState.IDLE)
                if (listenNow) overlay.showCommandBar()
            }
            prefs.micMode == "wake" -> {
                // Always-on wake word is disabled; an explicit Activate still opens one voice turn.
                if (listenNow) activateMicrophoneAfterForeground(oneShot = true, useLiveClient = false)
                else {
                    voice.stop()
                    overlay.state(AgentState.IDLE)
                }
            }
            listenNow -> {
                activateMicrophoneAfterForeground(oneShot = true, useLiveClient = false)
            }
            else -> {
                wake.stop()
                voice.stop()
                overlay.state(AgentState.IDLE)
            }
        }
    }

    /**
     * Fallback path for OEM devices where AudioRecord opens but fails to deliver microphone audio.
     * Android SpeechRecognizer transcribes locally/on-device, then the active Live model receives
     * the recognised text and still returns its normal spoken response and phone-tool behaviour.
     */
    fun isLiveTextFallbackActive(): Boolean = liveTextFallbackActive

    fun startLiveTextFallback(reason: String) {
        if (!sessionOn || agent.liveClient == null || liveTextFallbackActive) return
        liveTextFallbackActive = true
        voiceSessionActive = true
        MainActivity.updateVoiceActivity(true, false)
        prefs.sttEngine = "android"
        L.w(TAG, "live text-input fallback enabled: $reason")
        voice.start(oneShot = false)
        overlay.state(AgentState.LISTENING)
    }

    /**
     * Starts or upgrades a session with an explicit whole-display MediaProjection grant.
     * The model is prompted only after the frame stream is live, so the first request cannot
     * race ahead and receive a stale/empty screenshot.
     */
    fun attachScreenCast(projectionIntent: Intent, listenNow: Boolean, prompt: String) {
        if (liveTextFallbackActive) {
            liveTextFallbackActive = false
            voice.stop()
        }
        if (prefs.provider == "skydive") {
            overlay.agentText("Screen Cast is currently supported with Gemini Live, OpenAI Realtime and turn-based providers.", 6500L)
            return
        }
        if (!prefs.hasActiveCredentials) {
            overlay.agentText("Connect an AI provider before starting Screen Cast.", 4500L)
            return
        }
        startSession(listenNow = listenNow, projectionIntent = projectionIntent)
        val id = sessionId
        scope.launch {
            val deadline = SystemClock.uptimeMillis() + 8_000L
            while (sessionOn && sessionId == id && !projectionStream.isActive &&
                SystemClock.uptimeMillis() < deadline
            ) delay(100L)
            if (!sessionOn || sessionId != id) return@launch
            if (!projectionStream.isActive) {
                overlay.agentText("Screen Cast could not start. Please try again and approve Android's screen-sharing prompt.", 6500L)
                return@launch
            }
            agent.liveClient?.pushScreenIfChanged(force = true)
            if (prompt.isNotBlank()) agent.handle(prompt)
        }
    }

    /** Sends the current in-app camera preview to the active JARVIS model for visual analysis. */
    fun askAboutCameraPreview(): Boolean {
        ensureCameraVoiceSession()
        if (!sessionOn) startSession(listenNow = false)
        if (!sessionOn) return false
        val frame = liveCameraFrameForVision() ?: return false
        agent.answerCameraFrame(
            frame,
            "Describe the objects and important details visible in my live camera view right now."
        )
        return true
    }

    /** Call after the provider, the Live model, or the microphone mode changes. It restarts the listening setup. */
    fun applySettings() {
        if (!sessionOn) return
        liveTextFallbackActive = false
        if (prefs.provider == "skydive" && projectionStream.isActive) {
            projectionStream.stop()
        }
        agent.stopLive()
        voice.stop()
        wake.stop()
        agent.warm()
        startSession(listenNow = false)
        L.i(TAG, "settings applied (provider=${prefs.provider}, micMode=${prefs.micMode}, live model=${prefs.geminiLiveModel})")
    }

    /**
     * Keeps a user-started wake session ready in the background.
     * Wake recognition uses Android SpeechRecognizer with its offline preference enabled;
     * unlike a dedicated acoustic model, this may use more battery and depends on the device speech service.
     */
    /** Always-on wake-word monitoring is intentionally disabled to reduce battery use. */
    fun armWakeIfEnabled() = Unit

    /** Wake invoked by Android's active default-assistant service. */
    fun onExternalWake(command: String = "") = onWakeWordDetected(command)

    private fun onWakeWordDetected(command: String = "") {
        if (!sessionOn || agent.busy || agent.waiting) {
            PhoneDiveVoiceInteractionService.instance?.startNovaListener()
            return
        }
        PhoneDiveVoiceInteractionService.instance?.pauseNovaListener()
        wakeAsrActive = false
        // Skip the spoken "Sadhik Basha" wake greeting; it delayed the user's first command.
        wakeGreetingActive = false
        voice.stop()
        overlay.state(AgentState.HEARING)
        if (!sessionOn) return
        if (command.isNotBlank()) {
            if (agent.liveClient != null) {
                agent.sendFollowUp(command)
                agent.liveClient?.setMicActive(true)
            } else {
                agent.onSpeech(command, final = true, nearField = true)
            }
        } else if (agent.liveClient != null) {
            agent.liveClient?.setMicActive(true)
            overlay.state(AgentState.LISTENING)
        } else {
            voice.start(oneShot = true)
            overlay.state(AgentState.LISTENING)
        }
    }

    fun startRecordingMacro(name: String) {
        if (!sessionOn) startSession(listenNow = false)
        wake.stop()
        voice.stop()
        memory.startRecording(name)
        overlay.state(AgentState.RECORDING)
        overlay.detail(name.take(16))
        overlay.agentText(
            Strings.of(this, prefs).getString(R.string.macro_recording_fmt, name),
            3500
        )
    }

    fun endSession(reason: String = "unknown", notice: String? = null) {
        if (reason != "service destroyed") prefs.resumeUntil = 0
        if (!sessionOn) return
        sessionOn = false
        voiceSessionActive = false
        MainActivity.updateVoiceActivity(false, false)
        liveTextFallbackActive = false
        wakeAsrActive = false
        wakeGreetingActive = false
        onStateChanged?.invoke()
        if (screenOffRegistered) {
            runCatching { unregisterReceiver(screenOffReceiver) }
            screenOffRegistered = false
        }
        editorBinding = null
        pendingProjectionIntent = null
        projectionStream.stop()
        memory.stopRecording(save = false)
        agent.stopLive()
        agent.stopTask(
            spoken = false,
            checkpointStatus = if (reason == "service destroyed") "interrupted" else "cancelled",
        )
        wake.stop()
        voice.stop()
        val showPill = reason == "screen locked" || reason.contains("timed out", ignoreCase = true)
        if (notice != null) {
            overlay.showEndPill(notice, 7_000L)
        } else if (showPill) {
            overlay.showEndPill(reason)
        } else {
            overlay.hide()
        }
        val assistant = PhoneDiveVoiceInteractionService.instance
        if (assistant != null && reason != "notification") assistant.startNovaListener()
        else stopService(Intent(this, VoiceService::class.java))
        TileService.requestListeningState(this, ComponentName(this, StartTile::class.java))
        L.i(TAG, "session ended ($reason)")
    }

    suspend fun awaitIdle(quietMs: Long = 220, maxMs: Long = 1500) {
        val start = SystemClock.uptimeMillis()
        delay(60)
        while (SystemClock.uptimeMillis() - start < maxMs) {
            // Count the quiet time from the action, not from an old event: an old event made this
            // return after 60 ms, before the new screen showed.
            if (SystemClock.uptimeMillis() - maxOf(lastEventAt, start) >= quietMs) return
            delay(35)
        }
    }

    /**
     * Inserts dictated words into the currently focused editor without activating its Send/Enter
     * action. Password and other sensitive editors remain excluded.
     */
    private fun typeDictationText(raw: String): Boolean {
        val text = raw.trim()
        if (text.isEmpty()) return false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val ime = inputMethod
            val info = runCatching { ime?.currentInputEditorInfo }.getOrNull()
            if (info != null && EditorSecurity.isSensitiveInputType(
                    info.inputType, info.hintText, info.label, info.fieldName
                )
            ) return false
            val connection = if (ime != null && runCatching { ime.currentInputStarted }.getOrDefault(false)) {
                runCatching { ime.currentInputConnection }.getOrNull()
            } else null
            val inserted = connection?.let {
                runCatching { it.commitText(text, 1, null) }.isSuccess
            } == true
            if (inserted) {
                contentSerial++
                screen.invalidateCache()
                return true
            }
            L.w(TAG, "dictation: InputConnection failed or was unavailable; trying the focused accessibility field")
        }

        val node = rootInActiveWindow?.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT)
            ?: return false
        runCatching { node.refresh() }
        if (!node.isEditable || node.isPassword || EditorSecurity.isSensitiveInputType(
                node.inputType, node.hintText, node.contentDescription, node.viewIdResourceName,
                runCatching { node.labeledBy?.text }.getOrNull()
            )
        ) return false

        val existing = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
        val start = node.textSelectionStart.takeIf { it >= 0 }?.coerceIn(0, existing.length) ?: existing.length
        val end = node.textSelectionEnd.takeIf { it >= 0 }?.coerceIn(start, existing.length) ?: start
        val before = existing.take(start)
        val separator = if (
            before.isNotEmpty() && !before.last().isWhitespace() &&
            text.firstOrNull()?.isLetterOrDigit() == true
        ) " " else ""
        val insertedText = separator + text
        val updated = existing.substring(0, start) + insertedText + existing.substring(end)
        val args = android.os.Bundle().apply {
            putCharSequence(
                android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                updated
            )
        }
        val inserted = node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (inserted) {
            val caret = start + insertedText.length
            val selection = android.os.Bundle().apply {
                putInt(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, caret)
                putInt(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, caret)
            }
            node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_SELECTION, selection)
            contentSerial++
            screen.invalidateCache()
        }
        return inserted
    }

    /**
     * Detect a currently focused, non-sensitive editor. When one is active, spoken words are
     * treated as dictation even if the explicit Dictation Mode switch is off.
     */
    private fun hasSafeFocusedTextEditor(): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val ime = inputMethod ?: return@runCatching false
            val info = ime.currentInputEditorInfo ?: return@runCatching false
            if (!ime.currentInputStarted) return@runCatching false
            !EditorSecurity.isSensitiveInputType(
                info.inputType, info.hintText, info.label, info.fieldName
            )
        } else {
            val node = rootInActiveWindow?.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT)
                ?: return@runCatching false
            runCatching { node.refresh() }
            node.isEditable && !node.isPassword && !EditorSecurity.isSensitiveInputType(
                node.inputType, node.hintText, node.contentDescription, node.viewIdResourceName,
                runCatching { node.labeledBy?.text }.getOrNull()
            )
        }
    }.getOrDefault(false)

    // Voice.Listener
    override fun onSpeechStart() {
        if (wakeAsrActive || wakeGreetingActive) return
        if (prefs.dictationModeEnabled) return
        agent.onSpeechStart()
    }

    override fun onSpeech(text: String, final: Boolean, nearField: Boolean) {
        // An explicit, short Send command must reach the phone-action router even while a
        // composer owns focus. Ordinary speech remains dictation and never submits by itself.
        val explicitSendCommand = final && Safety.isSendActionCommand(text)
        if (explicitSendCommand) agent.noteExplicitSendIntent(text)
        val focusedEditor = !explicitSendCommand && !prefs.dictationModeEnabled && hasSafeFocusedTextEditor()
        if (!explicitSendCommand && (prefs.dictationModeEnabled || focusedEditor)) {
            if (final && text.isNotBlank()) {
                if (typeDictationText(text)) {
                    L.i(TAG, "dictation: inserted final speech into focused editor")
                } else {
                    L.i(TAG, "dictation skipped: focused editor is no longer available")
                    val notice = if (prefs.dictationModeEnabled) {
                        "Tap a message or text field first"
                    } else {
                        "Could not type into the focused text field"
                    }
                    Toast.makeText(this, notice, Toast.LENGTH_SHORT).show()
                }
            }
            return
        }
        // If the OEM Live PCM capture fails, Android SpeechRecognizer becomes the sole mic owner.
        // Send its completed transcript into the same Live conversation instead of the planner.
        if (liveTextFallbackActive) {
            if (final && text.isNotBlank()) {
                if (explicitSendCommand) agent.onSpeech(text, final = true, nearField = nearField)
                else agent.liveClient?.sendText(text)
            }
            return
        }
        agent.onSpeech(text, final, nearField)
    }



    override fun onLevel(rms: Float) {
        if (!wakeAsrActive) {
            overlay.level(rms)
            MainActivity.updateVoiceLevel(rms)
        }
    }

    override fun onAssistantSpeaking(speaking: Boolean) {
        overlay.voiceActivity(speaking)
        MainActivity.updateVoiceActivity(voice.listening, speaking)
    }

    override fun onAssistantAudioLevel(level: Float) {
        overlay.level(level)
        MainActivity.updateVoiceLevel(level)
    }

    override fun onSpeechEnd() {
        if (!wakeAsrActive && overlay.state == AgentState.HEARING) overlay.state(AgentState.FINISHING)
    }

    override fun onListening(on: Boolean, followUp: Boolean) {
        voiceSessionActive = on
        MainActivity.updateVoiceActivity(on, voice.tts.speaking)
        if (!sessionOn || agent.busy || agent.waiting || memory.isRecording || wakeGreetingActive) return
        if (wakeAsrActive) {
            overlay.state(AgentState.WAKE)
        } else if (on) {
            overlay.state(if (followUp) AgentState.FOLLOW_UP else AgentState.LISTENING)
        } else if (prefs.micMode == "wake") {
            armWakeIfEnabled()
        } else {
            overlay.state(AgentState.IDLE)
        }
    }
    override fun onVoiceProblem(message: String) { overlay.agentText(message, 7000) }

    private val debug = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val relisten = intent.hasExtra("provider") || intent.hasExtra("mic_mode") || intent.hasExtra("live_model") || intent.hasExtra("openai_realtime_model") || intent.hasExtra("language_mode") || intent.hasExtra("app_language")
            intent.getStringExtra("app_language")?.let { prefs.appLanguage = it }
            intent.getStringExtra("provider")?.let { prefs.provider = it }
            intent.getStringExtra("mic_mode")?.let { prefs.micMode = it }
            intent.getStringExtra("language_mode")?.let { prefs.languageMode = it }
            intent.getStringExtra("live_model")?.let { prefs.geminiLiveModel = it }
            intent.getStringExtra("openai_realtime_model")?.let { prefs.openaiRealtimeModel = it }
            intent.getStringExtra("chatgpt_effort")?.let { prefs.setChatGptEffort(prefs.chatGptModel, it) }
            intent.getStringExtra("while_busy")?.let { prefs.whileBusy = it }
            intent.getStringExtra("live_mic")?.let { prefs.liveMicSource = it }
            intent.getStringExtra("tts_mode")?.let { prefs.ttsMode = it }
            intent.getStringExtra("model")?.let {
                when (prefs.provider) {
                    "deepseek" -> prefs.deepseekModel = it
                    "chatgpt" -> prefs.chatGptModel = it
                    "gemini_flash" -> prefs.geminiFlashModel = it
                    "gemini_live" -> prefs.geminiLiveModel = it
                    "openai_realtime" -> prefs.openaiRealtimeModel = it
                    else -> prefs.claudeModel = it
                }
            }
            intent.getStringExtra("bridge")?.let { prefs.bridgeUrl = it }
            intent.getStringExtra("deepseek_key")?.let { prefs.deepseekKey = it; L.i(TAG, "DeepSeek key saved") }
            intent.getStringExtra("gemini_key")?.let { prefs.geminiKey = it; L.i(TAG, "Gemini key saved") }
            intent.getStringExtra("openai_key")?.let { prefs.openaiKey = it; L.i(TAG, "OpenAI key saved") }
            intent.getStringExtra("languages")?.let { prefs.languages = it }
            intent.getStringExtra("stt")?.let { prefs.sttEngine = it }
            intent.getStringExtra("stt_model")?.let { prefs.sttModel = it }
            intent.getStringExtra("pause_ms")?.toIntOrNull()?.let { prefs.pauseMs = it }
            intent.getStringExtra("effort")?.let { prefs.claudeEffort = it }
            intent.getStringExtra("screenshots")?.let { prefs.screenshots = it }
            if (intent.hasExtra("speak")) prefs.speakReplies = intent.getBooleanExtra("speak", false)
            if (intent.hasExtra("yolo_mode")) prefs.yoloMode = intent.getBooleanExtra("yolo_mode", false)
            if (relisten || intent.hasExtra("yolo_mode")) applySettings()
            when (intent.getStringExtra("session")) {
                "start" -> startSession(listenNow = false)
                "listen" -> startSession(listenNow = true)
                "end" -> endSession("debug", intent.getStringExtra("notice"))
            }
            // Runs one device command, such as: key "backspace". It needs no AI account.
            intent.getStringExtra("cmd")?.let { line ->
                scope.launch {
                    val cmd = Grammar.parse(line)
                    val result = cmd?.let { executor.run(it, screen.tree(forceFresh = true)) }
                    L.i(TAG, "cmd [$line] -> ${result?.let { "${it.ok}: ${it.note}" } ?: "not a command"}")
                }
            }
            // Takes two pictures in a row, because old Android versions limit how often that works.
            if (intent.getBooleanExtra("shots", false)) scope.launch {
                repeat(2) {
                    val t0 = SystemClock.uptimeMillis()
                    val image = screen.captureClean()
                    L.i(TAG, "shot ${it + 1}: ${image?.length ?: 0} chars in ${SystemClock.uptimeMillis() - t0} ms")
                }
            }
            if (intent.getBooleanExtra("dump", false)) scope.launch {
                val t0 = SystemClock.uptimeMillis()
                val obs = screen.tree()
                L.i(TAG, "tree in ${SystemClock.uptimeMillis() - t0} ms, app ${obs.app} (${obs.pkg})\n${obs.describe()}")
            }
            intent.getStringExtra("partial")?.let { agent.onSpeech(it, false, true) }
            intent.getStringExtra("say")?.let { agent.onSpeech(it, true, true) }
            intent.getStringExtra("task")?.let { if (!sessionOn) startSession(listenNow = false); agent.handle(it) }
            if (intent.getBooleanExtra("stop", false)) agent.stopTask(spoken = false)
            // Speech-to-text test without a voice. "stt_pcm" logs the text only. "stt_pcm_run" also runs the request.
            intent.getStringExtra("stt_pcm")?.let { path -> wake.stop(); voice.testPcm(java.io.File(path), dry = true) }
            intent.getStringExtra("stt_pcm_next")?.let { path -> voice.testPcmNext(java.io.File(path)) }
            intent.getStringExtra("stt_pcm_run")?.let { path ->
                if (!sessionOn) startSession(listenNow = false)
                wake.stop()
                voice.testPcm(java.io.File(path), dry = false)
            }
            intent.getStringExtra("wake_pcm")?.let { path ->
                scope.launch(Dispatchers.IO) { L.i(TAG, "WakeWord PCM test: ${wake.testPcmFile(path)}") }
            }
        }
    }

    companion object {
        const val TAG = "PhoneDive"
        const val DEBUG_ACTION = "app.phonedive.DEBUG"
        const val RESUME_WINDOW_MS = 15 * 60_000L
        @Volatile var instance: AgentService? = null
        @Volatile var onStateChanged: (() -> Unit)? = null
        @Volatile var lastFault: SessionFault? = null

        fun recordFault(provider: String, message: String) {
            lastFault = SessionFault.classify(provider, message)
            onStateChanged?.invoke()
        }

        fun clearFault() {
            if (lastFault != null) {
                lastFault = null
                onStateChanged?.invoke()
            }
        }
    }
}
