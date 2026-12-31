package app.phonedive

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DraqeeToolsTest {
    @Test
    fun detectsExplicitEnglishLaunchRequests() {
        assertTrue(DraqeeTools.isOpenRequest("Open Draqee AI tools"))
        assertTrue(DraqeeTools.isOpenRequest("Browse free AI tools"))
        assertTrue(DraqeeTools.isOpenRequest("Show the AI tools directory"))
    }

    @Test
    fun detectsTanglishLaunchRequests() {
        assertTrue(DraqeeTools.isOpenRequest("Draqee open pannu"))
        assertTrue(DraqeeTools.isOpenRequest("free AI tools open pannu"))
    }

    @Test
    fun doesNotHijackGeneralQuestions() {
        assertFalse(DraqeeTools.isOpenRequest("What is Draqee?"))
        assertFalse(DraqeeTools.isOpenRequest("Tell me about free AI tools"))
        assertFalse(DraqeeTools.isOpenRequest("Search for AI tools"))
    }
}
