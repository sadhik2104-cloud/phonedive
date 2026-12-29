package app.phonedive

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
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
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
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
        if (hasCameraPermission()) bindCamera() else permissionRequest.launch(Manifest.permission.CAMERA)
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
            text = "OBJECT LABELS RUN ON-DEVICE · AI RECEIVES A SCREEN FRAME ONLY WHEN YOU TAP ASK JARVIS"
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
        bindCamera()
    }

    private fun switchLens() {
        currentLensFront = !currentLensFront
        bindCamera()
    }

    override fun onResume() {
        super.onResume()
        if (!hasCameraPermission()) {
            if (::retryButton.isInitialized) showPermissionHelp()
        } else {
            ensureVoiceSession()
            // CameraX can retain a provider after Activity pause while its preview use case
            // has been detached. Rebind when the preview is not actually streaming.
            if (::preview.isInitialized &&
                preview.previewStreamState.value != PreviewView.StreamState.STREAMING &&
                !bindingInProgress
            ) bindCamera()
        }
    }

    /** Opening the native camera by voice or tap is an explicit request for hands-free JARVIS too. */
    private fun ensureVoiceSession() {
        val service = AgentService.instance ?: return
        if (service.sessionOn || !service.prefs.hasActiveCredentials) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status.text = "Camera can run. Allow Microphone permission to speak with JARVIS."
            return
        }
        runCatching { service.startSession(listenNow = true) }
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
            if (generation != bindGeneration || isFinishing || isDestroyed) return@addListener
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
                    status.text = "CAMERA ACTIVE · On-device object detection"
                    results.text = "Camera is connected. Move one or more objects into view."
                } catch (analysisError: Exception) {
                    // Keep the preview alive if this OEM camera implementation rejects the extra analysis stream.
                    runCatching { analysis.clearAnalyzer() }
                    analysisUseCase = null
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
        runCatching { cameraProvider?.unbindAll() }
        cameraProvider = null
        if (::retryButton.isInitialized) retryButton.isEnabled = true
        if (::lensButton.isInitialized) lensButton.isEnabled = true
        L.w("CameraVision", "Camera pipeline error: ${error.message}")
        val detail = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
        status.text = "Camera could not start."
        results.text = "$detail\nCheck that another app is not using the camera, then tap RETRY."
    }

    private fun analyseFrame(proxy: androidx.camera.core.ImageProxy) {
        val mediaImage = proxy.image
        if (mediaImage == null || !processing.compareAndSet(false, true)) {
            proxy.close()
            return
        }
        try {
            detector.process(InputImage.fromMediaImage(mediaImage, proxy.imageInfo.rotationDegrees))
                .addOnSuccessListener { detected ->
                    val lines = detected.map { item ->
                        val best = item.labels.maxByOrNull { it.confidence }
                        if (best == null) "Object detected"
                        else String.format(Locale.US, "%s · %.0f%%", best.text, best.confidence * 100f)
                    }.distinct().take(6)
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            status.text = "LIVE · On-device object detection"
                            results.text = if (lines.isEmpty()) {
                                "No object label detected. Move closer or improve lighting."
                            } else {
                                "I can see:\n" + lines.joinToString("\n")
                            }
                        }
                    }
                }
                .addOnFailureListener { error ->
                    L.w("CameraVision", "ML Kit object detection failed: ${error.message}")
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            status.text = "Object detection error."
                            results.text = (error.message ?: "Unknown ML Kit error") +
                                "\nTap RETRY to restart camera analysis."
                        }
                    }
                }
                .addOnCompleteListener {
                    processing.set(false)
                    proxy.close()
                }
        } catch (error: Exception) {
            processing.set(false)
            proxy.close()
            runOnUiThread { if (!isFinishing && !isDestroyed) showCameraError(error) }
        }
    }

    private fun askJarvis() {
        val service = AgentService.instance
        if (service == null || !service.askAboutCameraPreview()) {
            status.text = "JARVIS session is not ready."
            results.text = "Open the main JARVIS screen, enable its Accessibility service and configure an AI provider, then try again."
            if (service == null) {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
            }
            return
        }
        status.text = "JARVIS is analysing the current camera view…"
        results.text = "The current preview is being sent to your configured AI provider for visual analysis."
        askButton.isEnabled = false
        askButton.postDelayed({ if (!isFinishing && !isDestroyed) askButton.isEnabled = true }, 1800L)
    }

    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    override fun onDestroy() {
        bindGeneration++
        bindingInProgress = false
        runCatching { analysisUseCase?.clearAnalyzer() }
        runCatching { cameraProvider?.unbindAll() }
        if (::cameraExecutor.isInitialized) cameraExecutor.shutdown()
        if (detectorDelegate.isInitialized()) runCatching { detector.close() }
        super.onDestroy()
    }

    private fun Int.dp(): Int = (this * resources.displayMetrics.density).toInt()
}
