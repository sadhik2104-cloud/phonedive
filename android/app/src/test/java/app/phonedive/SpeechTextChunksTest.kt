package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTextChunksTest {
    @Test
    fun chunksLongRepliesWithoutDroppingWordsOrPunctuation() {
        val source = (1..80).joinToString(" ") { "Sentence $it explains the important point." }
        val chunks = SpeechTextChunks.split(source, maxChars = 96)
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= 96 })
        val normalize = { value: String -> value.trim().replace(Regex("\\s+"), " ") }
        assertEquals(normalize(source), normalize(chunks.joinToString(" ")))
    }

    @Test
    fun keepsShortReplyAsOneChunkAndIgnoresBlankInput() {
        assertEquals(listOf("Hello there."), SpeechTextChunks.split("  Hello there.  "))
        assertTrue(SpeechTextChunks.split("  ").isEmpty())
    }
}
