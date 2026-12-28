package neth.iecal.curbox.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AllowedWebsitesTest {
    private val allowed = KeywordMatcher.compileKeywords(listOf("*.wikipedia.org", "example.org")).asAllowList()
    private fun isBlocked(url: String) = KeywordMatcher.matchesPatterns(allowed, url)

    @Test fun listedWebsitesAndTheirSubdomainsStayOpen() {
        assertFalse(isBlocked("wikipedia.org"))
        assertFalse(isBlocked("fr.wikipedia.org/wiki/Paris"))
        assertTrue(isBlocked("youtube.com"))
        assertTrue(isBlocked("notwikipedia.org"))
        assertTrue(isBlocked("youtube.com/?q=wikipedia.org"))
        assertTrue(isBlocked("youtube.com?x=.wikipedia.org"))
        assertFalse(isBlocked("example.org/page"))
        assertTrue(isBlocked("fr.example.org"))
    }

    @Test fun searchPagesAndBrowserPagesStayOpen() {
        assertFalse(isBlocked("google.com/search?q=cats"))
        assertFalse(isBlocked("google.co.uk"))
        assertFalse(isBlocked("duckduckgo.com/?q=cats"))
        assertFalse(isBlocked("about:blank"))
        assertTrue(isBlocked("google.com/maps"))
        assertTrue(isBlocked("mail.google.com"))
    }

    @Test fun anEmptyAllowListBlocksEveryWebsite() {
        val none = KeywordMatcher.compileKeywords(emptyList()).asAllowList()
        assertFalse(none.isEmpty)
        assertTrue(KeywordMatcher.matchesPatterns(none, "example.com"))
    }
}
