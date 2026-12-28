package app.phonedive

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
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
 * Private, on-device camera recognition. Frames are never persisted or uploaded.
 * Processing runs only while this visible Activity owns the camera.
 */
class CameraVisionActivity : ComponentActivity() {
    private lateinit var preview: PreviewView
    private lateinit var status: TextView
    private lateinit var results: TextView
    private lateinit var cameraExecutor: ExecutorService
    private var cameraProvider: ProcessCameraProvider? = null
    private val processing = AtomicBoolean(false)
    private val detector by lazy {
        val options = ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableClassification()
            .build()
        ObjectDetection.getClient(options)
    }

    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) bindCamera() else {
            status.text = "Camera permission is required for live object recognition."
            results.text = "No camera frames are captured until you grant permission."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyLightEdgeToEdge(this)
        cameraExecutor = Executors.newSingleThreadExecutor()
        buildUi()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            bindCamera()
        } else {
            permissionRequest.launch(Manifest.permission.CAMERA)
        }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(18.dp(), 34.dp(), 18.dp(), 20.dp())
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
            text = "Starting on-device vision…"
            textSize = 13f
            setTextColor(DivePalette.SKY_CYAN)
            gravity = Gravity.CENTER
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 10.dp() })
        preview = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        root.addView(preview, LinearLayout.LayoutParams(-1, 0, 1f))
        results = TextView(this).apply {
            text = "Point the camera at everyday objects. Detected labels will appear here."
            textSize = 14f
            setTextColor(DivePalette.INK)
            gravity = Gravity.CENTER
            setPadding(10.dp(), 14.dp(), 10.dp(), 14.dp())
            maxLines = 5
        }
        root.addView(results, LinearLayout.LayoutParams(-1, -2))
        root.addView(TextView(this).apply {
            text = "ON-DEVICE DETECTION · NO FRAMES SAVED OR UPLOADED"
            textSize = 10f
            setTextColor(DivePalette.DETAIL)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 4.dp() })
        root.addView(TextView(this).apply {
            text = "CLOSE"
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(22.dp(), 12.dp(), 22.dp(), 12.dp())
            background = diveGradientPill(resources.displayMetrics.density, DivePalette.SKY_START, DivePalette.SKY_DEEP)
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12.dp() })
        setContentView(root)
    }

    private fun bindCamera() {
        if (isFinishing || isDestroyed) return
        status.text = "Connecting to the camera…"
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                cameraProvider = provider
                val previewUseCase = Preview.Builder().build().also {
                    it.setSurfaceProvider(preview.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(cameraExecutor) { imageProxy -> analyseFrame(imageProxy) }
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, previewUseCase, analysis)
                status.text = "LIVE · Offline object detection"
            } catch (error: Exception) {
                status.text = "Camera unavailable: " + (error.message ?: error.javaClass.simpleName)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyseFrame(proxy: androidx.camera.core.ImageProxy) {
        val mediaImage = proxy.image
        if (mediaImage == null || !processing.compareAndSet(false, true)) {
            proxy.close()
            return
        }
        detector.process(InputImage.fromMediaImage(mediaImage, proxy.imageInfo.rotationDegrees))
            .addOnSuccessListener { detected ->
                val lines = detected.map { item ->
                    val best = item.labels.maxByOrNull { it.confidence }
                    if (best == null) "Object detected"
                    else String.format(Locale.US, "%s · %.0f%%", best.text, best.confidence * 100f)
                }.distinct().take(6)
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        results.text = if (lines.isEmpty()) {
                            "No recognisable object in this frame. Move closer or improve lighting."
                        } else {
                            "I can see:\n" + lines.joinToString("\n")
                        }
                    }
                }
            }
            .addOnFailureListener { error ->
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) status.text = "Vision error: " + (error.message ?: "unknown")
                }
            }
            .addOnCompleteListener {
                processing.set(false)
                proxy.close()
            }
    }

    override fun onDestroy() {
        runCatching { cameraProvider?.unbindAll() }
        if (::cameraExecutor.isInitialized) cameraExecutor.shutdown()
        runCatching { detector.close() }
        super.onDestroy()
    }

    private fun Int.dp(): Int = (this * resources.displayMetrics.density).toInt()
}
