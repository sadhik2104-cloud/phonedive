package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongAccompanimentTest {
    @Test fun recognisesSingingButNotOrdinaryPlaybackRequests() {
        assertTrue(SongRequestPolicy.isSingingRequest("Sing me a song"))
        assertTrue(SongRequestPolicy.isSingingRequest("oru paattu paadu"))
        assertTrue(SongRequestPolicy.isSingingRequest("பாட்டு பாடு"))
        assertTrue(SongRequestPolicy.isSingingRequest("பாடிக்காட்டு"))
        assertFalse(SongRequestPolicy.isSingingRequest("Play a song on Spotify"))
        assertFalse(SongRequestPolicy.isSingingRequest("Open Singtel app"))
    }

    @Test fun internalSongMarkerIsExtractedAndHiddenFromDisplayText() {
        val marked = SongRequestPolicy.mark("A little original song for you.")
        assertTrue(SongRequestPolicy.isMarkedSong(marked))
        assertEquals("A little original song for you.", SongRequestPolicy.extractMarked(marked))
        assertEquals("A little original song for you.", SongRequestPolicy.displayText(marked))
        assertEquals("ordinary answer", SongRequestPolicy.displayText("ordinary answer"))
    }

    @Test fun localBackingTrackProducesAudibleBoundedPcm() {
        val pcm = SongBackingTrackComposer.renderPcm16(0L, 2048, 88)
        assertEquals(4096, pcm.size)
        var peak = 0
        var nonZero = 0
        var i = 0
        while (i + 1 < pcm.size) {
            val sample = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)).toShort().toInt()
            peak = maxOf(peak, kotlin.math.abs(sample))
            if (sample != 0) nonZero++
            i += 2
        }
        assertTrue(nonZero > 1800)
        assertTrue(peak in 1..32767)
    }

    @Test fun backingTempoFollowsRequestedMood() {
        assertEquals(108, SongBackingTrackComposer.bpmFor("energetic dance song"))
        assertEquals(74, SongBackingTrackComposer.bpmFor("soft sad melody"))
        assertEquals(88, SongBackingTrackComposer.bpmFor("sing me a song"))
    }
}
