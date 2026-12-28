package app.phonedive

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService

/**
 * Android Default Digital Assistant (RoleManager.ROLE_ASSISTANT).
 *
 * When selected by the user, Android keeps this service available for assistant invocation.
 * PhoneDive uses Android speech recognition in that role to listen for "Hey Nova". This is a
 * software recognizer (not a privileged DSP hotword model), so availability and battery use
 * depend on the device speech service and microphone policy.
 */
class PhoneDiveVoiceInteractionService : VoiceInteractionService() {
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    @Volatile private var listenerStarted = false
    @Volatile private var shuttingDown = false
    private var lastInvocationAt = 0L

    private val retryListener = Runnable { startNovaListener() }

    private val recognition = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            L.i(TAG, "Hey Nova assistant recognizer ready")
        }
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onError(error: Int) {
            listenerStarted = false
            if (!shuttingDown) {
                val delay = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 900L else 450L
                L.i(TAG, "Hey Nova recognizer recoverable error=$error; retrying")
                scheduleRetry(delay)
            }
        }
        override fun onResults(results: Bundle?) {
            listenerStarted = false
            val phrases = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            val command = phrases.asSequence().mapNotNull(WakePhrase::extractCommand).firstOrNull()
            if (command != null && SystemClock.elapsedRealtime() - lastInvocationAt > WAKE_COOLDOWN_MS) {
                lastInvocationAt = SystemClock.elapsedRealtime()
                L.i(TAG, "Hey Nova phrase recognized; showing assistant session")
                pendingWakeCommand = command
                pauseNovaListener()
                showSession(Bundle(), VoiceInteractionSession.SHOW_WITH_ASSIST)
                scheduleRetry(2_000L)
            } else {
                scheduleRetry(250L)
            }
        }
        override fun onPartialResults(partialResults: Bundle?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    override fun onReady() {
        super.onReady()
        shuttingDown = false
        instance = this
        L.i(TAG, "Default Assistant ready; enabling Hey Nova standby")
        startMicrophoneForegroundService()
        scheduleRetry(650L)
    }

    /** Starts the visible microphone foreground service before opening the standby recognizer. */
    private fun startMicrophoneForegroundService() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            L.i(TAG, "Hey Nova standby needs microphone permission")
            return
        }
        runCatching {
            val intent = Intent(this, VoiceService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
            else startService(intent)
        }.onFailure { L.w(TAG, "Hey Nova microphone service could not start: ${it.message}") }
    }

    fun startNovaListener() {
        if (shuttingDown || listenerStarted ||
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            L.w(TAG, "Hey Nova unavailable: no Android speech recognition service")
            return
        }
        startMicrophoneForegroundService()
        val engine = recognizer ?: runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
            } else {
                SpeechRecognizer.createSpeechRecognizer(this)
            }
        }.getOrNull()?.also {
            it.setRecognitionListener(recognition)
            recognizer = it
        } ?: run {
            scheduleRetry(1_500L)
            return
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        }
        listenerStarted = true
        runCatching { engine.startListening(intent) }
            .onFailure {
                listenerStarted = false
                L.w(TAG, "Hey Nova startListening failed: ${it.message}")
                scheduleRetry(1_000L)
            }
    }

    fun pauseNovaListener() {
        main.removeCallbacks(retryListener)
        listenerStarted = false
        runCatching { recognizer?.cancel() }
    }

    private fun scheduleRetry(delayMs: Long) {
        if (shuttingDown) return
        main.removeCallbacks(retryListener)
        main.postDelayed(retryListener, delayMs)
    }

    fun shutdownNovaListener() {
        shuttingDown = true
        main.removeCallbacks(retryListener)
        listenerStarted = false
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    override fun onShutdown() {
        shutdownNovaListener()
        if (instance === this) instance = null
        if (AgentService.instance?.sessionOn != true) {
            runCatching { stopService(Intent(this, VoiceService::class.java)) }
        }
        super.onShutdown()
    }

    override fun onDestroy() {
        shutdownNovaListener()
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PhoneDive"
        private const val WAKE_COOLDOWN_MS = 2_200L
        @Volatile var instance: PhoneDiveVoiceInteractionService? = null
            private set
        @Volatile private var pendingWakeCommand: String? = null

        fun consumePendingWakeCommand(): String? {
            val value = pendingWakeCommand
            pendingWakeCommand = null
            return value
        }
    }
}

class PhoneDiveAssistSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = PhoneDiveAssistSession(this)
}

class PhoneDiveAssistSession(context: Context) : VoiceInteractionSession(context) {
    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val wakeCommand = PhoneDiveVoiceInteractionService.consumePendingWakeCommand()
        val svc = AgentService.instance
        if (svc != null) {
            svc.startSession(listenNow = true)
            if (svc.agent.busy || svc.agent.waiting) {
                PhoneDiveVoiceInteractionService.instance?.startNovaListener()
            } else {
                svc.onExternalWake(wakeCommand.orEmpty())
            }
        } else {
            val launch = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (!wakeCommand.isNullOrBlank()) launch.putExtra(MainActivity.EXTRA_WAKE_COMMAND, wakeCommand)
            context.startActivity(launch)
        }
        hide()
    }
}
