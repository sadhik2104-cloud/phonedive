package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WakePhraseTest {
    @Test
    fun recognizesHeyNovaAtStartAndReturnsTheCommand() {
        assertEquals("", WakePhrase.extractCommand("Hey Nova"))
        assertEquals("", WakePhrase.extractCommand("Hey, Nova!"))
        assertEquals("open whatsapp", WakePhrase.extractCommand("Hey Nova, open WhatsApp"))
        assertEquals("open youtube", WakePhrase.extractCommand("HEY NO VA open YouTube"))
    }

    @Test
    fun acceptsTamilRecognitionSpelling() {
        assertEquals("யூடியூப் திற", WakePhrase.extractCommand("ஹேய் நோவா யூடியூப் திற"))
        assertEquals("", WakePhrase.extractCommand("ஹே நோவா"))
    }

    @Test
    fun doesNotWakeForUnrelatedSpeechOrAWordInTheMiddle() {
        assertNull(WakePhrase.extractCommand("I can see the sky"))
        assertNull(WakePhrase.extractCommand("please say hey nova now"))
        assertNull(WakePhrase.extractCommand("Hey Jarvis"))
        assertNull(WakePhrase.extractCommand("Hey Sky"))
        assertNull(WakePhrase.extractCommand(""))
    }
}
