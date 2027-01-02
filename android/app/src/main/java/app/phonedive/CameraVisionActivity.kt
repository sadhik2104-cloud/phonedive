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
import android.graphics.RectF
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
import android.widget.FrameLayout
import android.widget.SeekBar
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.camera.view.transform.CoordinateTransform
import androidx.camera.view.transform.ImageProxyTransformFactory
import androidx.camera.view.transform.OutputTransform
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import java.io.ByteArrayOutputStream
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
    private lateinit var modelButton: TextView
    private lateinit var confidenceLabel: TextView
    private lateinit var detectionOverlay: CameraDetectionOverlay
    private lateinit var modelExecutor: ExecutorService
    private lateinit var postProcessor: ObjectDetectionPostProcessor
    @Volatile private var yoloDetector: Yolo11Detector? = null
    @Volatile private var yoloLoading = false
    private val imageTransformFactory = ImageProxyTransformFactory()
    private var lastRenderedFrameTimestampNs = 0L
    @Volatile private var latestCameraFrameTimestampNs = 0L
    private var fpsWindowStartedAtMs = 0L
    private var fpsSamples = 0
    private var fpsInitialized = false
    @Volatile private var inferenceFps = 0f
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
    private val detectorDelegate = lazy(LazyThreadSafetyMode.NONE) {
        val options = ObjectDetectorOptions.Builder()
            // STREAM_MODE tracks the prominent object with lower latency on mobile devices.
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableClassification()
            .build()
        ObjectDetection.getClient(options)
    }
    private val detector by detectorDelegate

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
        postProcessor = ObjectDetectionPostProcessor(
            confidenceThreshold = AgentService.instance?.prefs?.cameraConfidenceThreshold
                ?: ObjectDetectionPostProcessor.MIN_MODEL_CONFIDENCE,
        )
        buildUi()
        if (Yolo11ModelStore.isInstalled(this)) loadInstalledYoloModel()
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
            setTextColor(DivePalette.SEA_LIGHT)
            gravity = Gravity.CENTER
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 10.dp() })
        preview = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        detectionOverlay = CameraDetectionOverlay(this)
        val previewContainer = FrameLayout(this).apply {
            clipChildren = true
            addView(preview, FrameLayout.LayoutParams(-1, -1))
            addView(detectionOverlay, FrameLayout.LayoutParams(-1, -1))
        }
        root.addView(previewContainer, LinearLayout.LayoutParams(-1, 0, 1f).apply {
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
        confidenceLabel = TextView(this).apply {
            text = "Detection confidence · ${(postProcessor.confidenceThreshold * 100f).toInt()}%"
            textSize = 12f
            setTextColor(DivePalette.INK)
            gravity = Gravity.CENTER
        }
        root.addView(confidenceLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 6.dp() })
        val confidenceSeek = SeekBar(this).apply {
            max = 70
            progress = ((postProcessor.confidenceThreshold * 100f).toInt() - 20).coerceIn(0, 70)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val threshold = (progress + 20) / 100f
                    postProcessor.setConfidenceThreshold(threshold)
                    AgentService.instance?.prefs?.cameraConfidenceThreshold = threshold
                    confidenceLabel.text = "Detection confidence · ${(threshold * 100f).toInt()}%"
                    detectionOverlay.setDetections(emptyList())
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        root.addView(confidenceSeek, LinearLayout.LayoutParams(-1, -2))
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        retryButton = actionButton("RETRY") { retryCamera() }
        actionRow.addView(retryButton, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = 5.dp() })
        lensButton = actionButton("SWITCH CAMERA") { switchLens() }
        actionRow.addView(lensButton, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = 5.dp(); marginEnd = 5.dp() })
        actionRow.addView(actionButton("PERMISSIONS") { openAppSettings() }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = 5.dp(); marginEnd = 5.dp() })
        modelButton = actionButton("YOLO11n") { installYoloModel() }
        actionRow.addView(modelButton, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = 5.dp() })
        if (Yolo11ModelStore.isInstalled(this)) modelButton.text = "YOLO11n READY"
        root.addView(actionRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 6.dp() })
        askButton = actionButton("ASK JARVIS ABOUT THIS VIEW") { askJarvis() }
        root.addView(askButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8.dp() })
        root.addView(TextView(this).apply {
            text = "YOLO11n COCO DETECTION RUNS ON-DEVICE · ASK JARVIS SHARES A FRAME ONLY WHEN YOU TAP"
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
        postProcessor.reset()
        detectionOverlay.setDetections(emptyList())
        bindCamera()
    }

    private fun switchLens() {
        currentLensFront = !currentLensFront
        detectorUnavailable = false
        postProcessor.reset()
        detectionOverlay.setDetections(emptyList())
        lastRenderedFrameTimestampNs = 0L
        bindCamera()
    }

    override fun onResume() {
        super.onResume()
        AgentService.instance?.setLiveCameraActive(true)
        if (!hasCameraPermission()) {
            if (::retryButton.isInitialized) showPermissionHelp()
        } else {
            ensureVoiceSession()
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
        detectionOverlay.setDetections(emptyList())
        postProcessor.reset()
        runCatching { analysisUseCase?.clearAnalyzer() }
        analysisUseCase = null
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
                    .setTargetResolution(Size(640, 480))
                    .setTargetRotation(preview.display?.rotation ?: Surface.ROTATION_0)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                    .build()
                analysis.setAnalyzer(cameraExecutor) { imageProxy -> analyseFrame(imageProxy, generation) }
                analysisUseCase?.clearAnalyzer()
                provider.unbindAll()
                try {
                    val sharedViewPort = preview.viewPort
                    if (sharedViewPort != null) {
                        val group = UseCaseGroup.Builder()
                            .setViewPort(sharedViewPort)
                            .addUseCase(previewUseCase)
                            .addUseCase(analysis)
                            .build()
                        provider.bindToLifecycle(this, selector, group)
                    } else {
                        provider.bindToLifecycle(this, selector, previewUseCase, analysis)
                    }
                    analysisUseCase = analysis
                    analysisAttached = true
                    lastCameraFrameAtMs = SystemClock.elapsedRealtime()
                    lastRenderedFrameTimestampNs = 0L
                    lastDetectionStartedAt = 0L
                    fpsWindowStartedAtMs = 0L
                    fpsSamples = 0
                    fpsInitialized = false
                    inferenceFps = 0f
                    postProcessor.reset()
                    status.text = if (yoloDetector != null) {
                        "CAMERA ACTIVE · YOLO11n ${yoloDetector?.providerLabel}"
                    } else {
                        "CAMERA ACTIVE · ML Kit fallback"
                    }
                    results.text = "Camera is connected. Move one or more objects into view."
                } catch (analysisError: Exception) {
                    // Keep the preview alive if this OEM camera implementation rejects the extra analysis stream.
                    runCatching { analysis.clearAnalyzer() }
                    analysisUseCase = null
                    analysisAttached = false
                    provider.unbindAll()
                    provider.bindToLifecycle(this, selector, previewUseCase)
                    L.w("CameraVision", "Preview-only fallback: ${analysisError.message}")
                    detectionOverlay.setDetections(emptyList())
                    status.text = "CAMERA ACTIVE · preview mode"
                    results.text = "Live camera is running. Object detection is unavailable on this camera session."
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

    private fun analyseFrame(proxy: androidx.camera.core.ImageProxy, generation: Int) {
        val mediaImage = proxy.image
        if (mediaImage == null || generation != bindGeneration) {
            proxy.close()
            return
        }
        lastCameraFrameAtMs = SystemClock.elapsedRealtime()
        latestCameraFrameTimestampNs = proxy.imageInfo.timestamp
        updateLatestCameraFrame(proxy)
        val model = yoloDetector
        if (model == null && detectorUnavailable) {
            proxy.close()
            return
        }
        // Keep inference work bounded and discard stale frames instead of queueing them.
        val now = SystemClock.elapsedRealtime()
        val interval = if (model != null) YOLO_MIN_FRAME_INTERVAL_MS else MLKIT_MIN_FRAME_INTERVAL_MS
        if (now - lastDetectionStartedAt < interval || !processing.compareAndSet(false, true)) {
            proxy.close()
            return
        }
        lastDetectionStartedAt = now
        val timestampNs = proxy.imageInfo.timestamp
        val rotation = proxy.imageInfo.rotationDegrees
        val sourceWidth = if (rotation % 180 == 0) proxy.width else proxy.height
        val sourceHeight = if (rotation % 180 == 0) proxy.height else proxy.width
        val transform = runCatching { imageTransformFactory.getOutputTransform(proxy) }.getOrNull()
        val threshold = postProcessor.confidenceThreshold

        if (model != null) {
            try {
                val candidates = model.detect(proxy, threshold)
                val stable = postProcessor.process(candidates, timestampNs)
                showDetectionResult(stable, transform, timestampNs, generation, sourceWidth, sourceHeight, "YOLO11n · ${model.providerLabel}")
            } catch (error: Exception) {
                L.w("CameraVision", "YOLO11n inference failed; switching to ML Kit fallback: ${error.message}")
                val failed = yoloDetector
                yoloDetector = null
                runCatching { failed?.close() }
                postProcessor.reset()
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        modelButton.text = "RETRY YOLO11n"
                        results.text = "YOLO11n could not run. ML Kit fallback is active. ${error.message.orEmpty()}"
                    }
                }
            } finally {
                processing.set(false)
                proxy.close()
            }
            return
        }

        try {
            detector.process(InputImage.fromMediaImage(mediaImage, rotation))
                .addOnSuccessListener { detected ->
                    val candidates = detected.mapNotNull { item ->
                        val best = item.labels.maxByOrNull { it.confidence } ?: return@mapNotNull null
                        val box = item.boundingBox
                        ObjectDetectionCandidate(
                            label = best.text,
                            score = best.confidence,
                            left = box.left.toFloat(),
                            top = box.top.toFloat(),
                            right = box.right.toFloat(),
                            bottom = box.bottom.toFloat(),
                        )
                    }
                    val stable = postProcessor.process(candidates, timestampNs)
                    showDetectionResult(stable, transform, timestampNs, generation, sourceWidth, sourceHeight, "ML Kit fallback")
                }
                .addOnFailureListener { error -> disableObjectDetection(error) }
                .addOnCompleteListener {
                    processing.set(false)
                    proxy.close()
                }
        } catch (error: Exception) {
            processing.set(false)
            proxy.close()
            disableObjectDetection(error)
        }
    }

    private fun showDetectionResult(
        stable: List<StableObjectDetection>,
        sourceTransform: OutputTransform?,
        frameTimestampNs: Long,
        generation: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        engineLabel: String,
    ) {
        recordInferenceRate()
        runOnUiThread {
            if (isFinishing || isDestroyed || generation != bindGeneration ||
                frameTimestampNs < lastRenderedFrameTimestampNs ||
                latestCameraFrameTimestampNs - frameTimestampNs > MAX_DETECTION_STALENESS_NS
            ) {
                return@runOnUiThread
            }
            lastRenderedFrameTimestampNs = frameTimestampNs
            val boxes = ArrayList<CameraDetectionBox>()
            val previewTransform = preview.outputTransform
            if (sourceTransform != null && previewTransform != null) {
                runCatching {
                    val coordinates = CoordinateTransform(sourceTransform, previewTransform)
                    stable.forEach { item ->
                        val box = item.box
                        val bounds = RectF(box.left, box.top, box.right, box.bottom)
                        coordinates.mapRect(bounds)
                        if (bounds.width() > 1f && bounds.height() > 1f) {
                            boxes += CameraDetectionBox(item.label, item.modelConfidence, bounds)
                        }
                    }
                }.onFailure { L.w("CameraVision", "Coordinate mapping failed: ${it.message}") }
            }
            detectionOverlay.setDetections(boxes)
            val lines = stable.take(5).map { item ->
                val box = item.box
                val x = (box.left / sourceWidth * 100f).toInt().coerceIn(0, 100)
                val y = (box.top / sourceHeight * 100f).toInt().coerceIn(0, 100)
                val w = ((box.right - box.left) / sourceWidth * 100f).toInt().coerceIn(0, 100)
                val h = ((box.bottom - box.top) / sourceHeight * 100f).toInt().coerceIn(0, 100)
                String.format(Locale.US, "%s · %.0f%% · x%d y%d w%d h%d", item.label, item.modelConfidence * 100f, x, y, w, h)
            }
            status.text = "$engineLabel · ${"%.1f".format(Locale.US, inferenceFps)} FPS"
            results.text = if (lines.isEmpty()) {
                "No stable object yet. Keep it in view or lower the confidence threshold."
            } else {
                "Objects · relative box coordinates (%):\n" + lines.joinToString("\n")
            }
        }
    }

    @Synchronized
    private fun recordInferenceRate() {
        val now = SystemClock.elapsedRealtime()
        if (fpsWindowStartedAtMs == 0L) fpsWindowStartedAtMs = now
        fpsSamples++
        val elapsed = now - fpsWindowStartedAtMs
        if (elapsed >= 1_000L) {
            val measuredFps = fpsSamples * 1_000f / elapsed
            inferenceFps = if (fpsInitialized) {
                inferenceFps * FPS_SMOOTHING_HISTORY + measuredFps * (1f - FPS_SMOOTHING_HISTORY)
            } else {
                fpsInitialized = true
                measuredFps
            }
            fpsSamples = 0
            fpsWindowStartedAtMs = now
        }
    }
    private fun installYoloModel() {
        if (yoloLoading || yoloDetector != null) return
        yoloLoading = true
        modelButton.isEnabled = false
        modelButton.text = "DOWNLOADING…"
        status.text = "Downloading verified YOLO11n weights (${Yolo11ModelStore.DISPLAY_SIZE})…"
        modelExecutor.execute {
            try {
                val file = Yolo11ModelStore.ensureDownloaded(this) { downloaded, total ->
                    mainHandler.post {
                        if (!isFinishing && !isDestroyed) {
                            val percent = if (total > 0L) (downloaded * 100L / total).toInt() else 0
                            modelButton.text = if (percent in 1..99) "YOLO11n $percent%" else "DOWNLOADING…"
                        }
                    }
                }
                mainHandler.post {
                    if (!isFinishing && !isDestroyed) {
                        status.text = "YOLO11n weights verified · loading on-device runtime…"
                        modelButton.text = "LOADING…"
                    }
                }
                val loaded = Yolo11Detector(file)
                mainHandler.post {
                    if (isFinishing || isDestroyed) { loaded.close(); return@post }
                    yoloDetector?.close()
                    yoloDetector = loaded
                    yoloLoading = false
                    modelButton.isEnabled = true
                    modelButton.text = "YOLO11n READY"
                    postProcessor.reset()
                    detectionOverlay.setDetections(emptyList())
                    status.text = "YOLO11n ready · ${loaded.providerLabel}"
                    results.text = "YOLO11n COCO detector is active. Point the camera at objects."
                }
            } catch (error: Exception) {
                mainHandler.post {
                    yoloLoading = false
                    if (!isFinishing && !isDestroyed) {
                        modelButton.isEnabled = true
                        modelButton.text = "RETRY YOLO11n"
                        status.text = "YOLO11n is not ready · ML Kit fallback"
                        results.text = error.message ?: "Could not install or load YOLO11n."
                    }
                }
            }
        }
    }

    private fun loadInstalledYoloModel() {
        if (yoloLoading || yoloDetector != null) return
        yoloLoading = true
        modelButton.isEnabled = false
        modelButton.text = "LOADING…"
        modelExecutor.execute {
            try {
                val loaded = Yolo11Detector(Yolo11ModelStore.modelFile(this))
                mainHandler.post {
                    if (isFinishing || isDestroyed) { loaded.close(); return@post }
                    yoloDetector?.close()
                    yoloDetector = loaded
                    yoloLoading = false
                    modelButton.isEnabled = true
                    modelButton.text = "YOLO11n READY"
                    postProcessor.reset()
                    status.text = "YOLO11n ready · ${loaded.providerLabel}"
                }
            } catch (error: Exception) {
                mainHandler.post {
                    yoloLoading = false
                    if (!isFinishing && !isDestroyed) {
                        modelButton.isEnabled = true
                        modelButton.text = "RETRY YOLO11n"
                        status.text = "YOLO11n failed to load · ML Kit fallback"
                        L.w("CameraVision", "Saved YOLO11n model could not be loaded: ${error.message}")
                    }
                }
            }
        }
    }
    private fun disableObjectDetection(error: Throwable) {
        detectorUnavailable = true
        L.w("CameraVision", "On-device labels disabled; CameraX frame capture remains active: ${error.message}")
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                detectionOverlay.setDetections(emptyList())
                status.text = "CAMERA ACTIVE · JARVIS vision ready"
                results.text = "Camera is connected. On-device object labels are unavailable, but ASK JARVIS can still analyse this live view."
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
            .compressToJpeg(Rect(0, 0, width, height), 68, jpegBytes)
        if (!converted) return null
        val decoded = BitmapFactory.decodeByteArray(jpegBytes.toByteArray(), 0, jpegBytes.size()) ?: return null
        val rotation = proxy.imageInfo.rotationDegrees
        val rotated = if (rotation != 0) {
            Bitmap.createBitmap(
                decoded, 0, 0, decoded.width, decoded.height,
                Matrix().apply { postRotate(rotation.toFloat()) }, true
            ).also { if (it !== decoded) decoded.recycle() }
        } else decoded
        val scale = minOf(1f, 640f / maxOf(rotated.width, rotated.height))
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                rotated,
                (rotated.width * scale).toInt().coerceAtLeast(1),
                (rotated.height * scale).toInt().coerceAtLeast(1),
                true
            ).also { if (it !== rotated) rotated.recycle() }
        } else rotated
        val finalJpeg = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 68, finalJpeg)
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
        if (::modelExecutor.isInitialized) modelExecutor.shutdown()
        val loadedYolo = yoloDetector
        yoloDetector = null
        runCatching { loadedYolo?.close() }
        if (detectorDelegate.isInitialized()) runCatching { detector.close() }
        super.onDestroy()
    }

    private companion object {
        const val YOLO_MIN_FRAME_INTERVAL_MS = 250L
        const val MLKIT_MIN_FRAME_INTERVAL_MS = 180L
        const val MAX_DETECTION_STALENESS_NS = 600_000_000L
        const val FPS_SMOOTHING_HISTORY = 0.72f
    }

    private fun Int.dp(): Int = (this * resources.displayMetrics.density).toInt()
}
