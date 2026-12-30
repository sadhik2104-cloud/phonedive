package app.phonedive

/** Live directory of AI services discovered through Draqee. Listings stay current on the website. */
object DraqeeTools {
    const val DIRECTORY_URL = "https://draqee.com/tools"

    /** Recognizes explicit requests to open the AI tools directory, not general questions about AI tools. */
    fun isOpenRequest(raw: String): Boolean {
        val text = Words.norm(raw)
        if (text.isBlank()) return false

        val mentionsDirectory = listOf(
            "draqee",
            "ai tools directory",
            "free ai tools",
            "free tools",
            "open source ai tools"
        ).any { term -> text.contains(term) }

        val asksToOpen = listOf(
            "open", "launch", "browse", "visit", "show", "go to",
            "open pannu", "browse pannu", "thira", "thirandu", "thiranthu"
        ).any(text::contains)

        return mentionsDirectory && asksToOpen
    }
}
