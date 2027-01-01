package app.phonedive

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputFocusGuardTest {
    @Test
    fun sameActiveWindowAndGenerationAllowsInput() {
        val actual = InputFocusSnapshot(12, 7, "com.example.chat", true)
        assertTrue(InputFocusGuard.matchesObservation(12, 7, "com.example.chat", actual))
    }

    @Test
    fun changedWindowBlocksInputEvenWhenPackageMatches() {
        val actual = InputFocusSnapshot(13, 7, "com.example.chat", true)
        assertFalse(InputFocusGuard.matchesObservation(12, 7, "com.example.chat", actual))
    }

    @Test
    fun changedWindowGenerationBlocksPendingInput() {
        val actual = InputFocusSnapshot(12, 8, "com.example.chat", true)
        assertFalse(InputFocusGuard.matchesObservation(12, 7, "com.example.chat", actual))
    }

    @Test
    fun lostFocusOrDifferentPackageBlocksInput() {
        assertFalse(InputFocusGuard.isUsable(InputFocusSnapshot(12, 7, "com.example.chat", false)))
        assertFalse(InputFocusGuard.matchesObservation(
            12, 7, "com.example.chat", InputFocusSnapshot(12, 7, "com.example.browser", true)
        ))
    }

    @Test
    fun staleEditorSnapshotIsNotReusedAfterFocusMoves() {
        val expected = InputFocusSnapshot(12, 7, "com.example.chat", true)
        val changed = InputFocusSnapshot(13, 8, "com.example.browser", true)
        assertFalse(InputFocusGuard.stillSame(expected, changed))
    }
}
