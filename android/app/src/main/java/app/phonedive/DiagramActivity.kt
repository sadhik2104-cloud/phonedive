package app.phonedive

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Full-screen, touch-rotatable 3D-style diagram surface generated from a bounded scene spec. */
class DiagramActivity : Activity() {
    private var diagramView: DiagramCanvasView? = null

    override fun onResume() {
        super.onResume()
        diagramView?.startAutoRotation()
    }

    override fun onPause() {
        diagramView?.stopAutoRotation()
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            window.insetsController?.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        val raw = intent.getStringExtra(EXTRA_SCENE).orEmpty()
        val spec = DiagramSpecParser.parse(raw)
        if (spec == null) {
            setContentView(TextView(this).apply {
                text = "The 3D design data could not be read. Please ask JARVIS to create the diagram again."
                textSize = 16f
                setTextColor(Color.DKGRAY)
                gravity = Gravity.CENTER
                setPadding(28, 28, 28, 28)
            })
            return
        }

        val density = resources.displayMetrics.density
        fun dp(v: Float) = (v * density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(248, 249, 253))
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), dp(12f), dp(14f), dp(10f))
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(this).apply {
            text = spec.title
            textSize = 19f
            setTextColor(Color.rgb(25, 30, 45))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        titleCol.addView(TextView(this).apply {
            text = "3D CONCEPT VIEW"
            textSize = 10f
            letterSpacing = 0.12f
            setTextColor(Color.rgb(112, 118, 137))
        })
        top.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(Button(this).apply {
            text = "Close"
            isAllCaps = false
            setOnClickListener { finish() }
        })
        root.addView(top, LinearLayout.LayoutParams(-1, -2))

        val drawing = DiagramCanvasView(this, spec)
        diagramView = drawing
        root.addView(drawing, LinearLayout.LayoutParams(-1, 0, 1f))

        root.addView(TextView(this).apply {
            text = spec.caption
            textSize = 13f
            setTextColor(Color.rgb(58, 65, 82))
            setPadding(dp(18f), dp(12f), dp(18f), dp(8f))
        })
        root.addView(TextView(this).apply {
            text = "Drag to rotate  •  Pinch to zoom  •  Conceptual geometry, not a manufacturing drawing"
            textSize = 11f
            setTextColor(Color.rgb(125, 130, 146))
            gravity = Gravity.CENTER
            setPadding(dp(12f), dp(4f), dp(12f), dp(14f))
        })
        setContentView(root)
    }

    companion object {
        const val EXTRA_SCENE = "app.phonedive.extra.DIAGRAM_SCENE"
    }
}

private data class DiagramPoint(val x: Float, val y: Float, val depth: Float)
private data class DiagramFace(val indices: IntArray, val depth: Float, val shade: Float)

/** Lightweight isometric renderer: no external 3D engine, model download, or cloud image quota. */
private class DiagramCanvasView(context: Context, private val spec: DiagramSpec) : View(context) {
    private val density = resources.displayMetrics.density
    private var yaw = -0.62f
    private var pitch = 0.48f
    private var zoom = 1f
    private var downX = 0f
    private var downY = 0f
    private var autoRotationEnabled = false
    private val rotationFrame = object : Runnable {
        override fun run() {
            if (!autoRotationEnabled || !isAttachedToWindow) return
            yaw = (yaw + 0.0022f) % (2f * PI.toFloat())
            invalidate()
            postDelayed(this, 40L)
        }
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.35f * density
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        color = Color.rgb(36, 42, 59)
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(32, 38, 54)
        textSize = 11.5f * density
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x1B6B7280
        strokeWidth = 0.8f * density
    }
    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoom = (zoom * detector.scaleFactor).coerceIn(0.55f, 1.9f)
            invalidate()
            return true
        }
    })

    fun startAutoRotation() {
        if (autoRotationEnabled) return
        autoRotationEnabled = true
        if (isAttachedToWindow) post(rotationFrame)
    }

    fun stopAutoRotation() {
        autoRotationEnabled = false
        removeCallbacks(rotationFrame)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (autoRotationEnabled) post(rotationFrame)
    }

    override fun onDetachedFromWindow() {
        stopAutoRotation()
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount == 1 && !scaleDetector.isInProgress) {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    yaw += dx * 0.008f
                    pitch = (pitch + dy * 0.006f).coerceIn(-0.95f, 0.95f)
                    downX = event.x
                    downY = event.y
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> return true
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.rgb(248, 249, 253))
        // Auto-rotation is scheduled only while the activity is resumed and this view is attached.
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w * 0.5f
        val cy = h * 0.53f
        val unit = min(w, h) * 0.095f * zoom
        drawGroundGrid(canvas, cx, cy, unit)
        val sorted = spec.objects.sortedBy { it.y }
        sorted.forEach { obj ->
            when (obj.type) {
                "sphere" -> drawSphere(canvas, obj, cx, cy, unit)
                "cylinder" -> drawCylinder(canvas, obj, cx, cy, unit)
                else -> drawBox(canvas, obj, cx, cy, unit)
            }
        }
        fill.shader = null
    }

    private fun project(x: Float, y: Float, z: Float, cx: Float, cy: Float, unit: Float): DiagramPoint {
        val ca = cos(yaw)
        val sa = sin(yaw)
        val ce = cos(pitch)
        val se = sin(pitch)
        val rx = x * ca - z * sa
        val rz = x * sa + z * ca
        val ry = y * ce - rz * se
        val depth = y * se + rz * ce
        return DiagramPoint(cx + rx * unit, cy - ry * unit, depth)
    }

    private fun drawGroundGrid(canvas: Canvas, cx: Float, cy: Float, unit: Float) {
        for (i in -4..4) {
            val a = project(i.toFloat(), -1.8f, -4f, cx, cy, unit)
            val b = project(i.toFloat(), -1.8f, 4f, cx, cy, unit)
            val c = project(-4f, -1.8f, i.toFloat(), cx, cy, unit)
            val d = project(4f, -1.8f, i.toFloat(), cx, cy, unit)
            canvas.drawLine(a.x, a.y, b.x, b.y, grid)
            canvas.drawLine(c.x, c.y, d.x, d.y, grid)
        }
    }

    private fun drawBox(canvas: Canvas, obj: DiagramObject, cx: Float, cy: Float, unit: Float) {
        val hx = obj.width / 2f
        val hy = obj.height / 2f
        val hz = obj.depth / 2f
        val vertices = listOf(
            project(obj.x - hx, obj.y - hy, obj.z - hz, cx, cy, unit),
            project(obj.x + hx, obj.y - hy, obj.z - hz, cx, cy, unit),
            project(obj.x + hx, obj.y + hy, obj.z - hz, cx, cy, unit),
            project(obj.x - hx, obj.y + hy, obj.z - hz, cx, cy, unit),
            project(obj.x - hx, obj.y - hy, obj.z + hz, cx, cy, unit),
            project(obj.x + hx, obj.y - hy, obj.z + hz, cx, cy, unit),
            project(obj.x + hx, obj.y + hy, obj.z + hz, cx, cy, unit),
            project(obj.x - hx, obj.y + hy, obj.z + hz, cx, cy, unit),
        )
        val faces = listOf(
            DiagramFace(intArrayOf(0, 1, 2, 3), (0..3).map { vertices[it].depth }.average().toFloat(), 0.70f),
            DiagramFace(intArrayOf(4, 5, 6, 7), (4..7).map { vertices[it].depth }.average().toFloat(), 1.04f),
            DiagramFace(intArrayOf(0, 1, 5, 4), listOf(0,1,5,4).map { vertices[it].depth }.average().toFloat(), 0.84f),
            DiagramFace(intArrayOf(3, 2, 6, 7), listOf(3,2,6,7).map { vertices[it].depth }.average().toFloat(), 0.92f),
            DiagramFace(intArrayOf(0, 3, 7, 4), listOf(0,3,7,4).map { vertices[it].depth }.average().toFloat(), 0.78f),
            DiagramFace(intArrayOf(1, 2, 6, 5), listOf(1,2,6,5).map { vertices[it].depth }.average().toFloat(), 0.98f),
        ).sortedBy { it.depth }
        val base = parseColor(obj.color)
        for (face in faces) {
            val path = Path()
            face.indices.forEachIndexed { i, index ->
                val p = vertices[index]
                if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            path.close()
            fill.color = shade(base, face.shade)
            canvas.drawPath(path, fill)
            canvas.drawPath(path, edge)
        }
        val top = project(obj.x, obj.y + hy, obj.z, cx, cy, unit)
        if (obj.label.isNotBlank()) drawLabel(canvas, obj.label, top.x, top.y - 5f * density)
    }

    private fun drawCylinder(canvas: Canvas, obj: DiagramObject, cx: Float, cy: Float, unit: Float) {
        val radius = max(obj.width, obj.depth) * 0.5f
        val segments = 20
        val sideFaces = ArrayList<Pair<Float, Path>>()
        val topPoints = ArrayList<DiagramPoint>()
        for (i in 0 until segments) {
            val a0 = (2.0 * PI * i / segments).toFloat()
            val a1 = (2.0 * PI * (i + 1) / segments).toFloat()
            val x0 = obj.x + cos(a0) * radius
            val z0 = obj.z + sin(a0) * radius
            val x1 = obj.x + cos(a1) * radius
            val z1 = obj.z + sin(a1) * radius
            val bottom0 = project(x0, obj.y - obj.height / 2f, z0, cx, cy, unit)
            val bottom1 = project(x1, obj.y - obj.height / 2f, z1, cx, cy, unit)
            val top0 = project(x0, obj.y + obj.height / 2f, z0, cx, cy, unit)
            val top1 = project(x1, obj.y + obj.height / 2f, z1, cx, cy, unit)
            topPoints += top0
            val path = Path().apply {
                moveTo(bottom0.x, bottom0.y)
                lineTo(bottom1.x, bottom1.y)
                lineTo(top1.x, top1.y)
                lineTo(top0.x, top0.y)
                close()
            }
            sideFaces += ((bottom0.depth + bottom1.depth + top0.depth + top1.depth) / 4f) to path
        }
        val base = parseColor(obj.color)
        sideFaces.sortedBy { it.first }.forEachIndexed { i, pair ->
            fill.color = shade(base, 0.72f + 0.30f * (i.toFloat() / segments))
            canvas.drawPath(pair.second, fill)
            canvas.drawPath(pair.second, edge)
        }
        val topPath = Path()
        topPoints.forEachIndexed { i, p -> if (i == 0) topPath.moveTo(p.x, p.y) else topPath.lineTo(p.x, p.y) }
        topPath.close()
        fill.color = shade(base, 1.12f)
        canvas.drawPath(topPath, fill)
        canvas.drawPath(topPath, edge)
        val top = project(obj.x, obj.y + obj.height / 2f, obj.z, cx, cy, unit)
        if (obj.label.isNotBlank()) drawLabel(canvas, obj.label, top.x, top.y - 5f * density)
    }

    private fun drawSphere(canvas: Canvas, obj: DiagramObject, cx: Float, cy: Float, unit: Float) {
        val p = project(obj.x, obj.y, obj.z, cx, cy, unit)
        val radius = max(obj.width, max(obj.height, obj.depth)) * 0.5f * unit
        val base = parseColor(obj.color)
        fill.shader = RadialGradient(
            p.x - radius * 0.28f, p.y - radius * 0.34f, radius * 1.45f,
            intArrayOf(Color.WHITE, shade(base, 1.10f), shade(base, 0.62f)),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(p.x, p.y, radius, fill)
        fill.shader = null
        canvas.drawCircle(p.x, p.y, radius, edge)
        if (obj.label.isNotBlank()) drawLabel(canvas, obj.label, p.x, p.y - radius - 6f * density)
    }

    private fun drawLabel(canvas: Canvas, text: String, x: Float, y: Float) {
        val width = label.measureText(text.take(38))
        val rect = RectF(x - width / 2f - 7f * density, y - 15f * density, x + width / 2f + 7f * density, y + 4f * density)
        fill.color = 0xEFFFFFFF.toInt()
        canvas.drawRoundRect(rect, 6f * density, 6f * density, fill)
        label.color = Color.rgb(35, 41, 56)
        canvas.drawText(text.take(38), x, y, label)
    }

    private fun parseColor(value: String): Int = runCatching { Color.parseColor(value) }.getOrDefault(Color.rgb(139, 92, 246))

    private fun shade(color: Int, factor: Float): Int {
        val r = (Color.red(color) * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }
}
