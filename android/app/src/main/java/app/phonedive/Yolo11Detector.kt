package app.phonedive

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.YuvImage
import androidx.camera.core.ImageProxy
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.FloatBuffer

/** YOLO11n ONNX inference for CameraX frames, with a verified NNAPI/CPU runtime. */
class Yolo11Detector(modelFile: File) : AutoCloseable {
    private val environment = OrtEnvironment.getEnvironment()
    private val session: OrtSession = OnDeviceInference.createSession(
        environment,
        modelFile.readBytes(),
        MODEL_NAME,
        intraOpThreads = 2,
    )
    private val inputName = session.inputNames.firstOrNull()
        ?: throw IllegalStateException("YOLO11n has no input tensor.")
    private val inputShape = (session.inputInfo[inputName]?.info as? TensorInfo)?.shape
        ?: throw IllegalStateException("YOLO11n input metadata is invalid.")
    private val outputShape = session.outputInfo.values.firstOrNull()?.info?.let { (it as? TensorInfo)?.shape }
        ?: throw IllegalStateException("YOLO11n output metadata is invalid.")
    private val inputHeight = inputShape.getOrNull(2)?.takeIf { it > 0L }?.toInt()
        ?: throw IllegalStateException("YOLO11n input height is dynamic or unsupported.")
    private val inputWidth = inputShape.getOrNull(3)?.takeIf { it > 0L }?.toInt()
        ?: throw IllegalStateException("YOLO11n input width is dynamic or unsupported.")
    private val outputLayout = Yolo11OutputDecoder.layout(outputShape)
        ?: throw IllegalStateException("YOLO11n output layout is not a supported detect head.")
    private val outputName = session.outputNames.firstOrNull()
        ?: throw IllegalStateException("YOLO11n has no output tensor.")

    val providerLabel: String
        get() = OnDeviceInference.providerFor(MODEL_NAME)

    fun detect(proxy: ImageProxy, confidenceThreshold: Float): List<ObjectDetectionCandidate> {
        val bitmap = imageProxyToUprightBitmap(proxy)
        try {
            val prepared = prepareInput(bitmap)
            val tensorShape = longArrayOf(1L, 3L, inputHeight.toLong(), inputWidth.toLong())
            OnnxTensor.createTensor(environment, FloatBuffer.wrap(prepared.tensor), tensorShape).use { input ->
                session.run(mapOf(inputName to input)).use { output ->
                    val outputTensor = output.get(outputName).orElseThrow { IllegalStateException("YOLO11n output tensor is missing.") } as? OnnxTensor
                        ?: throw IllegalStateException("YOLO11n output is not a tensor.")
                    val flattened = flattenFloats(outputTensor.value)
                    return Yolo11OutputDecoder.decode(
                        values = flattened,
                        layout = outputLayout,
                        inputWidth = inputWidth,
                        inputHeight = inputHeight,
                        sourceWidth = bitmap.width,
                        sourceHeight = bitmap.height,
                        scale = prepared.scale,
                        padX = prepared.padX,
                        padY = prepared.padY,
                        confidenceThreshold = confidenceThreshold,
                        labels = COCO80_LABELS,
                    )
                }
            }
        } finally {
            bitmap.recycle()
        }
    }

    private data class PreparedInput(
        val tensor: FloatArray,
        val scale: Float,
        val padX: Float,
        val padY: Float,
    )

    /** Letterbox without stretching, then write a normalized RGB NCHW tensor. */
    private fun prepareInput(source: Bitmap): PreparedInput {
        val scale = minOf(
            inputWidth.toFloat() / source.width,
            inputHeight.toFloat() / source.height,
        )
        val resizedWidth = (source.width * scale).toInt().coerceAtLeast(1)
        val resizedHeight = (source.height * scale).toInt().coerceAtLeast(1)
        val padX = (inputWidth - resizedWidth) / 2f
        val padY = (inputHeight - resizedHeight) / 2f

        val letterboxed = Bitmap.createBitmap(inputWidth, inputHeight, Bitmap.Config.ARGB_8888)
        try {
            Canvas(letterboxed).apply {
                drawColor(Color.BLACK)
                drawBitmap(
                    source,
                    null,
                    RectF(padX, padY, padX + resizedWidth, padY + resizedHeight),
                    Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG),
                )
            }
            val pixels = IntArray(inputWidth * inputHeight)
            letterboxed.getPixels(pixels, 0, inputWidth, 0, 0, inputWidth, inputHeight)
            val planeSize = inputWidth * inputHeight
            val tensor = FloatArray(planeSize * 3)
            for (index in pixels.indices) {
                val pixel = pixels[index]
                tensor[index] = Color.red(pixel) / 255f
                tensor[planeSize + index] = Color.green(pixel) / 255f
                tensor[planeSize * 2 + index] = Color.blue(pixel) / 255f
            }
            return PreparedInput(tensor, scale, padX, padY)
        } finally {
            letterboxed.recycle()
        }
    }

    /** Converts YUV_420_888 to an upright bitmap; the original ImageProxy is still closed by the caller. */
    private fun imageProxyToUprightBitmap(proxy: ImageProxy): Bitmap {
        val width = proxy.width
        val height = proxy.height
        require(width > 0 && height > 0 && width % 2 == 0 && height % 2 == 0) {
            "Camera frame dimensions are not valid for YUV conversion."
        }
        val planes = proxy.planes
        require(planes.size >= 3) { "Camera did not provide YUV_420_888 planes." }
        val yPlane = planes[0]
        val uPlane = planes[1]
        val vPlane = planes[2]
        val yBuffer = yPlane.buffer.duplicate()
        val uBuffer = uPlane.buffer.duplicate()
        val vBuffer = vPlane.buffer.duplicate()
        val nv21 = ByteArray(width * height * 3 / 2)
        var outputIndex = 0

        for (row in 0 until height) {
            val rowStart = row * yPlane.rowStride
            for (column in 0 until width) {
                nv21[outputIndex++] = yBuffer.get(rowStart + column * yPlane.pixelStride)
            }
        }
        for (row in 0 until height / 2) {
            for (column in 0 until width / 2) {
                val vIndex = row * vPlane.rowStride + column * vPlane.pixelStride
                val uIndex = row * uPlane.rowStride + column * uPlane.pixelStride
                nv21[outputIndex++] = vBuffer.get(vIndex)
                nv21[outputIndex++] = uBuffer.get(uIndex)
            }
        }

        val encoded = ByteArrayOutputStream()
        check(YuvImage(nv21, ImageFormat.NV21, width, height, null)
            .compressToJpeg(Rect(0, 0, width, height), 82, encoded)
        ) { "Could not convert the camera frame for YOLO11n." }
        val raw = BitmapFactory.decodeByteArray(encoded.toByteArray(), 0, encoded.size())
            ?: throw IllegalStateException("Could not decode the camera frame for YOLO11n.")
        val rotation = proxy.imageInfo.rotationDegrees
        if (rotation == 0) return raw
        return try {
            Bitmap.createBitmap(
                raw, 0, 0, raw.width, raw.height,
                Matrix().apply { postRotate(rotation.toFloat()) },
                true,
            ).also { if (it !== raw) raw.recycle() }
        } catch (error: Throwable) {
            raw.recycle()
            throw error
        }
    }

    private fun flattenFloats(value: Any?): FloatArray {
        val values = ArrayList<Float>(outputLayout.featureCount * outputLayout.boxCount)
        fun append(node: Any?) {
            when (node) {
                is FloatArray -> node.forEach(values::add)
                is Array<*> -> node.forEach(::append)
                else -> throw IllegalStateException("YOLO11n returned an unsupported tensor type.")
            }
        }
        append(value)
        return values.toFloatArray()
    }

    override fun close() {
        runCatching { session.close() }
    }

    companion object {
        const val MODEL_NAME = "YOLO11n"

        // COCO's standard 80 detection classes, in the same order as the YOLO11n weights.
        val COCO80_LABELS = listOf(
            "person", "bicycle", "car", "motorcycle", "airplane", "bus", "train", "truck", "boat",
            "traffic light", "fire hydrant", "stop sign", "parking meter", "bench", "bird", "cat",
            "dog", "horse", "sheep", "cow", "elephant", "bear", "zebra", "giraffe", "backpack",
            "umbrella", "handbag", "tie", "suitcase", "frisbee", "skis", "snowboard", "sports ball",
            "kite", "baseball bat", "baseball glove", "skateboard", "surfboard", "tennis racket",
            "bottle", "wine glass", "cup", "fork", "knife", "spoon", "bowl", "banana", "apple",
            "sandwich", "orange", "broccoli", "carrot", "hot dog", "pizza", "donut", "cake", "chair",
            "couch", "potted plant", "bed", "dining table", "toilet", "TV", "laptop", "mouse",
            "remote", "keyboard", "cell phone", "microwave", "oven", "toaster", "sink",
            "refrigerator", "book", "clock", "vase", "scissors", "teddy bear", "hair drier",
            "toothbrush",
        )
    }
}
