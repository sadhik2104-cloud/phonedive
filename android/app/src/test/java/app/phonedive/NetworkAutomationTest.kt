package app.phonedive

import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkAutomationTest {
    @Test fun detectsOnlyExplicitUrlCollectionRequests() {
        assertTrue(NetworkAutomation.shouldHandle("scrape this page https://example.com/products"))
        assertTrue(NetworkAutomation.shouldHandle("GET API JSON https://api.example.com/v1/items"))
        assertFalse(NetworkAutomation.shouldHandle("open https://example.com"))
        assertFalse(NetworkAutomation.shouldHandle("scrape a website"))
    }

    @Test fun extractsSeveralUrlsWithoutTrailingPunctuation() {
        val urls = NetworkAutomation.extractUrls(
            "collect data from https://example.com/a, and https://api.example.com/v1/items."
        )
        assertEquals(2, urls.size)
        assertEquals("https://example.com/a", urls[0])
        assertEquals("https://api.example.com/v1/items", urls[1])
    }

    @Test fun rejectsPrivateAndReservedAddressRanges() {
        assertFalse(NetworkAutomation.isPublicAddress(InetAddress.getByName("127.0.0.1")))
        assertFalse(NetworkAutomation.isPublicAddress(InetAddress.getByName("10.20.30.40")))
        assertFalse(NetworkAutomation.isPublicAddress(InetAddress.getByName("192.168.1.5")))
        assertFalse(NetworkAutomation.isPublicAddress(InetAddress.getByName("100.64.1.2")))
        assertTrue(NetworkAutomation.isPublicAddress(InetAddress.getByName("8.8.8.8")))
    }

    @Test fun rejectsEmbeddedUrlCredentialsAndNonHttpSchemes() {
        assertNotNull(NetworkAutomation.validatePublicUrl("https://user:pass@example.com/"))
        assertNotNull(NetworkAutomation.validatePublicUrl("file:///etc/passwd"))
    }

    @Test fun proxyParserRequiresExplicitUnauthenticatedHttpEndpoint() {
        assertNotNull(NetworkAutomation.parseProxyEndpoint("http://127.0.0.1:8080"))
        assertNull(NetworkAutomation.parseProxyEndpoint("socks5://127.0.0.1:1080"))
        assertNull(NetworkAutomation.parseProxyEndpoint("http://user:pass@proxy.example.com:8080"))
        assertNull(NetworkAutomation.parseProxyEndpoint("http://proxy.example.com"))
    }

    @Test fun extractsVisibleTextStructuredMetadataAndTables() {
        val html = """
            <html><head><title>Sample products</title>
            <meta name="description" content="A sample catalogue">
            <script type="application/ld+json">{"@type":"Product","name":"Widget"}</script>
            <script>document.cookie='x=1'</script>
            </head><body><main><h1>Widgets</h1><p>Price is 120.</p>
            <table><tr><th>Name</th><th>Price</th></tr><tr><td>Widget</td><td>120</td></tr></table>
            </main></body></html>
        """.trimIndent()
        val result = NetworkAutomation.extractHtmlData(html, "https://example.com/catalogue")
        assertTrue(result.contains("Sample products"))
        assertTrue(result.contains("A sample catalogue"))
        assertTrue(result.contains("120"))
        assertTrue(result.contains("PUBLIC JSON-LD"))
        assertFalse(result.contains("document.cookie"))
    }
}
