package app.phonedive

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/** User-initiated encrypted cross-device transfer. No account, cloud service or secrets are synced. */
class SyncBundleActivity : ComponentActivity() {
    private lateinit var passphrase: EditText
    private lateinit var status: TextView

    private val createBundle = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) writeEncryptedBundle(uri)
    }
    private val openBundle = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) readEncryptedBundle(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyLightEdgeToEdge(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(22.dp(), 30.dp(), 22.dp(), 22.dp())
            setBackgroundColor(DivePalette.SKY_SHEET)
        }
        root.addView(TextView(this).apply {
            text = "SADHIK JARVIS · ENCRYPTED SYNC"
            textSize = 19f
            setTextColor(DivePalette.INK)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 12.dp() })
        root.addView(TextView(this).apply {
            text = "Transfer personal memory, app notes and response preferences between Android and iPhone. Both devices use the same passphrase. No cloud account is required."
            textSize = 14f
            setTextColor(DivePalette.DETAIL)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 18.dp() })
        passphrase = EditText(this).apply {
            hint = "Shared sync passphrase (10+ characters)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            setTextColor(DivePalette.INK)
            setHintTextColor(DivePalette.DETAIL)
            setPadding(14.dp(), 12.dp(), 14.dp(), 12.dp())
            background = diveGradientPill(resources.displayMetrics.density, 0xFFE2EBF4.toInt(), 0xFFE2EBF4.toInt())
        }
        root.addView(passphrase, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 12.dp() })
        status = TextView(this).apply {
            text = "Included: personal memory, app notes, language, response style and voice speed. Excluded: AI API keys, sign-in tokens, device permissions and phone history."
            textSize = 12f
            setTextColor(DivePalette.DETAIL)
            gravity = Gravity.CENTER
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 18.dp() })
        root.addView(actionButton("EXPORT ENCRYPTED SYNC BUNDLE") { exportBundle() }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 10.dp() })
        root.addView(actionButton("IMPORT SYNC BUNDLE") { importBundle() }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 10.dp() })
        root.addView(actionButton("CLOSE") { finish() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8.dp() })
        setContentView(root)
    }

    private fun exportBundle() {
        val password = passphrase.text?.toString().orEmpty()
        if (password.length < 10) {
            status.text = "Use a strong passphrase with at least 10 characters."
            return
        }
        createBundle.launch("SADHIK-JARVIS-Sync.sjx")
    }

    private fun writeEncryptedBundle(uri: Uri) {
        val password = passphrase.text?.toString().orEmpty()
        try {
            val bytes = PortableSyncBundle.encrypt(buildPayload(), password)
            contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }
                ?: throw IllegalStateException("The selected storage provider could not write the bundle.")
            status.text = "Encrypted sync bundle exported. Import this file on the other device using the same passphrase."
            passphrase.setText("")
            Toast.makeText(this, "Encrypted sync bundle exported", Toast.LENGTH_LONG).show()
        } catch (error: Exception) {
            status.text = error.message ?: "Could not export the sync bundle."
        }
    }

    private fun importBundle() {
        val password = passphrase.text?.toString().orEmpty()
        if (password.length < 10) {
            status.text = "Enter the same 10+ character passphrase used when the file was exported."
            return
        }
        openBundle.launch(arrayOf("*/*"))
    }

    private fun readEncryptedBundle(uri: Uri) {
        val password = passphrase.text?.toString().orEmpty()
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("The selected sync file could not be read.")
            val payload = PortableSyncBundle.decrypt(bytes, password)
            AlertDialog.Builder(this)
                .setTitle("Import encrypted JARVIS data?")
                .setMessage("This merges app notes and imports personal memory and response preferences. AI keys, login tokens and device permissions are never imported.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Import") { _, _ ->
                    applyPayload(payload)
                    passphrase.setText("")
                    status.text = "Encrypted sync bundle imported successfully."
                    Toast.makeText(this, "JARVIS sync complete", Toast.LENGTH_LONG).show()
                }
                .show()
        } catch (error: Exception) {
            status.text = error.message ?: "Could not decrypt this bundle. Check the passphrase and file."
        }
    }

    private fun buildPayload() = org.json.JSONObject().apply {
        put("version", 1)
        put("personal_memory", AgentService.instance?.memory?.personalMemory() ?: Memory(this@SyncBundleActivity, Prefs(this@SyncBundleActivity)).personalMemory())
        put("app_notes", org.json.JSONObject().apply {
            Memory(this@SyncBundleActivity, Prefs(this@SyncBundleActivity)).allAppNotes().forEach { (key, value) -> put(key, value) }
        })
        val prefs = Prefs(this@SyncBundleActivity)
        put("response_style", prefs.responseStyle)
        put("response_length", prefs.responseLength)
        put("language_mode", prefs.languageMode)
        put("voice_speed_percent", (prefs.voiceSpeed * 100f).toInt())
        put("affective_adaptation", prefs.affectiveAdaptationEnabled)
    }

    private fun applyPayload(payload: org.json.JSONObject) {
        val prefs = Prefs(this)
        val memory = AgentService.instance?.memory ?: Memory(this, prefs)
        memory.setPersonalMemory(payload.optString("personal_memory"))
        val notes = payload.optJSONObject("app_notes") ?: org.json.JSONObject()
        notes.keys().forEach { key ->
            memory.setAppNote(key, notes.optString(key))
        }
        prefs.responseStyle = payload.optString("response_style", prefs.responseStyle)
        prefs.responseLength = payload.optString("response_length", prefs.responseLength)
        prefs.languageMode = payload.optString("language_mode", prefs.languageMode)
        if (payload.has("voice_speed_percent")) prefs.voiceSpeed = (payload.optInt("voice_speed_percent", 120) / 100f)
        prefs.affectiveAdaptationEnabled = payload.optBoolean("affective_adaptation", prefs.affectiveAdaptationEnabled)
        AgentService.instance?.applySettings()
    }

    private fun actionButton(label: String, click: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 13f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(android.graphics.Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(12.dp(), 14.dp(), 12.dp(), 14.dp())
        background = diveGradientPill(resources.displayMetrics.density, DivePalette.SKY_START, DivePalette.SKY_DEEP)
        setOnClickListener { click() }
    }

    private fun Int.dp() = (this * resources.displayMetrics.density).toInt()
}
