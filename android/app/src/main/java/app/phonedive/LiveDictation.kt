package app.phonedive

import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputConnection

/**
 * Streams changing speech hypotheses into whichever app's editor currently owns focus.
 *
 * Android 13+ uses AccessibilityService's AccessibilityInputConnection and composing text:
 * each partial hypothesis replaces the composition, and the final hypothesis commits it.
 * Older Android releases fall back to ACTION_SET_TEXT when the focused editor exposes it.
 *
 * This class never presses Send/Enter and refuses password/credential editors.
 */
class LiveDictation(private val service: AgentService) {
    private var lastHypothesis = ""
    private var fallbackPrefix: String? = null
    private var fallbackPackage: String? = null
    private var fallbackViewId: String? = null

    fun beginUtterance() {
        lastHypothesis = ""
        fallbackPrefix = null
        fallbackPackage = null
        fallbackViewId = null
        if (Build.VERSION.SDK_INT >= 33) {
            runCatching { currentConnection()?.finishComposingText() }
        }
    }

    /** Returns null on success, or a short user-facing reason when no safe editor is available. */
    fun accept(rawText: String, final: Boolean): String? {
        val text = rawText.trim()
        if (text.isEmpty()) {
            if (final) finishComposition()
            return null
        }
        if (!final && text == lastHypothesis) return null

        val modern = writeWithInputConnection(text, final)
        if (modern == true) {
            lastHypothesis = text
            if (final) resetUtterance()
            return null
        }
        if (modern == false) {
            // A secure editor is a hard stop; never try an accessibility fallback around it.
            return "Dictation paused: password or sensitive fields are not supported."
        }

        val fallback = writeWithAccessibilityNode(text, final)
        if (fallback == null) {
            lastHypothesis = text
            if (final) resetUtterance()
        }
        return fallback
    }

    /**
     * true = written, false = explicitly refused as sensitive, null = unavailable; try node fallback.
     */
    private fun writeWithInputConnection(text: String, final: Boolean): Boolean? {
        if (Build.VERSION.SDK_INT < 33) return null
        val ime = runCatching { service.inputMethod }.getOrNull() ?: return null
        val info = runCatching { ime.currentInputEditorInfo }.getOrNull() ?: return null
        val connection = (if (runCatching { ime.currentInputStarted }.getOrDefault(false)) {
            runCatching { ime.currentInputConnection }.getOrNull()
        } else null) ?: return null

        val cues = listOfNotNull(info.hintText, info.label, info.fieldName)
            .map { it.toString().trim() }
            .filter { it.isNotEmpty() }
        val sensitive = runCatching {
            service.executor.isPasswordInput(info.inputType, *cues.toTypedArray())
        }.getOrDefault(true)
        if (sensitive) return false

        val accepted = runCatching {
            if (final) {
                connection.commitText(text, 1, null)
                connection.finishComposingText()
            } else {
                connection.setComposingText(text, 1)
            }
        }.getOrDefault(false)
        return if (accepted) true else null
    }

    private fun writeWithAccessibilityNode(text: String, final: Boolean): String? {
        val node = focusedEditable()
            ?: return "Tap a message box, search field, or other text box first, then speak."
        runCatching { node.refresh() }
        val cues = listOfNotNull(node.hintText, node.contentDescription, node.viewIdResourceName)
        val sensitive = node.isPassword || runCatching {
            service.executor.isPasswordInput(node.inputType, *cues.toTypedArray())
        }.getOrDefault(true)
        if (sensitive) return "Dictation paused: password or sensitive fields are not supported."

        val pkg = node.packageName?.toString().orEmpty()
        val viewId = node.viewIdResourceName.orEmpty()
        if (fallbackPrefix == null || pkg != fallbackPackage || viewId != fallbackViewId) {
            fallbackPrefix = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
            fallbackPackage = pkg
            fallbackViewId = viewId
        }
        val prefix = fallbackPrefix.orEmpty()
        val separator = if (prefix.isNotEmpty() && !prefix.last().isWhitespace()) " " else ""
        val combined = prefix + separator + text
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, combined)
        }
        val ok = runCatching {
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }.getOrDefault(false)
        return if (ok) null else "This app's text box does not support live dictation. Try a standard text field."
    }

    private fun focusedEditable(): AccessibilityNodeInfo? {
        val root = service.rootInActiveWindow ?: return null
        val focused = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        if (focused?.isEditable == true) return focused
        val pending = ArrayDeque<AccessibilityNodeInfo>()
        pending.add(root)
        var visited = 0
        while (pending.isNotEmpty() && visited++ < 500) {
            val node = pending.removeLast()
            if (node.isEditable && node.isFocused) return node
            for (index in 0 until node.childCount) {
                runCatching { node.getChild(index) }.getOrNull()?.let(pending::add)
            }
        }
        return null
    }

    fun finishComposition() {
        if (Build.VERSION.SDK_INT >= 33) {
            runCatching { currentConnection()?.finishComposingText() }
        }
        resetUtterance()
    }

    private fun currentConnection(): InputConnection? {
        if (Build.VERSION.SDK_INT < 33) return null
        val ime = service.inputMethod ?: return null
        if (!ime.currentInputStarted) return null
        return ime.currentInputConnection
    }

    private fun resetUtterance() {
        lastHypothesis = ""
        fallbackPrefix = null
        fallbackPackage = null
        fallbackViewId = null
    }
}
