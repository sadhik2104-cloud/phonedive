package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskJournalTest {
    @Test
    fun checkpointRoundTripsTamilTextPendingActionAndFailures() {
        val original = TaskCheckpoint(
            id = "task-123",
            request = "இந்த video-வை edit பண்ணு",
            status = "interrupted",
            stage = "executing",
            history = listOf("opened editor", "typed title"),
            failures = mapOf("tap|4||||" to 1, "open||||||" to 2),
            pendingAction = "tap #4",
            lastApp = "Video Editor",
            summary = "Waiting to verify the last action",
            updatedAt = 1_800_000_000_000L,
        )

        val decoded = TaskCheckpointCodec.decode(TaskCheckpointCodec.encode(original))

        assertNotNull(decoded)
        assertEquals(original, decoded)
    }

    @Test
    fun malformedOrEmptySnapshotsAreIgnored() {
        assertNull(TaskCheckpointCodec.decode(null))
        assertNull(TaskCheckpointCodec.decode(""))
        assertNull(TaskCheckpointCodec.decode("not-json"))
        assertNull(TaskCheckpointCodec.decode("""{"status":"running"}"""))
    }

    @Test
    fun historyAndFailureListsAreBoundedWhenEncoded() {
        val checkpoint = TaskCheckpoint(
            id = "bounded",
            request = "Complete a long task",
            status = "running",
            stage = "planning",
            history = (1..40).map { "step $it" },
            failures = (1..30).associate { "action-$it" to it },
            pendingAction = null,
            lastApp = "",
            summary = "",
            updatedAt = 10L,
        )

        val decoded = TaskCheckpointCodec.decode(TaskCheckpointCodec.encode(checkpoint))!!

        assertEquals(TaskJournal.MAX_HISTORY, decoded.history.size)
        assertEquals(TaskJournal.MAX_FAILURE_KEYS, decoded.failures.size)
        assertTrue(decoded.history.last().contains("40"))
    }
}
