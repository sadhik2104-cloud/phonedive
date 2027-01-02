package app.phonedive

import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Streams changing speech hypotheses into whichever app's editor currently owns focus.
 *
 * Android 13+ exposes a restricted AccessibilityInputConnection API. Since it does not expose
 * setComposingText(), each update verifies that the previous hypothesis is still immediately
 * before the caret, deletes only that exact text, then commits the newer full hypothesis.
 * Older Android releases fall back to ACTION_SET_TEXT when the focused editor exposes it.
 *
 * This class never presses Send/Enter and refuses password/credential editors.
 */
class LiveDictation(private val service: AgentService) {
    private enum class ConnectionWrite { WRITTEN, UNAVAILABLE, SENSITIVE, FOCUS_CHANGED }

    private var lastHypothesis = ""
    private var inputEditorKey: String? = null
    private var inputFocusSnapshot: InputFocusSnapshot? = null
    private var fallbackFocusSnapshot: InputFocusSnapshot? = null
    private var fallbackPrefix: String? = null
    private var fallbackPackage: String? = null
    private var fallbackViewId: String? = null
    private var fallbackLastHypothesis = ""

    fun beginUtterance() {
        resetUtterance()
    }

    /** Returns null on success, or a short user-facing reason when no safe editor is available. */
    fun accept(rawText: String, final: Boolean): String? {
        val text = rawText.trim()
        if (text.isEmpty()) {
            if (final) resetUtterance()
            return null
        }
        if (!final && text == lastHypothesis) return null

        when (writeWithInputConnection(text)) {
            ConnectionWrite.WRITTEN -> {
                lastHypothesis = text
                if (final) resetUtterance()
                return null
            }
            ConnectionWrite.SENSITIVE -> {
                if (final) resetUtterance()
                return "Dictation paused: password or sensitive fields are not supported."
            }
            ConnectionWrite.FOCUS_CHANGED -> {
                if (final) resetUtterance()
                return "The text field or cursor changed. Tap the message box again and restart dictation."
            }
            ConnectionWrite.UNAVAILABLE -> Unit // Try the accessibility-node fallback below.
        }

        val fallback = writeWithAccessibilityNode(text)
        if (fallback == null) {
            lastHypothesis = text
            if (final) resetUtterance()
        } else if (final) {
            resetUtterance()
        }
        return fallback
    }

    private fun writeWithInputConnection(text: String): ConnectionWrite {
        if (Build.VERSION.SDK_INT < 33) return ConnectionWrite.UNAVAILABLE
        val ime = service.inputMethod ?: return ConnectionWrite.UNAVAILABLE
        val info = runCatching { ime.currentInputEditorInfo }.getOrNull()
            ?: return ConnectionWrite.UNAVAILABLE
        val connection = (if (runCatching { ime.currentInputStarted }.getOrDefault(false)) {
            runCatching { ime.currentInputConnection }.getOrNull()
        } else null) ?: return ConnectionWrite.UNAVAILABLE
        val focus = InputFocusGuard.capture(service)
        if (!InputFocusGuard.isUsable(focus) || info.packageName != focus.packageName) {
            return ConnectionWrite.FOCUS_CHANGED
        }
        val expectedFocus = inputFocusSnapshot
        if (expectedFocus == null) {
            inputFocusSnapshot = focus
        } else if (!InputFocusGuard.stillSame(expectedFocus, focus)) {
            return ConnectionWrite.FOCUS_CHANGED
        }

        val cues = listOfNotNull(info.hintText, info.label, info.fieldName)
            .map { it.toString().trim() }
            .filter { it.isNotEmpty() }
        val sensitive = runCatching {
            service.executor.isPasswordInput(info.inputType, *cues.toTypedArray())
        }.getOrDefault(true)
        if (sensitive) return ConnectionWrite.SENSITIVE

        val editorKey = listOf(
            focus.windowId.toString(),
            focus.windowSerial.toString(),
            info.packageName.orEmpty(),
            info.fieldId.toString(),
            info.fieldName?.toString().orEmpty(),
            info.hintText?.toString().orEmpty(),
        ).joinToString("|")
        if (inputEditorKey == null) {
            inputEditorKey = editorKey
        } else if (editorKey != inputEditorKey) {
            return ConnectionWrite.FOCUS_CHANGED
        }

        if (lastHypothesis.isNotEmpty()) {
            // The restricted AccessibilityInputConnection API cannot set a composing region.
            // Verify the exact prior hypothesis is still before the caret before deleting it.
            val beforeCaret = runCatching {
                connection.getSurroundingText(lastHypothesis.length, 0, 0)?.text?.toString()
            }.getOrNull() ?: return ConnectionWrite.FOCUS_CHANGED
            if (!beforeCaret.endsWith(lastHypothesis)) return ConnectionWrite.FOCUS_CHANGED
            runCatching { connection.deleteSurroundingText(lastHypothesis.length, 0) }
                .onFailure { return ConnectionWrite.FOCUS_CHANGED }
        }

        val beforeCommit = InputFocusGuard.capture(service)
        if (expectedFocus != null && !InputFocusGuard.stillSame(expectedFocus, beforeCommit)) {
            return ConnectionWrite.FOCUS_CHANGED
        }
        val committed = runCatching {
            connection.commitText(text, 1, null)
            true
        }.getOrDefault(false)
        return if (committed) ConnectionWrite.WRITTEN else ConnectionWrite.FOCUS_CHANGED
    }

    private fun writeWithAccessibilityNode(text: String): String? {
        val node = focusedEditable()
            ?: return "Tap a message box, search field, or other text box first, then speak."
        val focus = InputFocusGuard.capture(service)
        if (!InputFocusGuard.isUsable(focus) || node.packageName?.toString() != focus.packageName || !node.isFocused) {
            return "The active window lost input focus. Tap the text field again, then restart dictation."
        }
        val expectedFocus = fallbackFocusSnapshot
        if (expectedFocus == null) {
            fallbackFocusSnapshot = focus
        } else if (!InputFocusGuard.stillSame(expectedFocus, focus)) {
            return "The active text field changed. Tap the new field and restart dictation."
        }
        if (!runCatching { node.refresh() }.getOrDefault(false)) {
            return "The text field is no longer active. Tap it again and restart dictation."
        }
        val cues = listOfNotNull(node.hintText, node.contentDescription, node.viewIdResourceName)
        val sensitive = node.isPassword || runCatching {
            service.executor.isPasswordInput(node.inputType, *cues.toTypedArray())
        }.getOrDefault(true)
        if (sensitive) return "Dictation paused: password or sensitive fields are not supported."

        val pkg = node.packageName?.toString().orEmpty()
        val viewId = node.viewIdResourceName.orEmpty()
        if (fallbackPrefix == null) {
            fallbackPrefix = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
            fallbackPackage = pkg
            fallbackViewId = viewId
            fallbackLastHypothesis = ""
        } else if (pkg != fallbackPackage || viewId != fallbackViewId) {
            return "The text field changed. Tap the new field and restart dictation."
        }
        val prefix = fallbackPrefix.orEmpty()
        val separator = if (prefix.isNotEmpty() && !prefix.last().isWhitespace()) " " else ""
        val expectedText = prefix + separator + fallbackLastHypothesis
        val currentText = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
        if (fallbackLastHypothesis.isNotEmpty() && currentText != expectedText) {
            return "The text changed while dictating. Restart dictation to avoid overwriting it."
        }
        val combined = prefix + separator + text
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, combined)
        }
        val beforeWrite = InputFocusGuard.capture(service)
        if (expectedFocus != null && !InputFocusGuard.stillSame(expectedFocus, beforeWrite)) {
            return "The active window changed before text entry. Nothing else was typed."
        }
        val ok = runCatching {
            node.isFocused && node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }.getOrDefault(false)
        if (ok) {
            fallbackLastHypothesis = text
            return null
        }
        return "This app's text box does not support live dictation. Try a standard text field."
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
        resetUtterance()
    }

    private fun resetUtterance() {
        lastHypothesis = ""
        inputEditorKey = null
        inputFocusSnapshot = null
        fallbackFocusSnapshot = null
        fallbackPrefix = null
        fallbackPackage = null
        fallbackViewId = null
        fallbackLastHypothesis = ""
    }
}
