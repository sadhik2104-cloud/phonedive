package app.phonedive

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreferenceFeedbackTest {
    @Test
    fun acceptsOnlyExplicitFeedbackCommands() {
        assertTrue(PreferenceFeedbackCommandParser.parse("JARVIS feedback helpful")!!.helpful)
        assertFalse(PreferenceFeedbackCommandParser.parse("feedback correction")!!.helpful)
        assertNull(PreferenceFeedbackCommandParser.parse("that looks good"))
        assertNull(PreferenceFeedbackCommandParser.parse("send the message"))
    }
}
