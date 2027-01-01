package app.phonedive

import android.content.Context
import android.util.Log
import android.widget.FrameLayout
import ai.spatialreal.android.facade.AvatarSession
import ai.spatialreal.android.facade.AvatarSessionOptions
import ai.spatialreal.android.facade.LogLevelName
import ai.spatialreal.android.facade.SessionAudioFormat
import ai.spatialreal.android.facade.SpatialReal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Owns the SpatialReal SDK-mode avatar shown by MainActivity.
 *
 * The app's existing Gemini Live model remains the brain. Its 24 kHz mono PCM16 output
 * is forwarded to SpatialReal only while the avatar session is live; otherwise audio
 * continues through the existing local AudioTrack path.
 */
internal class SpatialRealAvatarController(
    context: Context,
    private val container: FrameLayout,
    private val accessKey: () -> String?,
    private val onReady: (Boolean) -> Unit,
    private val onError: (String) -> Unit,
) {
    companion object {
        const val APP_ID = "app_my9pu9xt_1o11nni"
        const val AVATAR_ID = "94a60c13-e835-4bde-aa93-00a1cf178dcd"
        private const val AUDIO_SAMPLE_RATE = 24000
        private const val TAG = "SpatialRealAvatar"
    }

    private data class AudioPacket(val bytes: ByteArray, val end: Boolean)

    private val appContext = context.applicationContext
    private val tokenUrl = BuildConfig.SPATIALREAL_TOKEN_URL.trim()
    private val spatialRealApiBaseUrl = BuildConfig.SPATIALREAL_API_BASE_URL.trim()
    private val spatialReal = createSpatialRealClient()

    /**
     * The beta13 artifact exposes the endpoint settings as the fourth constructor
     * parameter, although its generated facade package does not export Endpoints
     * as a directly importable Kotlin symbol. Resolve that public constructor type
     * from the installed SDK so the API origin can still be overridden safely.
     */
    private fun createSpatialRealClient(): SpatialReal {
        val ctor = SpatialReal::class.java.constructors.firstOrNull { candidate ->
            val p = candidate.parameterTypes
            p.size == 5 && p[0] == Context::class.java && p[1] == String::class.java
        } ?: throw IllegalStateException("SpatialReal SDK endpoint configuration is unavailable")

        val endpointType = ctor.parameterTypes[3]
        val endpointCtor = endpointType.getConstructor(
            String::class.java, String::class.java, String::class.java, String::class.java,
        )
        val endpointConfig = endpointCtor.newInstance(spatialRealApiBaseUrl, "", "", "")
        return ctor.newInstance(
            appContext, APP_ID, "us-west", endpointConfig, LogLevelName.WARNING,
        ) as SpatialReal
    }
    private val lifecycleScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleMutex = Mutex()
    private val audioQueue = Channel<AudioPacket>(capacity = 64)

    @Volatile private var session: AvatarSession? = null
    @Volatile private var live = false
    @Volatile private var wantedLive = false
    @Volatile private var disposed = false
    @Volatile private var failed = false

    init {
        audioScope.launch {
            for (packet in audioQueue) {
                val target = session ?: continue
                if (!live) continue
                try {
                    target.send(packet.bytes, end = packet.end)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    live = false
                    Log.w(TAG, "Avatar audio send failed", error)
                    lifecycleScope.launch {
                        if (!disposed) {
                            onReady(false)
                            onError("SpatialReal audio: ${error.message ?: "send failed"}")
                        }
                    }
                }
            }
        }
    }

    /** Load the idle avatar after the container has been attached and measured. */
    fun initialize() {
        if (disposed || failed || tokenUrl.isBlank()) return
        if (!container.isAttachedToWindow || container.width <= 0 || container.height <= 0) {
            val listener = object : android.view.View.OnLayoutChangeListener {
                override fun onLayoutChange(
                    view: android.view.View,
                    left: Int, top: Int, right: Int, bottom: Int,
                    oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int,
                ) {
                    if (view.isAttachedToWindow && view.width > 0 && view.height > 0) {
                        container.removeOnLayoutChangeListener(this)
                        initialize()
                    }
                }
            }
            container.addOnLayoutChangeListener(listener)
            return
        }
        lifecycleScope.launch {
            lifecycleMutex.withLock {
                createSessionLocked()
            }
        }
    }

    /** Start billing only while the user's voice session is active in the foreground. */
    fun setActive(active: Boolean) {
        wantedLive = active
        if (disposed || failed || tokenUrl.isBlank()) return
        lifecycleScope.launch {
            lifecycleMutex.withLock {
                if (disposed) return@withLock
                if (wantedLive) {
                    createSessionLocked()
                    val current = session ?: return@withLock
                    if (wantedLive && !live) {
                        startSessionLocked(current)
                    }
                } else {
                    if (live) {
                        live = false
                        clearQueuedAudio()
                        session?.end()
                    }
                }
            }
        }
    }

    private suspend fun createSessionLocked() {
        if (disposed || session != null || tokenUrl.isBlank()) return
        try {
            require(tokenUrl.startsWith("https://")) {
                "SPATIALREAL_TOKEN_URL must be an HTTPS URL"
            }
            require(spatialRealApiBaseUrl.startsWith("https://") && !spatialRealApiBaseUrl.endsWith("/")) {
                "SPATIALREAL_API_BASE_URL must be an HTTPS origin without a trailing slash"
            }
            val token = fetchSessionToken()
            val created = spatialReal.createSession(
                AvatarSessionOptions(
                    avatarId = AVATAR_ID,
                    credential = token,
                    container = container,
                    audioFormat = SessionAudioFormat.pcm16(AUDIO_SAMPLE_RATE),
                    refreshCredential = { fetchSessionToken() },
                    background = false,
                    telemetry = false,
                )
            )
            created.onError { error ->
                live = false
                failed = true
                failed = true
                lifecycleScope.launch {
                    if (!disposed) {
                        onReady(false)
                        onError("SpatialReal ${error.code}: ${error.message}")
                    }
                }
            }
            session = created
            onReady(true)
            Log.i(TAG, "SpatialReal avatar is ready")
            if (wantedLive && !disposed) {
                startSessionLocked(created, token)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            live = false
            failed = true
            Log.w(TAG, "Could not load SpatialReal avatar", error)
            onReady(false)
            onError("SpatialReal setup: ${error.message ?: "could not load avatar"}")
        }
    }

    private suspend fun startSessionLocked(target: AvatarSession, credential: String? = null) {
        try {
            // An SDK session can be ended and started again later. Mint a fresh token
            // for each new start instead of reusing a token that may have expired.
            target.start(credential ?: fetchSessionToken())
            live = true
            onReady(true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            live = false
            failed = true
            Log.w(TAG, "Could not start SpatialReal avatar session", error)
            onReady(false)
            onError("SpatialReal start: ${error.message ?: "could not start session"}")
        }
    }

    private suspend fun fetchSessionToken(): String = withContext(Dispatchers.IO) {
        val gate = accessKey()?.takeIf { it.length >= 32 }
            ?: throw IllegalStateException("SpatialReal device access key is not configured")
        val request = Request.Builder()
            .url(tokenUrl)
            .header("Authorization", "Bearer $gate")
            .post("{}".toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        Http.auth.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            val payload = runCatching { JSONObject(raw) }.getOrNull()
            if (!response.isSuccessful) {
                val reason = payload?.optString("error")?.takeIf { it.isNotBlank() }
                val upstream = payload?.optInt("upstream_status", 0)?.takeIf { it > 0 }
                val detail = buildString {
                    append(reason ?: "Token server request failed")
                    if (upstream != null) append(" (SpatialReal HTTP $upstream)")
                }
                throw IllegalStateException("$detail; token endpoint HTTP ${response.code}")
            }
            payload?.optString("session_token")?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Token response has no session_token")
        }
    }

    /** Called from GeminiLive's single ordered audio playback thread. */
    fun sendAudio(bytes: ByteArray): Boolean {
        if (!live || disposed || bytes.isEmpty() || bytes.size % 2 != 0) return false
        return audioQueue.trySend(AudioPacket(bytes.copyOf(), end = false)).isSuccess
    }

    fun endTurn() {
        if (!live || disposed) return
        audioQueue.trySend(AudioPacket(ByteArray(0), end = true))
    }

    fun interrupt() {
        if (!live || disposed) return
        clearQueuedAudio()
        runCatching { session?.interrupt() }
    }

    private fun clearQueuedAudio() {
        while (audioQueue.tryReceive().isSuccess) Unit
    }

    fun close() {
        if (disposed) return
        disposed = true
        wantedLive = false
        live = false
        audioQueue.close()
        audioScope.cancel()
        lifecycleScope.launch {
            lifecycleMutex.withLock {
                runCatching { session?.dispose() }
                session = null
            }
            lifecycleScope.cancel()
        }
    }
}
