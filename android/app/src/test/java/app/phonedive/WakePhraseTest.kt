package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WakePhraseTest {
    @Test
    fun recognizesWakePhraseAtStartAndReturnsTheCommand() {
        assertEquals("", WakePhrase.extractCommand("Hey Sky"))
        assertEquals("", WakePhrase.extractCommand("Hey, Sky!"))
        assertEquals("open whatsapp", WakePhrase.extractCommand("Hey Sky, open WhatsApp"))
        assertEquals("open youtube", WakePhrase.extractCommand("HEY SKYE open YouTube"))
    }

    @Test
    fun acceptsTamilRecognitionSpelling() {
        assertEquals("யூடியூப் திற", WakePhrase.extractCommand("ஹேய் ஸ்கை யூடியூப் திற"))
    }

    @Test
    fun doesNotWakeForUnrelatedSpeechOrAWordInTheMiddle() {
        assertNull(WakePhrase.extractCommand("I can see the sky"))
        assertNull(WakePhrase.extractCommand("please say hey sky now"))
        assertNull(WakePhrase.extractCommand("Hey Jarvis"))
        assertNull(WakePhrase.extractCommand(""))
    }
}
