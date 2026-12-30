package neth.iecal.curbox.utils

import neth.iecal.curbox.data.models.AppGroup
import neth.iecal.curbox.data.models.Settings
import neth.iecal.curbox.data.models.withActivationWaits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SiteIconsTest {
    @Test
    fun aNewGroupWaitsForAWebsiteHeldElsewhere() {
        val held = AppGroup(id = "a", isActive = true, selectedKeywords = listOf("youtube.com"), hasCustomDelay = true, delayMinutes = 60)
        val added = AppGroup(id = "b", isActive = true, selectedKeywords = listOf("*.youtube.com"), hasCustomDelay = true)
        val before = Settings(blockedAppGroups = listOf(held))
        val after = before.copy(blockedAppGroups = listOf(held, added)).withActivationWaits(before, 1_000L)
        assertEquals(1_000L + 3_600_000L, after.blockedAppGroups[1].unlockableAtMs)
    }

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
