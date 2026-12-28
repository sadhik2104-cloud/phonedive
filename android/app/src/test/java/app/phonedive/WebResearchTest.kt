package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class WebResearchTest {
    @Test
    fun currentAndNewsQuestionsTriggerLiveSearch() {
        assertTrue(WebResearch.shouldSearch("What are the latest news about AI today?"))
        assertTrue(WebResearch.shouldSearch("Who is the current CEO of Microsoft?"))
        assertTrue(WebResearch.shouldSearch("What changed in the new law in India?"))
        assertTrue(WebResearch.shouldSearch("Recent news in India"))
        assertTrue(WebResearch.shouldSearch("Search the web for Android 16 release notes"))
    }

    @Test
    fun stableQuestionsDoNotPayForAnUnneededNetworkLookup() {
        assertFalse(WebResearch.shouldSearch("What is photosynthesis?"))
        assertFalse(WebResearch.shouldSearch("Explain Newton's second law"))
        assertFalse(WebResearch.shouldSearch("What is 12 times 9?"))
    }

    @Test
    fun newsDetectionRecognizesTamilAndEnglish() {
        assertTrue(WebResearch.isNewsQuery("latest news about technology"))
        assertTrue(WebResearch.isNewsQuery("இன்றைய செய்திகள்"))
        assertFalse(WebResearch.isNewsQuery("explain the water cycle"))
    }

    @Test
    fun parsesRssPublicationDatesAsUtcInstants() {
        val expected = Instant.parse("2026-12-29T06:14:10Z").toEpochMilli()
        assertEquals(expected, WebResearch.parsePublishedEpoch("Tue, 29 Dec 2026 06:14:10 GMT"))
        assertEquals(expected, WebResearch.parsePublishedEpoch("2026-12-29T06:14:10Z"))
        assertEquals(expected, WebResearch.parsePublishedEpoch("2026-12-29T06:14:10+00:00"))
        assertEquals(null, WebResearch.parsePublishedEpoch("date unavailable"))
    }

    @Test
    fun newestResearchResultsAreSortedBeforeUnknownDates() {
        val older = WebResearchItem("Older report", "", "https://example.com/old", "Example", "", 100L)
        val newer = WebResearchItem("Newer report", "", "https://example.com/new", "Example", "", 300L)
        val undated = WebResearchItem("Undated report", "", "https://example.com/unknown", "Example", "")
        val sorted = WebResearch.newestFirst(listOf(older, undated, newer))
        assertEquals(listOf("Newer report", "Older report", "Undated report"), sorted.map { it.title })
    }
}
