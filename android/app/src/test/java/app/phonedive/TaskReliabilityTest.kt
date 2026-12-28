package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskReliabilityTest {
    @Test
    fun exactRepeatedActionIsCountedAndSuccessfulRetryClearsItsFailureCount() {
        val task = Task("t1", "open settings")
        val command = Grammar.parse("tap #4")!!

        assertEquals(1, task.recordFailure(command))
        assertEquals(2, task.recordFailure(command))
        assertEquals(2, task.failureCount(command))

        task.recordSuccess(command)
        assertEquals(0, task.failureCount(command))
    }

    @Test
    fun differentTargetsAreNotCountedAsTheSameAction() {
        val task = Task("t2", "tap the correct button")
        val first = Grammar.parse("tap #4")!!
        val second = Grammar.parse("tap #5")!!

        task.recordFailure(first)
        assertNotEquals(task.failureCount(first), task.failureCount(second))
        assertTrue(task.failureCount(first) == 1)
    }

    @Test
    fun restoredTaskRetainsHistoryFailuresAndUncertainAction() {
        val restored = Task(
            id = "t3",
            text = "finish the form",
            initialLog = listOf("opened form", "entered name"),
            initialFailures = mapOf("tap|4||||" to 1),
            initialPendingAction = "tap #4",
        )

        assertEquals(listOf("opened form", "entered name"), restored.log)
        assertEquals("tap #4", restored.pendingAction)
        assertEquals(1, restored.failureCounts.values.first())
    }
}
