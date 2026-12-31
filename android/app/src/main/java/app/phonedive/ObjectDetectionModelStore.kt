package app.phonedive

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Downloads Google's public MediaPipe EfficientDet-Lite0 INT8 COCO model once.
 * The file is kept in the app-private files directory and SHA-256 verified before use.
 */
object ObjectDetectionModelStore {
    const val MODEL_SIZE_LABEL = "4.6 MB"
    private const val FILE_NAME = "efficientdet_lite0_int8.tflite"
    private const val MODEL_URL =
        "https://storage.googleapis.com/mediapipe-models/object_detector/efficientdet_lite0/int8/1/efficientdet_lite0.tflite"
    private const val EXPECTED_BYTES = 4_602_795L
    private const val EXPECTED_SHA256 =
        "0720bf247bd76e6594ea28fa9c6f7c5242be774818997dbbeffc4da460c723bb"

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(3, TimeUnit.MINUTES)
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
                    throw IllegalStateException("Object model download failed: HTTP " + response.code)
                }
                val body = response.body ?: throw IllegalStateException("Object model download was empty.")
                body.byteStream().use { input ->
                    FileOutputStream(partial).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var downloaded = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            downloaded += count
                            onProgress(downloaded, EXPECTED_BYTES)
                        }
                        output.fd.sync()
                    }
                }
            }

            check(isValid(partial)) {
                "Object model integrity check failed. Please retry the download."
            }
            if (target.exists()) target.delete()
            check(partial.renameTo(target)) {
                "Could not save the object model. Check phone storage and retry."
            }
            return target
        } catch (error: Throwable) {
            partial.delete()
            throw error
        }
    }

    private fun isValid(file: File): Boolean {
        if (!file.isFile || file.length() != EXPECTED_BYTES) return false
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
