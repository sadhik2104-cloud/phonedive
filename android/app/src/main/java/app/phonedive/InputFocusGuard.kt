package app.phonedive

import android.view.accessibility.AccessibilityWindowInfo

/** A point-in-time snapshot of the application window that currently owns input focus. */
internal data class InputFocusSnapshot(
    val windowId: Int,
    val windowSerial: Int,
    val packageName: String,
    val hasActiveFocus: Boolean,
)

/**
 * Rejects input when the foreground window/editor changed after an observation or state transition.
 * A matching package alone is insufficient: the window ID and its generation must also match.
 */
internal object InputFocusGuard {
    fun capture(service: AgentService): InputFocusSnapshot {
        val windows = runCatching { service.windows }.getOrDefault(emptyList())
        val focused = windows.firstOrNull {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive && it.isFocused
        }
        val active = focused ?: windows.firstOrNull {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive
        }
        val root = runCatching { service.rootInActiveWindow }.getOrNull()
        val packageName = (
            focused?.root?.packageName ?: active?.root?.packageName ?: root?.packageName
        )?.toString().orEmpty()
        val windowId = focused?.id ?: active?.id ?: root?.windowId ?: -1
        val hasFocus = focused != null || (
            active != null && active.isActive && packageName.isNotBlank() &&
                root?.packageName?.toString() == packageName
            )
        return InputFocusSnapshot(windowId, service.windowSerial, packageName, hasFocus)
    }

    fun isUsable(snapshot: InputFocusSnapshot): Boolean =
        snapshot.windowId >= 0 && snapshot.windowSerial >= 0 &&
            snapshot.packageName.isNotBlank() && snapshot.hasActiveFocus

    fun stillSame(expected: InputFocusSnapshot, actual: InputFocusSnapshot): Boolean =
        isUsable(expected) && isUsable(actual) &&
            expected.windowId == actual.windowId &&
            expected.windowSerial == actual.windowSerial &&
            expected.packageName == actual.packageName

    fun matchesObservation(
        expectedWindowId: Int,
        expectedWindowSerial: Int,
        expectedPackage: String,
        actual: InputFocusSnapshot,
    ): Boolean =
        isUsable(actual) &&
            expectedWindowId >= 0 &&
            expectedWindowId == actual.windowId &&
            expectedWindowSerial == actual.windowSerial &&
            expectedPackage.isNotBlank() &&
            expectedPackage == actual.packageName
}
