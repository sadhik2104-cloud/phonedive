package app.phonedive

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Optional YOLO11n COCO weights, downloaded only after the user taps the model button. */
object Yolo11ModelStore {
    const val DISPLAY_SIZE = "about 11 MB"
    const val LICENSE = "AGPL-3.0"
    private const val FILE_NAME = "yolo11n.onnx"
    private const val MODEL_URL =
        "https://huggingface.co/unileon-robotics/YOLO11-ONNX/resolve/main/yolo11n.onnx"
    private const val EXPECTED_SHA256 =
        "baeb4c1d6f3bb460689823cc2d40daa31e6156f2517fcd48aab0db9490d9f4e5"
    private const val MAX_MODEL_BYTES = 50L * 1024L * 1024L

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(4, TimeUnit.MINUTES)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun modelFile(context: Context): File =
        File(File(context.filesDir, "object_detection"), FILE_NAME)

    fun isInstalled(context: Context): Boolean = isValid(modelFile(context))

    fun ensureDownloaded(
        context: Context,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): File {
        val target = modelFile(context)
        if (isValid(target)) return target
        target.parentFile?.mkdirs()
        val partial = File(target.parentFile, "$FILE_NAME.part")
        partial.delete()

        try {
            val request = Request.Builder()
                .url(MODEL_URL)
                .header("User-Agent", "SADHIK-JARVIS-Android")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("YOLO11n download failed: HTTP ${D}{response.code}")
                }
                val body = response.body ?: throw IllegalStateException("YOLO11n download was empty.")
                val declaredLength = body.contentLength().takeIf { it > 0L } ?: -1L
                if (declaredLength > MAX_MODEL_BYTES) {
                    throw IllegalStateException("YOLO11n file is larger than the allowed model size.")
                }
                body.byteStream().use { input ->
                    FileOutputStream(partial).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var downloaded = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            downloaded += count
                            if (downloaded > MAX_MODEL_BYTES) {
                                throw IllegalStateException("YOLO11n download exceeded the size limit.")
                            }
                            output.write(buffer, 0, count)
                            onProgress(downloaded, declaredLength)
                        }
                        output.fd.sync()
                    }
                }
            }
            check(isValid(partial)) {
                "YOLO11n SHA-256 verification failed. The model was not installed."
            }
            if (target.exists()) target.delete()
            check(partial.renameTo(target)) {
                "Could not save YOLO11n. Check phone storage and retry."
            }
            return target
        } catch (error: Throwable) {
            partial.delete()
            throw error
        }
    }

    private fun isValid(file: File): Boolean {
        if (!file.isFile || file.length() !in 1L..MAX_MODEL_BYTES) return false
        return runCatching { sha256(file) == EXPECTED_SHA256 }.getOrDefault(false)
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
