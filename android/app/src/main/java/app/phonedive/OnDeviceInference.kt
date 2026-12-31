package app.phonedive

import android.os.Build
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.util.concurrent.ConcurrentHashMap

/**
 * Best-effort Android neural acceleration for the app's existing ONNX wake-word and VAD models.
 * NNAPI can route supported operators to the device's NPU/GPU/accelerator; unsupported operators
 * and unsupported devices fall back to the ONNX Runtime CPU execution provider.
 */
object OnDeviceInference {
    private val selectedProviders = ConcurrentHashMap<String, String>()

    fun providerFor(modelName: String): String =
        selectedProviders[modelName] ?: "ONNX Runtime"

    fun createSession(
        environment: OrtEnvironment,
        model: ByteArray,
        modelName: String,
        intraOpThreads: Int,
    ): OrtSession {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val accelerated = newOptions(intraOpThreads)
            try {
                accelerated.addNnapi()
                val session = environment.createSession(model, accelerated)
                selectedProviders[modelName] = "NNAPI auto"
                L.i("OnDeviceAI", "$modelName: Android NNAPI execution provider attached")
                return session
            } catch (error: Exception) {
                selectedProviders[modelName] = "CPU fallback"
                L.w("OnDeviceAI", "$modelName: NNAPI unavailable for this model/device; using CPU (${error.message})")
            } finally {
                runCatching { accelerated.close() }
            }
        }
        val cpu = newOptions(intraOpThreads)
        return try {
            environment.createSession(model, cpu).also {
                selectedProviders[modelName] = "CPU"
                L.i("OnDeviceAI", "$modelName: CPU fallback session ready")
            }
        } finally {
            runCatching { cpu.close() }
        }
    }

    private fun newOptions(threads: Int) = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(threads.coerceIn(1, 4))
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
    }
}
