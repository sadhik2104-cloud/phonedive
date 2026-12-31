package app.phonedive

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.util.Size
import android.provider.Settings
import android.view.Gravity
import android.view.Surface
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import java.io.ByteArrayOutputStream
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Private, on-device object detection. Camera frames are processed in memory and are not saved.
 * A single screen frame is shared with the configured AI only after the user taps ASK JARVIS.
 */
class CameraVisionActivity : ComponentActivity() {
    private lateinit var preview: PreviewView
    private lateinit var status: TextView
    private lateinit var results: TextView
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var retryButton: TextView
    private lateinit var lensButton: TextView
    private lateinit var askButton: TextView
    private var cameraProvider: ProcessCameraProvider? = null
    private var analysisUseCase: ImageAnalysis? = null
    private var currentLensFront = false
    private var bindGeneration = 0
    private var bindingInProgress = false
    private var analysisAttached = false
    @Volatile private var detectorUnavailable = false
    private var lastCameraFrameAtMs = 0L
    private var lastAutoReconnectAtMs = 0L
    private var lastCameraFrameEncodedAt = 0L
    private var lastDetectionStartedAt = 0L
    private val mainHandler = Handler(Looper.getMainLooper())
    private val frameWatchdog = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed ||
                !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
            ) return
            val now = SystemClock.elapsedRealtime()
            val stalled = analysisAttached && now - lastCameraFrameAtMs > 3_000L
            if (stalled && !bindingInProgress && now - lastAutoReconnectAtMs > 5_000L) {
                lastAutoReconnectAtMs = now
                status.text = "Live camera feed stalled. Reconnecting…"
                L.w("CameraVision", "No CameraX analysis frame for ${now - lastCameraFrameAtMs} ms; rebinding camera")
                bindCamera()
            }
            mainHandler.postDelayed(this, 2_500L)
        }
    }
    private val processing = AtomicBoolean(false)
    private lateinit var modelExecutor: ExecutorService
    @Volatile private var objectDetector: ObjectDetector? = null
    private val detectorLoading = AtomicBoolean(false)
    private val objectPostProcessor = ObjectDetectionPostProcessor()

    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            bindCamera()
            ensureVoiceSession()
        } else showPermissionHelp()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyLightEdgeToEdge(this)
        cameraExecutor = Executors.newSingleThreadExecutor()
        modelExecutor = Executors.newSingleThreadExecutor()
        buildUi()
        preview.previewStreamState.observe(this) { streamState ->
            if (isFinishing || isDestroyed) return@observe
            when (streamState) {
                PreviewView.StreamState.STREAMING -> status.text = "CAMERA ACTIVE · On-device AI vision"
                PreviewView.StreamState.IDLE -> {
                    if (cameraProvider != null && !bindingInProgress) {
                        status.text = "Camera paused. Tap RETRY to reconnect."
                    }
                }
            }
        }
        if (!hasCameraPermission()) permissionRequest.launch(Manifest.permission.CAMERA)
        else status.text = "Camera ready. Starting live preview…"
    }

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(18.dp(), 28.dp(), 18.dp(), 18.dp())
            setBackgroundColor(DivePalette.SKY_SHEET)
        }
        root.addView(TextView(this).apply {
            text = "SADHIK JARVIS · LIVE CAMERA"
            textSize = 19f
            setTextColor(DivePalette.INK)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 8.dp() })
        status = TextView(this).apply {
            text = "Checking camera permission…"
            textSize = 13f
            setTextColor(DivePalette.SKY_CYAN)
            gravity = Gravity.CENTER
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 10.dp() })
        preview = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        root.addView(preview, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            bottomMargin = 8.dp()
        })
        results = TextView(this).apply {
            text = "Point the camera at everyday objects. Detected labels will appear here."
            textSize = 14f
            setTextColor(DivePalette.INK)
            gravity = Gravity.CENTER
            setPadding(10.dp(), 12.dp(), 10.dp(), 12.dp())
            maxLines = 5
        }
        root.addView(results, LinearLayout.LayoutParams(-1, -2))
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        retryButton = actionButton("RETRY") { retryCamera() }
        actionRow.addView(retryButton, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = 5.dp() })
        lensButton = actionButton("SWITCH CAMERA") { switchLens() }
        actionRow.addView(lensButton, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = 5.dp(); marginEnd = 5.dp() })
        actionRow.addView(actionButton("PERMISSIONS") { openAppSettings() }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = 5.dp() })
        root.addView(actionRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 6.dp() })
        askButton = actionButton("ASK JARVIS ABOUT THIS VIEW") { askJarvis() }
        root.addView(askButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8.dp() })
        root.addView(TextView(this).apply {
            text = "80 COMMON OBJECT CLASSES RUN ON-DEVICE · AI RECEIVES A FRAME ONLY WHEN YOU TAP ASK JARVIS"
            textSize = 10f
            setTextColor(DivePalette.DETAIL)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8.dp() })
        root.addView(actionButton("CLOSE") { finish() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 10.dp() })
        setContentView(root)
    }

    private fun actionButton(label: String, click: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 12f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(10.dp(), 13.dp(), 10.dp(), 13.dp())
        background = diveGradientPill(resources.displayMetrics.density, DivePalette.SKY_START, DivePalette.SKY_DEEP)
        setOnClickListener { click() }
    }

    private fun showPermissionHelp() {
        bindingInProgress = false
        retryButton.isEnabled = true
        lensButton.isEnabled = true
        status.text = "Camera permission is turned off."
        results.text = "Allow Camera access in Android App Settings, then tap RETRY."
        retryButton.text = "GRANT CAMERA"
        retryButton.setOnClickListener {
            if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
                permissionRequest.launch(Manifest.permission.CAMERA)
            } else {
                openAppSettings()
            }
        }
    }

    private fun retryCamera() {
        if (!hasCameraPermission()) {
            if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
                permissionRequest.launch(Manifest.permission.CAMERA)
            } else showPermissionHelp()
            return
        }
        detectorUnavailable = false
        objectPostProcessor.reset()
        prepareObjectDetector()
        bindCamera()
    }

    private fun switchLens() {
        currentLensFront = !currentLensFront
        detectorUnavailable = false
        objectPostProcessor.reset()
        bindCamera()
    }

    override fun onResume() {
        super.onResume()
        AgentService.instance?.setLiveCameraActive(true)
        if (!hasCameraPermission()) {
            if (::retryButton.isInitialized) showPermissionHelp()
        } else {
            ensureVoiceSession()
            prepareObjectDetector()
            // Wait until PreviewView is attached before binding CameraX. This avoids a stale
            // SurfaceProvider after returning from permission dialogs or another Activity.
            if (::preview.isInitialized) preview.post {
                if (!isFinishing && !isDestroyed && preview.windowToken != null && !bindingInProgress) {
                    bindCamera()
                    mainHandler.removeCallbacks(frameWatchdog)
                    mainHandler.postDelayed(frameWatchdog, 2_500L)
                }
            }
        }
    }

    override fun onPause() {
        mainHandler.removeCallbacks(frameWatchdog)
        AgentService.instance?.setLiveCameraActive(false)
        analysisAttached = false
        bindGeneration++
        bindingInProgress = false
        runCatching { analysisUseCase?.clearAnalyzer() }
        analysisUseCase = null
        objectPostProcessor.reset()
        runCatching { cameraProvider?.unbindAll() }
        cameraProvider = null
        super.onPause()
    }

    /** Opening the native camera by voice or tap is an explicit request for hands-free JARVIS too. */
    private fun ensureVoiceSession() {
        val service = AgentService.instance ?: return
        if (!service.prefs.hasActiveCredentials) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status.text = "Camera can run. Allow Microphone permission to speak with JARVIS."
            return
        }
        runCatching { service.ensureCameraVoiceSession() }
            .onFailure { L.w("CameraVision", "Could not start JARVIS voice session: ${it.message}") }
    }

    private fun bindCamera() {
        if (isFinishing || isDestroyed || bindingInProgress) return
        if (!hasCameraPermission()) {
            showPermissionHelp()
            return
        }
        bindingInProgress = true
        val generation = ++bindGeneration
        retryButton.isEnabled = false
        lensButton.isEnabled = false
        status.text = "Connecting to camera…"
        results.text = "Waiting for the live preview."
        retryButton.text = "RETRY"
        retryButton.setOnClickListener { retryCamera() }
        val future = try {
            ProcessCameraProvider.getInstance(this)
        } catch (error: Exception) {
            bindingInProgress = false
            showCameraError(error)
            return
        }
        future.addListener({
            if (generation != bindGeneration || isFinishing || isDestroyed) {
                if (generation == bindGeneration) bindingInProgress = false
                return@addListener
            }
            try {
                val provider = future.get()
                cameraProvider = provider
                val preferred = if (currentLensFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                val alternate = if (currentLensFront) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
                val selector = when {
                    runCatching { provider.hasCamera(preferred) }.getOrDefault(false) -> preferred
                    runCatching { provider.hasCamera(alternate) }.getOrDefault(false) -> {
                        currentLensFront = !currentLensFront
                        alternate
                    }
                    else -> throw IllegalStateException("No available front or back camera was found.")
                }
                val previewUseCase = Preview.Builder()
                    .setTargetRotation(preview.display?.rotation ?: Surface.ROTATION_0)
                    .build()
                    .also { it.setSurfaceProvider(preview.surfaceProvider) }
                val analysis = ImageAnalysis.Builder()
                    .setTargetResolution(Size(960, 720))
                    .setTargetRotation(preview.display?.rotation ?: Surface.ROTATION_0)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                    .build()
                analysis.setAnalyzer(cameraExecutor) { imageProxy -> analyseFrame(imageProxy) }
                analysisUseCase?.clearAnalyzer()
                provider.unbindAll()
                try {
                    provider.bindToLifecycle(this, selector, previewUseCase, analysis)
                    analysisUseCase = analysis
                    analysisAttached = true
                    lastCameraFrameAtMs = SystemClock.elapsedRealtime()
                    status.text = "CAMERA ACTIVE · On-device object detection"
                    results.text = "Camera is connected. Move one or more objects into view."
                } catch (analysisError: Exception) {
                    // Keep the preview alive if this OEM camera implementation rejects the extra analysis stream.
                    runCatching { analysis.clearAnalyzer() }
                    analysisUseCase = null
                    analysisAttached = false
                    provider.unbindAll()
                    provider.bindToLifecycle(this, selector, previewUseCase)
                    L.w("CameraVision", "Preview-only fallback: ${analysisError.message}")
                    status.text = "CAMERA ACTIVE · preview mode"
                    results.text = "Live camera is running. On-device object detection is unavailable on this camera session."
                }
                lensButton.text = if (currentLensFront) "USE BACK CAMERA" else "USE FRONT CAMERA"
            } catch (error: Exception) {
                showCameraError(error)
            } finally {
                bindingInProgress = false
                if (!isFinishing && !isDestroyed) {
                    retryButton.isEnabled = true
                    lensButton.isEnabled = true
                }
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun showCameraError(error: Throwable) {
        bindingInProgress = false
        analysisAttached = false
        runCatching { cameraProvider?.unbindAll() }
        cameraProvider = null
        if (::retryButton.isInitialized) retryButton.isEnabled = true
        if (::lensButton.isInitialized) lensButton.isEnabled = true
        L.w("CameraVision", "Camera pipeline error: ${error.message}")
        val detail = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
        status.text = "Camera could not start."
        results.text = "$detail\nCheck that another app is not using the camera, then tap RETRY."
    }

    /**
     * Downloads and validates the compact COCO model once, then loads it off the UI thread.
     * Camera preview and ASK JARVIS remain usable while this optional local model is preparing.
     */
    private fun prepareObjectDetector() {
        if (objectDetector != null || !detectorLoading.compareAndSet(false, true)) return
        status.text = "Preparing the on-device object model…"
        results.text = "First use downloads a verified 4.6 MB model. Later camera sessions work offline."

        modelExecutor.execute {
            try {
                val modelFile = ObjectDetectionModelStore.ensureDownloaded(applicationContext) { done, total ->
                    val doneMb = done / 1_000_000
                    val totalMb = if (total > 0L) total / 1_000_000 else 5L
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            status.text = "DOWNLOADING OBJECT MODEL · $doneMb / $totalMb MB"
                        }
                    }
                }
                val modelBuffer = RandomAccessFile(modelFile, "r").use { file ->
                    file.channel.map(FileChannel.MapMode.READ_ONLY, 0L, modelFile.length())
                }
                val options = ObjectDetector.ObjectDetectorOptions.builder()
                    .setBaseOptions(BaseOptions.builder().setModelAssetBuffer(modelBuffer).build())
                    .setRunningMode(RunningMode.IMAGE)
                    .setScoreThreshold(ObjectDetectionPostProcessor.MIN_MODEL_CONFIDENCE)
                    .setMaxResults(10)
                    .setDisplayNamesLocale("en")
                    .build()
                val loaded = ObjectDetector.createFromOptions(applicationContext, options)
                if (isFinishing || isDestroyed) {
                    loaded.close()
                    return@execute
                }
                objectDetector = loaded
                detectorUnavailable = false
                objectPostProcessor.reset()
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        status.text = "MODEL READY · 80-class COCO object detection"
                        results.text = "Point at a clear object and hold it steady. JARVIS confirms lower-confidence labels across frames."
                    }
                }
            } catch (error: Throwable) {
                detectorUnavailable = true
                L.w("CameraVision", "Could not prepare local COCO detector: " + error.message)
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        status.text = "CAMERA ACTIVE · object model unavailable"
                        results.text = "The local object model could not load: " +
                            (error.message ?: "check internet/storage") +
                            "\nTap RETRY to try again. ASK JARVIS can still inspect the live view."
                    }
                }
            } finally {
                detectorLoading.set(false)
            }
        }
    }

    private fun analyseFrame(proxy: androidx.camera.core.ImageProxy) {
        val mediaImage = proxy.image
        if (mediaImage == null) {
            proxy.close()
            return
        }

        lastCameraFrameAtMs = SystemClock.elapsedRealtime()
        // Keep one higher-detail live frame for direct multimodal questions.
        updateLatestCameraFrame(proxy)

        val activeDetector = objectDetector
        if (detectorUnavailable || activeDetector == null) {
            proxy.close()
            return
        }

        // EfficientDet-Lite0 is small enough for a steady live preview. Keep the freshest frame
        // and cap analysis to about four frames/second to avoid thermal pressure on mid-range phones.
        val now = SystemClock.elapsedRealtime()
        if (now - lastDetectionStartedAt < 250L || !processing.compareAndSet(false, true)) {
            proxy.close()
            return
        }
        lastDetectionStartedAt = now

        var bitmap: Bitmap? = null
        var mpImage: MPImage? = null
        try {
            val bitmapFrame = proxy.toBitmap()
            bitmap = bitmapFrame
            val image = BitmapImageBuilder(bitmapFrame).build()
            mpImage = image
            val imageOptions = ImageProcessingOptions.builder()
                .setRotationDegrees(proxy.imageInfo.rotationDegrees)
                .build()
            val result = activeDetector.detect(image, imageOptions)
            val candidates = result.detections().mapNotNull { detection ->
                val category = detection.categories().maxByOrNull { it.score() } ?: return@mapNotNull null
                val bounds = detection.boundingBox()
                val label = category.displayName().ifBlank { category.categoryName() }
                ObjectDetectionCandidate(
                    label = label,
                    score = category.score(),
                    left = bounds.left,
                    top = bounds.top,
                    right = bounds.right,
                    bottom = bounds.bottom,
                )
            }
            val stable = objectPostProcessor.process(candidates)
            val lines = stable.take(5).mapIndexed { index, item ->
                String.format(
                    Locale.US,
                    "%d. %s · %.0f%% model · stable %d/%d frames",
                    index + 1,
                    item.label,
                    item.modelConfidence * 100f,
                    item.observations,
                    item.framesObserved,
                )
            }
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    status.text = "LIVE · 80-class COCO object detection"
                    results.text = when {
                        lines.isNotEmpty() -> "I can see:\n" + lines.joinToString("\n")
                        candidates.isNotEmpty() -> "Object shape detected. Confirming the label across frames…"
                        else -> "No confident COCO-class match yet. Hold the object steady, move closer, and improve lighting."
                    }
                }
            }
        } catch (error: Throwable) {
            // Keep the preview and direct JARVIS vision path alive if local inference fails.
            disableObjectDetection(error)
        } finally {
            runCatching { mpImage?.close() }
            runCatching { bitmap?.recycle() }
            processing.set(false)
            proxy.close()
        }
    }

    private fun disableObjectDetection(error: Throwable) {
        detectorUnavailable = true
        L.w("CameraVision", "On-device labels disabled; CameraX frame capture remains active: ${error.message}")
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                status.text = "CAMERA ACTIVE · local object labels paused"
                results.text = "The local object detector stopped: " + (error.message ?: "inference error") +
                    ". Camera preview and ASK JARVIS are still available. Tap RETRY to restart detection."
            }
        }
    }

    /** Converts CameraX YUV_420_888 into a rotated, bounded JPEG for the vision model. */
    private fun updateLatestCameraFrame(proxy: androidx.camera.core.ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastCameraFrameEncodedAt < 500L) return
        lastCameraFrameEncodedAt = now
        val encoded = runCatching { encodeCameraFrame(proxy) }
            .onFailure { L.w("CameraVision", "Could not encode live camera frame: ${it.message}") }
            .getOrNull() ?: return
        AgentService.instance?.updateLiveCameraFrame(encoded)
    }

    private fun encodeCameraFrame(proxy: androidx.camera.core.ImageProxy): String? {
        val width = proxy.width
        val height = proxy.height
        if (width <= 0 || height <= 0 || width % 2 != 0 || height % 2 != 0) return null
        val planes = proxy.planes
        if (planes.size < 3) return null
        val yPlane = planes[0]
        val uPlane = planes[1]
        val vPlane = planes[2]
        val yBuffer = yPlane.buffer.duplicate()
        val uBuffer = uPlane.buffer.duplicate()
        val vBuffer = vPlane.buffer.duplicate()
        val nv21 = ByteArray(width * height * 3 / 2)
        var output = 0

        for (row in 0 until height) {
            val rowStart = row * yPlane.rowStride
            for (column in 0 until width) {
                nv21[output++] = yBuffer.get(rowStart + column * yPlane.pixelStride)
            }
        }
        for (row in 0 until height / 2) {
            for (column in 0 until width / 2) {
                val vIndex = row * vPlane.rowStride + column * vPlane.pixelStride
                val uIndex = row * uPlane.rowStride + column * uPlane.pixelStride
                nv21[output++] = vBuffer.get(vIndex)
                nv21[output++] = uBuffer.get(uIndex)
            }
        }

        val jpegBytes = ByteArrayOutputStream()
        val converted = YuvImage(nv21, ImageFormat.NV21, width, height, null)
            .compressToJpeg(Rect(0, 0, width, height), 82, jpegBytes)
        if (!converted) return null
        val decoded = BitmapFactory.decodeByteArray(jpegBytes.toByteArray(), 0, jpegBytes.size()) ?: return null
        val rotation = proxy.imageInfo.rotationDegrees
        val rotated = if (rotation != 0) {
            Bitmap.createBitmap(
                decoded, 0, 0, decoded.width, decoded.height,
                Matrix().apply { postRotate(rotation.toFloat()) }, true
            ).also { if (it !== decoded) decoded.recycle() }
        } else decoded
        val scale = minOf(1f, 960f / maxOf(rotated.width, rotated.height))
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                rotated,
                (rotated.width * scale).toInt().coerceAtLeast(1),
                (rotated.height * scale).toInt().coerceAtLeast(1),
                true
            ).also { if (it !== rotated) rotated.recycle() }
        } else rotated
        val finalJpeg = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, finalJpeg)
        scaled.recycle()
        return Base64.encodeToString(finalJpeg.toByteArray(), Base64.NO_WRAP)
    }

    private fun askJarvis() {
        val service = AgentService.instance
        if (service == null || !service.askAboutCameraPreview()) {
            status.text = "Live camera frame is not ready."
            results.text = "Wait until CAMERA ACTIVE appears, then ask again. Also confirm that a vision-capable AI provider is configured."
            if (service == null) {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
            }
            return
        }
        status.text = "JARVIS is analysing the current camera view…"
        results.text = "The current preview is being sent to your configured AI provider for visual analysis."
        askButton.isEnabled = false
        askButton.postDelayed({ if (!isFinishing && !isDestroyed) askButton.isEnabled = true }, 500L)
    }

    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(frameWatchdog)
        analysisAttached = false
        AgentService.instance?.setLiveCameraActive(false)
        bindGeneration++
        bindingInProgress = false
        runCatching { analysisUseCase?.clearAnalyzer() }
        runCatching { cameraProvider?.unbindAll() }
        if (::cameraExecutor.isInitialized) cameraExecutor.shutdown()
        runCatching { objectDetector?.close() }
        objectDetector = null
        if (::modelExecutor.isInitialized) modelExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun Int.dp(): Int = (this * resources.displayMetrics.density).toInt()
}
