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
        assertTrue(WebResearch.shouldSearch("search for Gemini 4 updates"))
        assertTrue(WebResearch.shouldSearch("internet la search pannu Gemini updates"))
        assertTrue(WebResearch.isExplicitSearchRequest("Search the web for Gemini updates"))
        assertTrue(WebResearch.isExplicitSearchRequest("internet la search pannu Gemini updates"))
        assertFalse(WebResearch.isExplicitSearchRequest("What is web search?"))
    }

    @Test
    fun ordinaryKnowledgeQuestionsTriggerLiveResearch() {
        assertTrue(WebResearch.shouldSearch("What is photosynthesis?"))
        assertTrue(WebResearch.shouldSearch("Explain Newton's second law"))
        assertTrue(WebResearch.shouldSearch("How does Wi-Fi work?"))
        assertTrue(WebResearch.shouldSearch("teach me about machine learning"))
    }

    @Test
    fun simpleArithmeticStaysLocalWithoutWebLookup() {
        assertFalse(WebResearch.shouldSearch("What is 12 times 9?"))
        assertFalse(WebResearch.shouldSearch("Calculate 47 plus 23"))
    }

    @Test
    fun parsesDuckDuckGoResultLinksAndSnippets() {
        val html = """
            <html><body>
              <div class="result">
                <a class="result__a" href="https://duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Farticle">Example article</a>
                <a class="result__snippet">A short source summary.</a>
              </div>
            </body></html>
        """.trimIndent()
        val results = WebResearch.parseDuckDuckGoResults(html)
        assertEquals(1, results.size)
        assertEquals("Example article", results[0].title)
        assertEquals("https://example.com/article", results[0].url)
        assertEquals("example.com", results[0].publisher)
        assertEquals("A short source summary.", results[0].snippet)
    }

    @Test
    fun stripsSearchPrefixBeforeSendingQueryToSearchEngines() {
        assertEquals("Gemini 4 release", WebResearch.normalizeSearchQuery("Search the web for Gemini 4 release"))
        assertEquals("Gemini 4 release", WebResearch.normalizeSearchQuery("internet la search pannu Gemini 4 release"))
        assertEquals("Gemini 4 release", WebResearch.normalizeSearchQuery("இணையத்தில் தேடு Gemini 4 release"))
        assertEquals("What is web search?", WebResearch.normalizeSearchQuery("What is web search?"))
    }

    @Test
    fun parsesFirecrawlSearchResultsAndExtractedMarkdown() {
        val payload = """{
          "success": true,
          "data": [
            {
              "title": "Example source",
              "description": "Short result summary",
              "url": "https://example.com/article",
              "markdown": "# Example source\\nFull page evidence",
              "metadata": {
                "ogSiteName": "Example Publisher",
                "publishedTime": "2027-01-01T10:00:00Z"
              }
            }
          ]
        }"""
        val results = WebResearch.parseFirecrawlResults(payload)
        assertEquals(1, results.size)
        assertEquals("Example source", results[0].title)
        assertEquals("https://example.com/article", results[0].url)
        assertEquals("Example Publisher", results[0].publisher)
        assertTrue(results[0].pageContent.contains("Full page evidence"))
        assertTrue(results[0].publishedEpochMillis != null)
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
