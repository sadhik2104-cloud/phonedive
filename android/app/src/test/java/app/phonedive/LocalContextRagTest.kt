package app.phonedive

import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class LocalContextRagTest {
    @Test fun retrievesOnlyRelevantLocalDocuments() {
        val docs = listOf(
            ContextDocument("bike", "saved note", "Honda Unicorn bike documents and Rapido bike taxi plan"),
            ContextDocument("exam", "saved note", "Mechanical engineering semester thermodynamics exam revision"),
            ContextDocument("camera", "saved note", "CameraX preview black screen reconnect camera"),
        )
        val result = LocalContextRag.retrieve("camera black preview not working", docs)
        assertTrue(result.contains("CameraX"))
        assertFalse(result.contains("thermodynamics"))
    }

    @Test fun emptyOrUnmatchedQueryReturnsNoContext() {
        val docs = listOf(ContextDocument("one", "note", "Honda Unicorn")),
        assertTrue(LocalContextRag.retrieve("", docs).isEmpty())
        assertTrue(LocalContextRag.retrieve("deep ocean chemistry", docs).isEmpty())
    }

    @Test fun affectiveAdapterUsesTextCuesOnlyAndCanBeDisabled() {
        assertTrue(DynamicPersonalityAdapter.guidance("Still not working, black screen", true).contains("calm"))
        assertTrue(DynamicPersonalityAdapter.guidance("I don't understand this", true).contains("small ordered steps"))
        assertTrue(DynamicPersonalityAdapter.guidance("urgent, fix now", true).contains("immediate next action"))
        assertTrue(DynamicPersonalityAdapter.guidance("Still not working", false).isEmpty())
    }
}
