package app.phonedive

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebResearchTest {
    @Test
    fun currentAndNewsQuestionsTriggerLiveSearch() {
        assertTrue(WebResearch.shouldSearch("What are the latest news about AI today?"))
        assertTrue(WebResearch.shouldSearch("Who is the current CEO of Microsoft?"))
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
}
