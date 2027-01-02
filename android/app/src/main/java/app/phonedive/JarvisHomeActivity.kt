package app.phonedive

import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.animation.ValueAnimator
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import kotlin.math.cos
import kotlin.math.sin

/** Voice-first dark neon home screen for SADHIK JARVIS. */
class JarvisHomeActivity : ComponentActivity() {
    private val bg = 0xFF030711.toInt()
    private val panel = 0xFF0B1730.toInt()
    private val cyan = 0xFF22D3EE.toInt()
    private val muted = 0xFFB7C5DC.toInt()
    private val green = 0xFF2FE58D.toInt()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, stroke: Int = 0x55458DCC, radius: Int = 18) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
            setStroke(dp(1), stroke)
        }

    private fun text(value: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            gravity = Gravity.CENTER_VERTICAL
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun launch(intent: Intent?) {
        if (intent == null || runCatching { startActivity(intent) }.isFailure) {
            Toast.makeText(this, "This action is not available on this phone", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openMain(voice: Boolean = false) {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (voice) intent.putExtra("start_voice", true)
        launch(intent)
    }

    private fun app(packageName: String) =
        launch(packageManager.getLaunchIntentForPackage(packageName))

    private fun tile(symbol: String, title: String, accent: Int, action: () -> Unit) =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            background = rounded(panel, (accent and 0x00FFFFFF) or 0x66000000, 16)
            setPadding(dp(5), dp(10), dp(5), dp(10))
            addView(TextView(this@JarvisHomeActivity).apply {
                text = symbol
                textSize = 25f
                setTextColor(accent)
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(-1, dp(36)))
            addView(TextView(this@JarvisHomeActivity).apply {
                text = title
                textSize = 11.5f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setTypeface(typeface, Typeface.BOLD)
                maxLines = 2
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
            setOnClickListener { action() }
        }

    private fun addGrid(parent: LinearLayout, columns: Int, items: List<Triple<String, String, Pair<Int, () -> Unit>>>) {
        items.chunked(columns).forEach { group ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            group.forEach { (symbol, title, action) ->
                row.addView(tile(symbol, title, action.first, action.second),
                    LinearLayout.LayoutParams(0, dp(88), 1f).apply {
                        setMargins(dp(3), dp(3), dp(3), dp(3))
                    })
            }
            repeat(columns - group.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, dp(88), 1f))
            }
            parent.addView(row)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(20))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF02050D.toInt(), 0xFF07152C.toInt(), 0xFF090B1C.toInt())
            )
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val brandLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        brandLine.addView(text("SADHIK", 21f, Color.WHITE, true))
        brandLine.addView(text(" JARVIS", 21f, cyan, true))
        brand.addView(brandLine)
        brand.addView(text("YOUR PERSONAL AI AGENT", 9.5f, muted, true))
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(text("● READY", 11f, green, true).apply {
            setPadding(dp(10), dp(9), dp(10), dp(9))
            background = rounded(0xFF0B1C2B.toInt(), 0x5530E89A, 30)
        })
        header.addView(text("⚙", 22f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            background = rounded(panel, 0x665B8CFF, 30)
            setOnClickListener {
                launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
        }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginStart = dp(8) })
        page.addView(header, LinearLayout.LayoutParams(-1, dp(54)))

        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(17), dp(16), dp(17))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF0B1C38.toInt(), 0xFF10112C.toInt())
            ).apply {
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), 0x665CAEFF)
            }
        }
        hero.addView(text("Hey there...", 25f, cyan, true))
        hero.addView(text("How can I help you today?", 14f, Color.WHITE, true),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        hero.addView(text("THINK  •  PLAN  •  EXECUTE  •  VERIFY", 10f, green, true),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(15) })
        page.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })

        val voice = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, dp(13), 0, dp(8))
        }
        val orb = VoiceOrb()
        orb.contentDescription = "Tap to speak to SADHIK JARVIS"
        orb.isClickable = true
        orb.isFocusable = true
        orb.setOnClickListener { openMain(true) }
        voice.addView(orb, LinearLayout.LayoutParams(dp(148), dp(148)))
        voice.addView(text("TAP TO SPEAK", 14f, Color.WHITE, true).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        voice.addView(text("or open AI console", 11f, muted).apply { gravity = Gravity.CENTER })
        page.addView(voice)

        page.addView(text("⚡  QUICK ACTIONS", 17f, Color.WHITE, true),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(7) })
        val quick = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = rounded(0xAA081327.toInt())
        }
        addGrid(quick, 4, listOf(
            Triple("☎", "Call", Pair(green, { launch(Intent(Intent.ACTION_DIAL)) })),
            Triple("◉", "WhatsApp", Pair(green, { app("com.whatsapp") })),
            Triple("▶", "YouTube", Pair(0xFFFF5050.toInt(), { app("com.google.android.youtube") })),
            Triple("▦", "AI Console", Pair(cyan, { openMain() }))
        ))
        page.addView(quick)

        page.addView(text("✦  SMART FEATURES", 17f, Color.WHITE, true),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(17); bottomMargin = dp(7) })
        val smart = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = rounded(0xAA081327.toInt())
        }
        addGrid(smart, 4, listOf(
            Triple("▣", "Camera", Pair(cyan, { launch(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)) })),
            Triple("▧", "Gallery", Pair(0xFFB76BFF.toInt(), {
                launch(Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"))
            })),
            Triple("▤", "Files", Pair(0xFFFFB547.toInt(), {
                launch(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"))
            })),
            Triple("▶", "Video Editor", Pair(green, { launch(Intent(this, VideoEditActivity::class.java)) }))
        ))
        page.addView(smart)

        page.addView(text("🚀  MORE TOOLS", 17f, Color.WHITE, true),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(17); bottomMargin = dp(7) })
        val more = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = rounded(0xAA081327.toInt())
        }
        addGrid(more, 3, listOf(
            Triple("◎", "Web Search", Pair(0xFFB76BFF.toInt(), {
                launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com")))
            })),
            Triple("▣", "QR Scanner", Pair(cyan, { launch(Intent(this, CameraVisionActivity::class.java)) })),
            Triple("文", "Translate", Pair(0xFFFFB547.toInt(), {
                launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://translate.google.com")))
            })),
            Triple("⌂", "Home Control", Pair(green, { openMain() })),
            Triple("➤", "Navigation", Pair(0xFFFF6BAA.toInt(), {
                launch(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=")))
            })),
            Triple("✧", "AI Agent Mode", Pair(0xFFB76BFF.toInt(), { openMain(true) }))
        ))
        page.addView(more)

        page.addView(text("READY TO ASSIST  •  THINK → PLAN → EXECUTE → VERIFY", 10f, muted, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(13), dp(8), dp(13))
            background = rounded(0xFF0B1B30.toInt(), 0x5544C7E8, 18)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(15) })

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(page)
        }
        setContentView(scroll)
    }

    private inner class VoiceOrb : View(this@JarvisHomeActivity) {
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private var phase = 0f
        private var animator: ValueAnimator? = null

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            animator = ValueAnimator.ofFloat(0f, (Math.PI * 2).toFloat()).apply {
                duration = 2600L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { phase = it.animatedValue as Float; invalidate() }
                start()
            }
        }

        override fun onDetachedFromWindow() {
            animator?.cancel()
            animator = null
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val radius = width.coerceAtMost(height) / 2f - dp(8)
            fill.shader = RadialGradient(cx, cy, radius,
                intArrayOf(0x6635AFFF, 0x223D55FF, 0x00030A18), null, Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, radius, fill)
            fill.shader = null
            ring.color = 0xFF2BBAFF.toInt()
            ring.strokeWidth = dp(3).toFloat()
            canvas.drawCircle(cx, cy, radius * .87f, ring)
            ring.color = 0xFFB66BFF.toInt()
            ring.strokeWidth = dp(4).toFloat()
            canvas.drawArc(cx - radius * .95f, cy - radius * .95f, cx + radius * .95f, cy + radius * .95f,
                phase * 57.2958f, 110f, false, ring)
            fill.color = Color.WHITE
            canvas.drawRoundRect(cx - dp(9), cy - dp(24), cx + dp(9), cy + dp(12),
                dp(10).toFloat(), dp(10).toFloat(), fill)
            ring.color = Color.WHITE
            ring.strokeWidth = dp(3).toFloat()
            canvas.drawArc(cx - dp(19).toFloat(), cy - dp(11).toFloat(),
                cx + dp(19).toFloat(), cy + dp(24).toFloat(), 0f, 180f, false, ring)
            canvas.drawLine(cx, cy + dp(24), cx, cy + dp(34), ring)
            canvas.drawLine(cx - dp(10), cy + dp(34), cx + dp(10), cy + dp(34), ring)
            fill.color = cyan
            for (i in 0 until 4) {
                val a = phase.toDouble() + i * (Math.PI / 2.0)
                canvas.drawCircle(cx + cos(a).toFloat() * radius * .98f,
                    cy + sin(a).toFloat() * radius * .98f, dp(2).toFloat(), fill)
            }
        }
    }
}
