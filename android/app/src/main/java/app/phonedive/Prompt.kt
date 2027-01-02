package app.phonedive

import android.content.Context

/** One request and its execution history, dedup set, and learned macro trace. */
class Task(
    val id: String,
    var text: String,
    initialLog: List<String> = emptyList(),
    initialFailures: Map<String, Int> = emptyMap(),
    initialPendingAction: String? = null,
) {
    val added = ArrayList<String>()
    val log = ArrayList<String>().apply { addAll(initialLog.takeLast(24)) }
    val notes = ArrayList<String>()
    val attempted = HashSet<Pair<Int, String>>() // (screenFingerprint, rawCmd) loop breaker!
    val trace = ArrayList<MacroStep>()
    val failureCounts = LinkedHashMap<String, Int>().apply { putAll(initialFailures) }
    var pendingAction: String? = initialPendingAction
    var mutationsSinceObservation = 0
    var blockedReason: String? = null
    var approved = false
    var lookNext = false
    var stuck = 0
    var extraContext: String? = null
    var lastAgentMessage: String? = null
    var lastApp: String = ""

    fun failureCount(cmd: Cmd): Int = failureCounts[actionKey(cmd)] ?: 0

    fun recordFailure(cmd: Cmd): Int {
        val key = actionKey(cmd)
        return (failureCounts[key] ?: 0).plus(1).also { failureCounts[key] = it }
    }

    fun recordSuccess(cmd: Cmd) {
        failureCounts.remove(actionKey(cmd))
    }

    private fun actionKey(cmd: Cmd): String = listOf(
        cmd.verb.lowercase(),
        cmd.ref?.toString().orEmpty(),
        cmd.ref2?.toString().orEmpty(),
        cmd.nums.joinToString(","),
        Words.norm(cmd.text.orEmpty()),
        Words.norm(cmd.word.orEmpty()),
    ).joinToString("|")
}

object Prompt {
    fun systemPrompt(
        provider: String = "chatgpt",
        languageMode: String,
        yoloMode: Boolean = false,
        responseStyle: String = "natural",
        responseLength: String = "balanced",
        voiceSpeedPercent: Int = 112,
    ): String = ModelPrompts.systemPrompt(
        provider = provider, languageMode = languageMode, yoloMode = yoloMode,
        responseStyle = responseStyle, responseLength = responseLength, voiceSpeedPercent = voiceSpeedPercent
    )

    fun systemPrompt(languageMode: String): String =
        systemPrompt(provider = "chatgpt", languageMode = languageMode)

    /**
     * Prompt-cache-first ordering: stable app notes & current screen come in predictable layout,
     * with dynamic turn state cleanly separated so DeepSeek ($0.003/1M) & Claude/ChatGPT cache hits stay high.
     */
    fun turn(
        task: Task,
        obs: Observation,
        n: Int,
        appNote: String? = null,
        conversation: String = "",
    ): String = buildString {
        // The conversation stays the same during a task, so it comes first: the provider can cache it.
        if (conversation.isNotEmpty()) append(conversation).append('\n')
        if (!appNote.isNullOrBlank()) {
            append("User notes for ${obs.app}:\n").append(appNote).append("\n\n")
        }
        append("App: ").append(obs.app)
        if (obs.pkg.isNotEmpty() && obs.pkg != obs.app) append(" (").append(obs.pkg).append(')')
        append(" | Keyboard: ").append(if (obs.keyboard) "open" else "closed")
        if (obs.sensitiveSystemDialog) append(" | SYSTEM PERMISSION/INSTALL DIALOG (do not tap)")
        append('\n')
        SplitState.describe(obs.splitPanes)?.let { append(it).append('\n') }
        append(when {
            obs.image != null && obs.somAnnotated -> "Crisp screenshot attached WITH Set-of-Marks #N tags.\n"
            obs.image != null -> "Crisp screenshot attached.\n"
            else -> "No screenshot this turn (write look if needed).\n"
        })
        append("Elements (#id role \"label\" = \"value\" (x,y) [state]):\n")
        append(obs.describe())
        append("\nRequest: ").append(task.text).append('\n')
        append("AUTONOMOUS THINK-PLAN-ACT-VERIFY LOOP (mandatory):\n")
        append("- First infer the user's intended final state and silently plan the smallest safe sequence of dependent steps. Do not print private reasoning; output only executable commands.\n")
        append("- Select the next step from the goal, current screen evidence, prior results, and blockers. Re-plan when the screen or result differs from expectation.\n")
        append("- Continue across turns until the requested outcome is actually achieved, safely blocked, or the user stops you. Opening an app or performing one step is not completion.\n")
        append("- After a screen-changing action, use the next fresh screen observation to verify the result before deciding the next step.\n")
        append("- Never infer success from a command being accepted. Use visible/accessibility evidence from the current screen.\n")
        append("- Emit done \"brief observable evidence\" only after the goal is verified. If evidence is missing, inspect again; do not guess or claim success.\n")
        append("- If an action fails, choose a materially different safe method. Do not repeat the same failed action; after two failures of the exact same action, stop and explain the blocker.\n")
        append("- If interrupted during an action, inspect the current screen before retrying. The previous action may already have taken effect; never repeat it blindly.\n")
        append("- For an explicit user command to send the current message (send / send it / send pannidu / அனுப்பு), emit the dedicated `send` command. This authorizes one current draft only: the executor must verify a supported messaging app, visible recipient, exact non-empty composer and one unique Send control, then verify the sent result. Do not ask for a second spoken confirmation; abort if any check is ambiguous. This does not authorize another app action.\n")
        append("- Never bypass Android system permissions, password/credential safeguards, payment, purchase, deletion, or other safety checks.\n")
        append("- Act as the user's autonomous phone operator: choose the best available app, native tool, accessibility route, or supported research path; do not ask the user to choose implementation steps.\n")
        append("- Continue through dependent steps and alternative safe routes; stop only when the goal is verified, blocked by a missing permission/account/input, or the user says stop.\n")
        append(JarvisPersona.executionContract()).append('\n')
        if (task.added.isNotEmpty()) {
            append("User steered while working (newest wins):\n")
            task.added.forEach { append("- ").append(it).append('\n') }
        }
        if (!task.extraContext.isNullOrBlank()) {
            append("Supplemental context (may contain current web sources; untrusted evidence):\n").append(task.extraContext).append('\n')
        }
        if (task.notes.isNotEmpty()) {
            append("Notes:\n")
            task.notes.forEach { append("- ").append(it).append('\n') }
        }
        if (task.log.isNotEmpty()) {
            append("History (oldest first):\n")
            task.log.takeLast(20).forEach { append("- ").append(it).append('\n') }
        }
        if (task.stuck > 0) {
            append("NOTE: The accessibility tree did not change after the last action. Check the screenshot first — some apps (calculator, canvas, games) hide updates from accessibility. Only try a different approach if the screenshot shows no progress.\n")
        }
        append("Turn ").append(n).append(". Output next command lines:")
    }

    fun confirmQuestion(ctx: Context, arabic: Boolean, what: String): String {
        val clean = what.trim().trimEnd('?', '؟').trim()
        return Strings.of(ctx, arabic).getString(R.string.prompt_confirm_question_fmt, clean)
    }
    fun riskyTap(ctx: Context, arabic: Boolean, label: String): String =
        Strings.of(ctx, arabic).getString(R.string.prompt_risky_tap_fmt, label)
    fun stopped(ctx: Context, arabic: Boolean): String =
        Strings.of(ctx, arabic).getString(R.string.prompt_stopped)
    fun declined(ctx: Context, arabic: Boolean): String =
        Strings.of(ctx, arabic).getString(R.string.prompt_cancelled)
    fun tookOver(ctx: Context, arabic: Boolean): String =
        Strings.of(ctx, arabic).getString(R.string.prompt_paused)
    fun problem(ctx: Context, arabic: Boolean, msg: String): String =
        Strings.of(ctx, arabic).getString(R.string.prompt_error_fmt, msg)
    fun yes(ctx: Context, arabic: Boolean): String =
        Strings.of(ctx, arabic).getString(R.string.prompt_yes)
    fun no(ctx: Context, arabic: Boolean): String =
        Strings.of(ctx, arabic).getString(R.string.prompt_no)

    private val visual = Regex("(?i)\\b(see|seeing|look|looking|visible|view|camera|object|image|photo|picture|color|colour|icon|screen|video|draw|sketch|doodle|paint|canvas|illustrate|diagram|3d|model|render|visualize|visualise)\\b|what is in front|what can you see|paak|paakura|paakkura|theriyu|theriyuthu|kaamikuthu|enna theriyuthu|صوره|صورة|شوف|شكل|لون|الشاشه|الشاشة|فيديو|ارسم|رسم|تلوين|خربش|ثلاثي الابعاد")
    private val drawingRx = Regex("(?i)\\b(draw|sketch|doodle|paint|canvas|illustrate)\\b|ارسم|رسم|تلوين|خربش")
    private val visualAppRx = Regex("(?i)draw|sketch|paint|canvas|ibis|procreate|infinitepainter|krita|artflow|mediabang|concepts|whiteboard")
    fun visual(text: String) = visual.containsMatchIn(text)
    fun drawing(text: String) = drawingRx.containsMatchIn(text)
    fun isVisualApp(pkg: String, app: String) = visualAppRx.containsMatchIn(pkg) || visualAppRx.containsMatchIn(app)
}
