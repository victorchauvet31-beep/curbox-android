package neth.iecal.curbox.utils

import neth.iecal.curbox.data.models.AppGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SiteAccessTest {
    private fun group(allowsOnly: Boolean, vararg websites: String) = AppGroup(
        selectedKeywords = websites.toList(), allowsOnlyWebsites = allowsOnly
    )

    @Test fun anAllowListGetsTheWebsiteWithItsSubdomains() {
        val opened = SiteAccess.opened(group(true, "a.com"), "m.youtube.com/watch", false)
        assertEquals(listOf("a.com", "*.youtube.com"), opened?.selectedKeywords)
    }

    @Test fun aBlockListLosesOnlyTheEntriesForThatWebsite() {
        val opened = SiteAccess.opened(group(false, "a.com", "*.youtube.com"), "m.youtube.com", false)
        assertEquals(listOf("a.com"), opened?.selectedKeywords)
    }

    @Test fun wordsPatternsAndImportedListsCannotBeOpenedForOneWebsite() {
        assertNull(SiteAccess.opened(group(false, "youtube"), "youtube.com", false))
        assertNull(SiteAccess.opened(group(false, "/shorts"), "youtube.com/shorts", false))
        assertNull(SiteAccess.opened(group(false, "youtube.com"), "youtube.com", true))
    }
}
