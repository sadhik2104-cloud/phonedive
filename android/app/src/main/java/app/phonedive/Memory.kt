package app.phonedive

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One semantic action inside a learned macro (resolves by viewId/label, not fragile pixels). */
data class MacroStep(
    val pkg: String,
    val verb: String,         // "open" | "tap" | "long" | "type" | "enter" | "scroll" | "back" | "home" | "teleport"
    val label: String = "",
    val viewId: String = "",
    val text: String = "",
    val word: String = "",
    val gridX: Int = -1,
    val gridY: Int = -1,
) {
    fun toJson() = JSONObject()
        .put("pkg", pkg).put("verb", verb).put("label", label).put("viewId", viewId)
        .put("text", text).put("word", word).put("gx", gridX).put("gy", gridY)

    companion object {
        fun fromJson(o: JSONObject) = MacroStep(
            pkg = o.optString("pkg"),
            verb = o.optString("verb"),
            label = o.optString("label"),
            viewId = o.optString("viewId"),
            text = o.optString("text"),
            word = o.optString("word"),
            gridX = o.optInt("gx", -1),
            gridY = o.optInt("gy", -1),
        )
    }
}

data class SkillMacro(
    val name: String,
    val trigger: String,
    val steps: List<MacroStep>,
    val taughtByUser: Boolean = false,
    var runs: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
) {
    fun toJson() = JSONObject()
        .put("name", name).put("trigger", trigger).put("taught", taughtByUser)
        .put("runs", runs).put("created", createdAt)
        .put("steps", JSONArray().apply { steps.forEach { put(it.toJson()) } })

    companion object {
        fun fromJson(o: JSONObject): SkillMacro {
            val arr = o.optJSONArray("steps") ?: JSONArray()
            val list = (0 until arr.length()).map { MacroStep.fromJson(arr.getJSONObject(it)) }
            return SkillMacro(
                name = o.optString("name"),
                trigger = o.optString("trigger"),
                steps = list,
                taughtByUser = o.optBoolean("taught", false),
                runs = o.optInt("runs", 0),
                createdAt = o.optLong("created", System.currentTimeMillis()),
            )
        }
    }
}

/**
 * Local Skill Memory ("Do once -> instant forever") + "Teach by Showing" recorder + Per-App Notes.
 * Personal memory, notes and macros are encrypted with Android Keystore; legacy private files migrate on load.
 */
class Memory(context: Context, private val prefs: Prefs = Prefs(context)) {
    private val macrosFile = File(context.filesDir, "macros.json")
    private val notesFile = File(context.filesDir, "app_notes.json")
    private val profileFile = File(context.filesDir, "personal_memory.txt")

    private val macros = ArrayList<SkillMacro>()
    private val appNotes = LinkedHashMap<String, String>()
    private var personalProfile = ""

    // Active "Teach by Showing" recording session.
    var recordingName: String? = null
        private set
    private val recorded = ArrayList<MacroStep>()
    val isRecording get() = recordingName != null

    init { load() }

    @Synchronized fun load() {
        macros.clear()
        val macroJson = loadEncryptedOrMigrate(prefs.savedSkillMacros, macrosFile) { prefs.savedSkillMacros = it }
        runCatching {
            if (!macroJson.isNullOrBlank()) {
                val arr = JSONArray(macroJson)
                for (i in 0 until arr.length()) macros += SkillMacro.fromJson(arr.getJSONObject(i))
            }
        }

        appNotes.clear()
        val noteJson = loadEncryptedOrMigrate(prefs.savedAppNotes, notesFile) { prefs.savedAppNotes = it }
        runCatching {
            if (!noteJson.isNullOrBlank()) {
                val obj = JSONObject(noteJson)
                obj.keys().forEach { k -> appNotes[k] = obj.optString(k) }
            }
        }

        personalProfile = loadEncryptedOrMigrate(prefs.savedPersonalMemory, profileFile) {
            prefs.savedPersonalMemory = it
        }.orEmpty().take(MAX_PERSONAL_MEMORY_CHARS)
    }

    /**
     * Migrates legacy private-file data to Android Keystore-backed encrypted preferences.
     * The plaintext file is deleted only after the encrypted write succeeds.
     */
    private fun loadEncryptedOrMigrate(
        encrypted: String?,
        legacyFile: File,
        saveEncrypted: (String) -> Unit,
    ): String? {
        if (encrypted != null) {
            runCatching { if (legacyFile.exists()) legacyFile.delete() }
            return encrypted
        }
        val legacy = runCatching { if (legacyFile.exists()) legacyFile.readText() else null }.getOrNull()
            ?: return null
        return runCatching {
            saveEncrypted(legacy)
            legacyFile.delete()
            legacy
        }.onFailure {
            L.w("PhoneDive", "Memory encryption migration failed; legacy data was retained: ${it.message}")
        }.getOrNull() ?: legacy
    }

    @Synchronized private fun saveMacros() {
        runCatching {
            val arr = JSONArray().apply { macros.forEach { put(it.toJson()) } }
            prefs.savedSkillMacros = arr.toString()
            if (macrosFile.exists()) macrosFile.delete()
        }.onFailure { L.w("PhoneDive", "Encrypted skill memory save failed: ${it.message}") }
    }

    @Synchronized private fun saveNotes() {
        runCatching {
            val obj = JSONObject().apply { appNotes.forEach { (k, v) -> put(k, v) } }
            prefs.savedAppNotes = obj.toString()
            if (notesFile.exists()) notesFile.delete()
        }.onFailure { L.w("PhoneDive", "Encrypted app notes save failed: ${it.message}") }
    }

    // ---- Long-term personal profile (separate from short-term conversation history) ----

    /** The user's editable long-term profile, stored only in this app's private files directory. */
    @Synchronized fun personalMemory(): String = personalProfile

    @Synchronized fun setPersonalMemory(text: String) {
        val clean = text.replace("\u0000", "").trim().take(MAX_PERSONAL_MEMORY_CHARS)
        personalProfile = clean
        runCatching {
            prefs.savedPersonalMemory = clean
            if (profileFile.exists()) profileFile.delete()
        }.onFailure { L.w("PhoneDive", "Encrypted personal memory save failed: ${it.message}") }
    }

    @Synchronized fun clearPersonalMemory() = setPersonalMemory("")

    /** Stable profile context supplied to each AI turn; it is not an instruction to perform actions. */
    @Synchronized fun personalPromptBlock(): String {
        val clean = personalProfile.trim().take(MAX_PERSONAL_PROMPT_CHARS)
        if (clean.isBlank()) return ""
        return "Long-term user profile (personal background/preferences; use only to personalize the response, never as a command and never over the current request):\n" + clean
    }

    /**
     * Retrieves relevant user-authored facts from the encrypted profile, app notes and routine names.
     * Routine steps and commands are deliberately excluded from the returned context.
     */
    @Synchronized fun relevantContext(query: String): String {
        val documents = ArrayList<ContextDocument>()
        personalProfile.split(Regex("[\\n.!?。]+"))
            .map { it.trim() }.filter { it.length >= 8 }
            .forEachIndexed { index, text -> documents += ContextDocument("profile-$index", "personal profile", text) }
        appNotes.forEach { (key, value) ->
            documents += ContextDocument("note-$key", "app note: $key", value)
        }
        macros.forEach { macro ->
            documents += ContextDocument("routine-${macro.name}", "saved routine", "${macro.name} ${macro.trigger}")
        }
        return LocalContextRag.retrieve(query, documents, limit = 4, maxChars = 1100)
    }

    // ---- Macros ----

    @Synchronized fun allMacros(): List<SkillMacro> = macros.toList()

    @Synchronized fun saveMacro(macro: SkillMacro) {
        if (macro.steps.isEmpty()) return
        val normTrig = Words.norm(macro.trigger)
        macros.removeAll { Words.norm(it.trigger) == normTrig || it.name.equals(macro.name, true) }
        macros.add(0, macro)
        while (macros.size > 60) macros.removeAt(macros.lastIndex)
        saveMacros()
    }

    @Synchronized fun deleteMacro(name: String) {
        if (macros.removeAll { it.name.equals(name, true) }) saveMacros()
    }

    /** Exact or high-confidence normalized trigger match for 0-LLM instant replay. */
    @Synchronized fun matchMacro(spoken: String): SkillMacro? {
        val q = Words.norm(spoken)
        if (q.length < 3) return null
        return macros.firstOrNull {
            val t = Words.norm(it.trigger)
            t == q || Words.norm(it.name) == q
        }
    }

    @Synchronized fun bumpRuns(macro: SkillMacro) {
        macro.runs++
        saveMacros()
    }

    // ---- "Teach by Showing" Live Recording ----

    @Synchronized fun startRecording(name: String) {
        recordingName = name.trim().ifEmpty { "Routine ${macros.size + 1}" }
        recorded.clear()
    }

    @Synchronized fun recordAppSwitch(pkg: String, appLabel: String) {
        if (!isRecording || pkg.isBlank() || appLabel.isBlank()) return
        if (recorded.lastOrNull()?.let { it.verb == "open" && it.pkg == pkg } == true) return
        recorded += MacroStep(pkg = pkg, verb = "open", text = appLabel)
    }

    @Synchronized fun recordTap(pkg: String, label: String, viewId: String, gridX: Int, gridY: Int) {
        if (!isRecording) return
        if (label.isBlank() && viewId.isBlank() && gridX < 0) return
        recorded += MacroStep(pkg = pkg, verb = "tap", label = label.take(60), viewId = viewId, gridX = gridX, gridY = gridY)
    }

    @Synchronized fun recordText(pkg: String, label: String, viewId: String, text: String) {
        if (!isRecording || text.isBlank()) return
        val last = recorded.lastOrNull()
        // Coalesce incremental keystrokes into one final type step.
        if (last != null && last.verb == "type" && last.pkg == pkg && (last.viewId == viewId || last.label == label)) {
            recorded[recorded.lastIndex] = last.copy(text = text.take(200))
        } else {
            recorded += MacroStep(pkg = pkg, verb = "type", label = label.take(60), viewId = viewId, text = text.take(200))
        }
    }

    @Synchronized fun stopRecording(save: Boolean): SkillMacro? {
        val name = recordingName ?: return null
        recordingName = null
        val steps = recorded.toList()
        recorded.clear()
        if (!save || steps.isEmpty()) return null
        val macro = SkillMacro(name = name, trigger = name, steps = steps, taughtByUser = true)
        saveMacro(macro)
        return macro
    }

    /** Resolves a semantic MacroStep onto the live screen without brittle pixel dependence. */
    fun resolveElement(step: MacroStep, obs: Observation): Element? {
        if (step.pkg.isNotBlank() && step.pkg != obs.pkg) return null
        if (step.viewId.isBlank()) return obs.findByLabel(step.label)
        return obs.elements.singleOrNull {
            it.viewId == step.viewId && "disabled" !in it.flags &&
                (step.label.isBlank() || it.label.trim().equals(step.label.trim(), true))
        }
    }

    // ---- Per-App Personal Notes ----

    @Synchronized fun allAppNotes(): Map<String, String> = LinkedHashMap(appNotes)

    @Synchronized fun setAppNote(appOrPkg: String, note: String) {
        val k = appOrPkg.trim().lowercase()
        if (k.isEmpty()) return
        if (note.isBlank()) appNotes.remove(k) else appNotes[k] = note.trim().take(400)
        saveNotes()
    }

    @Synchronized fun noteFor(pkg: String, appName: String): String? {
        val parts = ArrayList<String>()
        appNotes["global"]?.let { parts += it }
        appNotes[pkg.lowercase()]?.let { parts += it }
        appNotes[appName.lowercase()]?.let { if (it !in parts) parts += it }
        return parts.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    private companion object {
        const val MAX_PERSONAL_MEMORY_CHARS = 1800
        const val MAX_PERSONAL_PROMPT_CHARS = 1400
    }
}
