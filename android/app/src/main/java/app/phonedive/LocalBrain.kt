package app.phonedive

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.Contents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * Optional on-device text model for short, read-only offline answers.
 * It is deliberately not used for screen automation, camera vision, or web research.
 */
object LocalBrain {
    const val MODEL_SIZE_LABEL = "about 347 MB"
    private const val MODEL_FILE = "qwen3_0.6b_nothink_q4_block32_ekv1280.litertlm"
    private const val MODEL_URL =
        "https://huggingface.co/litert-community/Qwen3-0.6B-int4/resolve/main/$MODEL_FILE"
    private const val MIN_MODEL_BYTES = 300_000_000L
    // 4 GB-class phones can run this 0.6B INT4 model when enough RAM is free.
    // Android-reported physical RAM excludes vendor/kernel reservations; ignore RAM expansion.
    private const val MIN_TOTAL_RAM = 3_200L * 1024L * 1024L
    private const val MIN_AVAILABLE_RAM = 1_200_000_000L

    private val modelMutex = Mutex()
    private val downloadClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.MINUTES)
            .retryOnConnectionFailure(true)
            .build()
    }

    @Volatile private var engine: Engine? = null
    @Volatile private var enginePath: String? = null

    fun modelFile(context: Context): File =
        File(File(context.filesDir, "offline_brain"), MODEL_FILE)

    fun isInstalled(context: Context): Boolean {
        val file = modelFile(context)
        return file.isFile && file.length() >= MIN_MODEL_BYTES
    }

    /** Avoid loading a 0.6B model on low-memory phones. Physical RAM is checked, not RAM expansion. */
    fun deviceSupported(context: Context): Boolean {
        val am = context.getSystemService(ActivityManager::class.java) ?: return false
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.totalMem >= MIN_TOTAL_RAM
    }

    suspend fun download(context: Context, onProgress: (Long, Long) -> Unit): File =
        withContext(Dispatchers.IO) {
            require(deviceSupported(context)) {
                "This phone has less than 4 GB physical RAM reported by Android. Local Brain download is disabled to protect stability."
            }
            val target = modelFile(context)
            if (isInstalled(context)) return@withContext target
            target.parentFile?.mkdirs()
            val part = File(target.parentFile, target.name + ".part")
            part.delete()

            val request = Request.Builder().url(MODEL_URL).get().build()
            downloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Model download failed: HTTP ${response.code}")
                }
                val body = response.body ?: throw IllegalStateException("Empty model download.")
                val total = body.contentLength()
                body.byteStream().use { input ->
                    FileOutputStream(part).use { output ->
                        val buffer = ByteArray(128 * 1024)
                        var done = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            done += read
                            onProgress(done, total)
                        }
                        output.fd.sync()
                        if (done < MIN_MODEL_BYTES) {
                            throw IllegalStateException("Downloaded model is incomplete (${done / 1_000_000} MB).")
                        }
                    }
                }
            }
            if (target.exists()) target.delete()
            check(part.renameTo(target)) {
                "Could not finalise the downloaded model. Please check free storage and try again."
            }
            target
        }.also {
            // A successful file is retained. A partial file is removed by the caller's retry.
        }

    private fun ensureAvailableMemory(context: Context) {
        val am = context.getSystemService(ActivityManager::class.java)
            ?: throw IllegalStateException("Android memory manager is unavailable.")
        val mem = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mem)
        if (mem.lowMemory || mem.availMem < MIN_AVAILABLE_RAM) {
            throw IllegalStateException("Close background apps to free at least 1.2 GB RAM, then try Offline Brain again.")
        }
    }

    /** Reuse one initialized engine; warming moves the expensive first-load cost out of the first question. */
    private fun ensureEngine(context: Context, file: File): Engine {
        engine?.takeIf { enginePath == file.absolutePath }?.let { return it }
        runCatching { engine?.close() }
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val created = Engine(
            EngineConfig(
                modelPath = file.absolutePath,
                backend = Backend.CPU(threadCount = threads),
                cacheDir = File(context.cacheDir, "offline_brain_cache").absolutePath,
            )
        )
        try {
            created.initialize()
            enginePath = file.absolutePath
            engine = created
            return created
        } catch (error: Throwable) {
            runCatching { created.close() }
            throw error
        }
    }

    /** Load the model in the background after the voice session starts, not during app launch. */
    suspend fun warm(context: Context) {
        require(isInstalled(context)) { "Offline Brain model is not downloaded yet." }
        require(deviceSupported(context)) { "This phone does not have enough physical RAM for Local Brain." }
        modelMutex.withLock {
            withContext(Dispatchers.IO) {
                ensureAvailableMemory(context)
                ensureEngine(context, modelFile(context))
            }
        }
    }

    suspend fun answer(context: Context, turn: Turn, onText: (String) -> Unit) {
        require(isInstalled(context)) { "Offline Brain model is not downloaded yet." }
        require(deviceSupported(context)) { "This phone does not have enough physical RAM for Local Brain." }

        modelMutex.withLock {
            withContext(Dispatchers.IO) {
                val file = modelFile(context)
                ensureAvailableMemory(context)
                val activeEngine = ensureEngine(context, file)
                val conversation = activeEngine.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(turn.system),
                        samplerConfig = SamplerConfig(topK = 40, topP = 0.9, temperature = 0.55),
                        maxOutputToken = 180,
                    )
                )
                try {
                    conversation.sendMessageAsync(turn.text).collect { message ->
                        coroutineContext.ensureActive()
                        val chunk = message.contents.toString()
                        if (chunk.isNotEmpty()) onText(chunk)
                    }
                } finally {
                    runCatching { conversation.close() }
                }
            }
        }
    }

    suspend fun release() = modelMutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching { engine?.close() }
            engine = null
            enginePath = null
        }
    }
}

/** Explicit voice prefix to invoke offline Q&A even while internet is available. */
internal object LocalBrainVoiceCommand {
    private val prefix = Regex(
        """^(?:hey\s+)?(?:please\s+)?(?:ask\s+)?(?:the\s+)?(?:local|offline)\s+brain(?:\s+ai)?(?:\s+please)?(?:\s*[, :\-]\s*|\s+)(.+)$""",
        RegexOption.IGNORE_CASE
    )

    fun parse(raw: String): String? =
        prefix.matchEntire(raw.trim())?.groupValues?.getOrNull(1)
            ?.trim()
            ?.takeIf { it.length in 2..1200 }
}

class LocalBrainPlanner(private val context: Context) : Planner {
    override val name: String = "local-qwen3-0.6b"

    override suspend fun stream(turn: Turn, onText: (String) -> Unit) {
        require(turn.image == null) { "Offline Brain currently supports text questions only." }
        LocalBrain.answer(context, turn, onText)
    }
}

/** Conservative connectivity gate. Unvalidated or very low reported bandwidth uses offline answers. */
object NetworkHealth {
    fun cloudIsUsable(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        if (!caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            !caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        ) return false
        val down = caps.linkDownstreamBandwidthKbps
        val up = caps.linkUpstreamBandwidthKbps
        (down <= 0 || down >= 512) && (up <= 0 || up >= 128)
    }.getOrDefault(false)
}
