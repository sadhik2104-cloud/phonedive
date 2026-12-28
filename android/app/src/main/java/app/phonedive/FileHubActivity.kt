package app.phonedive

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.documentfile.provider.DocumentFile
import java.io.IOException
import java.util.Locale

/**
 * User-authorized document workspace built on Android's Storage Access Framework.
 * It never asks for broad storage permission or scans folders the user has not chosen.
 */
class FileHubActivity : ComponentActivity() {
    private val state by lazy { getSharedPreferences("jarvis_file_hub", MODE_PRIVATE) }
    private val folders = ArrayList<DocumentFile>()
    private var listContainer: LinearLayout? = null
    private var statusView: TextView? = null
    private var moveSource: Uri? = null

    private val chooseRoot = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data
        if (result.resultCode == RESULT_OK && uri != null) {
            persistTreePermission(uri, result.data?.flags ?: 0)
            val root = DocumentFile.fromTreeUri(this, uri)
            if (root != null) {
                folders.clear()
                folders.add(root)
                state.edit().putString("tree_uri", uri.toString()).apply()
                refresh()
            } else showStatus("Could not open the selected folder.")
        }
    }

    private val chooseMoveTarget = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data
        val sourceUri = moveSource
        moveSource = null
        if (result.resultCode == RESULT_OK && uri != null && sourceUri != null) {
            persistTreePermission(uri, result.data?.flags ?: 0)
            copyThenDelete(sourceUri, uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyLightEdgeToEdge(this)
        buildUi()
        val saved = state.getString("tree_uri", null)
        if (saved != null) {
            val uri = Uri.parse(saved)
            val granted = contentResolver.persistedUriPermissions.any {
                it.uri == uri && it.isReadPermission && it.isWritePermission
            }
            if (granted) DocumentFile.fromTreeUri(this, uri)?.let {
                folders.clear()
                folders.add(it)
            }
        }
        refresh()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18.dp(), 34.dp(), 18.dp(), 18.dp())
            setBackgroundColor(DivePalette.SKY_SHEET)
        }
        root.addView(TextView(this).apply {
            text = "SADHIK JARVIS · FILE HUB"
            textSize = 19f
            setTextColor(DivePalette.INK)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 6.dp() })
        statusView = TextView(this).apply {
            text = "Choose a folder to grant access."
            textSize = 12f
            setTextColor(DivePalette.DETAIL)
            gravity = Gravity.CENTER
        }
        root.addView(statusView, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 12.dp() })
        root.addView(actionButton("CHOOSE FOLDER") { chooseFolder() }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 8.dp() })

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        actions.addView(actionButton("NEW FILE") { createFile() }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = 5.dp() })
        actions.addView(actionButton("NEW FOLDER") { createFolder() }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = 5.dp() })
        root.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 8.dp() })

        val listScroll = ScrollView(this).apply {
            isFillViewport = true
            addView(LinearLayout(this@FileHubActivity).apply {
                orientation = LinearLayout.VERTICAL
                listContainer = this
            })
        }
        root.addView(listScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(TextView(this).apply {
            text = "Only the folder you select is accessible. Long-press an item for rename, move or delete."
            textSize = 11f
            setTextColor(DivePalette.DETAIL)
            gravity = Gravity.CENTER
            setPadding(4.dp(), 12.dp(), 4.dp(), 4.dp())
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(actionButton("CLOSE") { finish() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8.dp() })
        setContentView(root)
    }

    private fun chooseFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        )
        chooseRoot.launch(intent)
    }

    private fun chooseMoveFolder(uri: Uri) {
        moveSource = uri
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        )
        chooseMoveTarget.launch(intent)
    }

    private fun persistTreePermission(uri: Uri, resultFlags: Int) {
        val flags = resultFlags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        runCatching { contentResolver.takePersistableUriPermission(uri, flags) }
    }

    private fun refresh() {
        val box = listContainer ?: return
        box.removeAllViews()
        val current = folders.lastOrNull()
        if (current == null) {
            showStatus("Choose a folder. Android will ask you to grant access.")
            return
        }
        val path = folders.mapNotNull { it.name }.joinToString(" / ")
        showStatus((path.ifBlank { "Selected folder" }) + " · " + runCatching { current.listFiles().size }.getOrDefault(0) + " items")
        if (folders.size > 1) {
            box.addView(itemRow("‹  UP ONE FOLDER", "Navigate to parent") {
                folders.removeAt(folders.lastIndex)
                refresh()
            })
        }
        val items = runCatching { current.listFiles().toList() }.getOrElse {
            showStatus("Folder access failed: " + (it.message ?: "permission unavailable"))
            emptyList()
        }.sortedWith(compareByDescending<DocumentFile> { it.isDirectory }.thenBy { it.name.orEmpty().lowercase(Locale.ROOT) })
        if (items.isEmpty()) box.addView(itemRow("This folder is empty", "Create a file or folder above") {})
        items.forEach { item ->
            val name = item.name ?: "Unnamed item"
            val detail = if (item.isDirectory) "FOLDER" else (item.type ?: "FILE") + " · " + item.length() + " bytes"
            box.addView(itemRow(name, detail) {
                if (item.isDirectory) {
                    folders.add(item)
                    refresh()
                } else editFile(item)
            }.apply { setOnLongClickListener { showActions(item); true } })
        }
    }

    private fun itemRow(title: String, detail: String, click: () -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14.dp(), 12.dp(), 14.dp(), 12.dp())
            background = diveCardDrawable(resources.displayMetrics.density, 16f)
            isClickable = true
            isFocusable = true
            setOnClickListener { click() }
        }
        row.addView(TextView(this).apply {
            text = title
            textSize = 14f
            setTextColor(DivePalette.INK)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        row.addView(TextView(this).apply {
            text = detail
            textSize = 10.5f
            setTextColor(DivePalette.DETAIL)
        })
        row.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 7.dp() }
        return row
    }

    private fun showActions(item: DocumentFile) {
        val choices = if (item.isDirectory) arrayOf("Rename", "Delete") else arrayOf("Rename", "Move to another folder", "Delete")
        AlertDialog.Builder(this).setTitle(item.name ?: "File actions")
            .setItems(choices) { _, which ->
                when (choices[which]) {
                    "Rename" -> rename(item)
                    "Move to another folder" -> chooseMoveFolder(item.uri)
                    "Delete" -> confirmDelete(item)
                }
            }.show()
    }

    private fun createFile() {
        val name = EditText(this).apply {
            hint = "example.txt"
            setSingleLine(true)
            setTextColor(DivePalette.INK)
        }
        AlertDialog.Builder(this).setTitle("Create a text file").setView(name)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Create") { _, _ ->
                val fileName = safeName(name.text.toString())
                val dir = folders.lastOrNull()
                if (fileName == null || dir == null) return@setPositiveButton
                val file = runCatching { dir.createFile("text/plain", fileName) }.getOrNull()
                if (file == null) showStatus("Could not create file. Check folder write permission.")
                else {
                    refresh()
                    editFile(file)
                }
            }.show()
    }

    private fun createFolder() {
        val name = EditText(this).apply {
            hint = "Folder name"
            setSingleLine(true)
            setTextColor(DivePalette.INK)
        }
        AlertDialog.Builder(this).setTitle("Create folder").setView(name)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Create") { _, _ ->
                val folderName = safeName(name.text.toString())
                val dir = folders.lastOrNull()
                if (folderName == null || dir == null) return@setPositiveButton
                val created = runCatching { dir.createDirectory(folderName) }.getOrNull()
                showStatus(if (created != null) "Folder created." else "Could not create folder.")
                refresh()
            }.show()
    }

    private fun editFile(file: DocumentFile) {
        val name = file.name.orEmpty()
        val extAllowed = listOf(".txt", ".md", ".json", ".csv", ".xml", ".log", ".kt", ".py", ".html", ".css").any {
            name.lowercase(Locale.ROOT).endsWith(it)
        }
        val textMime = file.type?.startsWith("text/") == true || extAllowed
        if (!textMime || file.length() > MAX_EDIT_BYTES) {
            showStatus("Preview/edit is limited to text files up to 1 MB.")
            return
        }
        val contents = try {
            contentResolver.openInputStream(file.uri)?.bufferedReader()?.use { it.readText() }
                ?: throw IOException("No read permission")
        } catch (error: Exception) {
            showStatus("Read failed: " + (error.message ?: "unknown error"))
            return
        }
        val editor = EditText(this).apply {
            setText(contents)
            setTextColor(DivePalette.INK)
            setHintTextColor(DivePalette.DETAIL)
            setBackground(diveQuietPill(resources.displayMetrics.density, 12f))
            setPadding(12.dp(), 10.dp(), 12.dp(), 10.dp())
            gravity = Gravity.TOP or Gravity.START
            minLines = 8
            maxLines = 18
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        AlertDialog.Builder(this).setTitle("Edit · " + name).setView(editor)
            .setNegativeButton("Close", null)
            .setPositiveButton("Save") { _, _ ->
                try {
                    contentResolver.openOutputStream(file.uri, "wt")?.bufferedWriter()?.use { it.write(editor.text.toString()) }
                        ?: throw IOException("No write permission")
                    showStatus("Saved " + name)
                } catch (error: Exception) {
                    showStatus("Save failed: " + (error.message ?: "unknown error"))
                }
                refresh()
            }.show()
    }

    private fun rename(item: DocumentFile) {
        val input = EditText(this).apply {
            setText(item.name.orEmpty())
            setSingleLine(true)
            setTextColor(DivePalette.INK)
        }
        AlertDialog.Builder(this).setTitle("Rename").setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Rename") { _, _ ->
                val name = safeName(input.text.toString())
                val ok = name != null && runCatching { item.renameTo(name) }.getOrDefault(false)
                showStatus(if (ok) "Renamed." else "Rename failed. This provider may not support it.")
                refresh()
            }.show()
    }

    private fun confirmDelete(item: DocumentFile) {
        AlertDialog.Builder(this).setTitle("Delete " + (item.name ?: "item") + "?")
            .setMessage("This permanently deletes the selected item from the chosen folder.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                val ok = runCatching { item.delete() }.getOrDefault(false)
                showStatus(if (ok) "Deleted." else "Delete failed.")
                refresh()
            }.show()
    }

    /** Copy is verified before the original is removed; a failed copy preserves the source. */
    private fun copyThenDelete(sourceUri: Uri, destinationTree: Uri) {
        val source = DocumentFile.fromSingleUri(this, sourceUri)
        val destination = DocumentFile.fromTreeUri(this, destinationTree)
        if (source == null || destination == null || source.isDirectory) {
            showStatus("Only individual files can be moved. The original was not changed.")
            return
        }
        val originalName = source.name ?: "file"
        val targetName = uniqueName(destination, originalName)
        val created = runCatching {
            destination.createFile(source.type ?: "application/octet-stream", targetName)
        }.getOrNull()
        if (created == null) {
            showStatus("Move failed: destination folder is not writable. Original preserved.")
            return
        }
        try {
            val sourceDigest = java.security.MessageDigest.getInstance("SHA-256")
            val copiedBytes = contentResolver.openInputStream(sourceUri)?.use { input ->
                contentResolver.openOutputStream(created.uri)?.use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var count = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        sourceDigest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        count += read
                    }
                    output.flush()
                    count
                } ?: throw IOException("Destination could not be written")
            } ?: throw IOException("Source could not be read")

            // Re-open the destination and verify both byte count and content digest before deleting source.
            val destinationDigest = java.security.MessageDigest.getInstance("SHA-256")
            val verifiedBytes = contentResolver.openInputStream(created.uri)?.use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var count = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    destinationDigest.update(buffer, 0, read)
                    count += read
                }
                count
            } ?: throw IOException("Copied file could not be read back")

            if (verifiedBytes != copiedBytes || !sourceDigest.digest().contentEquals(destinationDigest.digest())) {
                throw IOException("Destination copy failed integrity verification")
            }

            if (source.delete()) showStatus("Moved " + originalName + " · SHA-256 verified")
            else showStatus("Copy verified at destination, but original could not be deleted. Check both folders.")
            refresh()
        } catch (error: Exception) {
            runCatching { created.delete() }
            showStatus("Move failed: " + (error.message ?: "unknown error") + ". Original preserved.")
        }
    }

    private fun uniqueName(directory: DocumentFile, original: String): String {
        if (directory.findFile(original) == null) return original
        val dot = original.lastIndexOf('.')
        val base = if (dot > 0) original.substring(0, dot) else original
        val extension = if (dot > 0) original.substring(dot) else ""
        var index = 1
        while (directory.findFile(base + " (copy " + index + ")" + extension) != null && index < 1000) index++
        return base + " (copy " + index + ")" + extension
    }

    private fun safeName(raw: String): String? {
        val name = raw.trim()
        if (name.isBlank() || name.length > 120 || name == "." || name == ".." || name.contains('/') || name.contains('\\')) return null
        return name
    }

    private fun actionButton(label: String, action: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 12f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(10.dp(), 13.dp(), 10.dp(), 13.dp())
        background = diveGradientPill(resources.displayMetrics.density, DivePalette.SKY_START, DivePalette.SKY_DEEP)
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }

    private fun showStatus(message: String) {
        statusView?.text = message
        if (message.contains("failed", true) || message.contains("could not", true)) {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun Int.dp(): Int = (this * resources.displayMetrics.density).toInt()

    override fun onBackPressed() {
        if (folders.size > 1) {
            folders.removeAt(folders.lastIndex)
            refresh()
        } else super.onBackPressed()
    }

    companion object {
        private const val MAX_EDIT_BYTES = 1024L * 1024L
    }
}
