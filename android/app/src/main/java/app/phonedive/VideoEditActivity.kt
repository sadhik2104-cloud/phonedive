@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.phonedive

import android.content.ContentValues
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.TextOverlay
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.google.common.collect.ImmutableList
import java.io.File

/** Simple editor: trim, merge clips, add a picture or text overlay, and mix in a sound. */
class VideoEditActivity : ComponentActivity() {
    private var clips: List<Uri> = emptyList()
    private var picture: Uri? = null
    private var sound: Uri? = null
    private var textColor = android.graphics.Color.WHITE
    private var transformer: Transformer? = null

    private lateinit var status: TextView
    private lateinit var start: EditText
    private lateinit var end: EditText
    private lateinit var caption: EditText

    private val pickClips = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        clips = it; show("${it.size} clip(s) selected. They are joined in this order.")
    }
    private val pickPicture = registerForActivityResult(ActivityResultContracts.OpenDocument()) {
        picture = it; show(if (it != null) "Picture added." else "No picture.")
    }
    private val pickSound = registerForActivityResult(ActivityResultContracts.OpenDocument()) {
        sound = it; show(if (it != null) "Sound added." else "No sound.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
        }
        fun button(label: String, action: () -> Unit) = page.addView(Button(this).apply {
            text = label; isAllCaps = false; setOnClickListener { action() }
        })
        fun field(label: String) = EditText(this).apply { hint = label; isSingleLine = true; page.addView(this) }

        button("Choose videos (first to last)") { pickClips.launch(arrayOf("video/*")) }
        start = field("Trim: start second (first clip)")
        end = field("Trim: end second (first clip)")
        button("Add comedy picture or sticker") { pickPicture.launch(arrayOf("image/*")) }
        caption = field("Text on video")
        val colors = listOf("White" to android.graphics.Color.WHITE, "Yellow" to android.graphics.Color.YELLOW,
            "Red" to android.graphics.Color.RED, "Green" to android.graphics.Color.GREEN, "Black" to android.graphics.Color.BLACK)
        val row = LinearLayout(this)
        colors.forEach { (name, value) ->
            row.addView(Button(this).apply {
                text = name; isAllCaps = false; textSize = 12f
                setOnClickListener { textColor = value; show("Text color: $name") }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        page.addView(row)
        button("Add sound or music") { pickSound.launch(arrayOf("audio/*")) }
        button("Export video") { export() }
        status = TextView(this).apply { textSize = 15f; page.addView(this) }
        setContentView(ScrollView(this).apply { addView(page) })
    }

    private fun show(message: String) { status.text = message }

    private fun export() {
        if (clips.isEmpty()) return show("Choose at least one video first.")
        if (transformer != null) return show("An export is already running.")
        val from = ((start.text.toString().toDoubleOrNull() ?: 0.0) * 1000).toLong()
        val to = end.text.toString().toDoubleOrNull()?.let { (it * 1000).toLong() }
        if (from < 0 || (to != null && to <= from)) return show("End must be after start.")

        val overlays = mutableListOf<TextureOverlay>()
        picture?.let { overlays.add(BitmapOverlay.createStaticBitmapOverlay(this, it, OverlaySettings.Builder().build())) }
        val words = caption.text.toString().trim()
        if (words.isNotEmpty()) {
            val styled = SpannableString(words)
            styled.setSpan(ForegroundColorSpan(textColor), 0, words.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            overlays.add(TextOverlay.createStaticTextOverlay(styled))
        }
        val video = mutableListOf<Effect>(Presentation.createForHeight(720))
        if (overlays.isNotEmpty()) video.add(OverlayEffect(ImmutableList.copyOf(overlays)))

        val items = clips.mapIndexed { index, uri ->
            val media = MediaItem.Builder().setUri(uri)
            if (index == 0 && (from > 0 || to != null)) {
                val clip = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(from)
                if (to != null) clip.setEndPositionMs(to)
                media.setClippingConfiguration(clip.build())
            }
            EditedMediaItem.Builder(media.build()).setEffects(Effects(emptyList(), video)).build()
        }
        val sequences = mutableListOf(EditedMediaItemSequence.Builder(items).build())
        sound?.let {
            val track = EditedMediaItem.Builder(MediaItem.fromUri(it)).setRemoveVideo(true).build()
            sequences.add(EditedMediaItemSequence.Builder(listOf(track)).setIsLooping(true).build())
        }

        val output = File(cacheDir, "jarvis_edit.mp4").apply { delete() }
        transformer = Transformer.Builder(this).addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                transformer = null
                save(output)
            }
            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                transformer = null
                show("Export failed: ${exportException.errorCodeName}")
            }
        }).build().also { it.start(Composition.Builder(sequences).build(), output.absolutePath) }
        show("Exporting. Keep this screen open.")
    }

    private fun save(file: File) {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "jarvis_${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/JARVIS")
        }
        val saved = runCatching {
            val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)!!
            contentResolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
        }
        show(if (saved.isSuccess) "Saved in Movies/JARVIS." else "Could not save the video.")
    }

    override fun onDestroy() {
        transformer?.cancel()
        transformer = null
        super.onDestroy()
    }
}
