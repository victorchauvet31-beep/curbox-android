package neth.iecal.curbox.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SiteIconsTest {
    @Test
    fun findsTheWebsiteOfAnEntry() {
        assertEquals("youtube.com", SiteIcons.host("*.youtube.com"))
        assertEquals("play.geforcenow.com", SiteIcons.host("https://play.geforcenow.com/mall"))
        assertNull(SiteIcons.host("casino"))
    }

    @Test
    fun theLongestDomainWins() {
        val logos = mapOf("youtube.com" to 1, "music.youtube.com" to 2)
        assertEquals(2, SiteIcons.match("music.youtube.com", logos))
        assertNull(SiteIcons.match("notyoutube.com", logos))
    }
}
