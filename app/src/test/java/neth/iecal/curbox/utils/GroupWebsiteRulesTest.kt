package neth.iecal.curbox.utils

import neth.iecal.curbox.data.models.AppGroup
import neth.iecal.curbox.data.models.AppGroupConfig
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupWebsiteRulesTest {
    private fun group(allowsOnly: Boolean, vararg websites: String) = AppGroup(
        id = "g", name = "Group", selectedPackages = emptyList(),
        selectedKeywords = websites.toList(), allowsOnlyWebsites = allowsOnly, isActive = true, config = AppGroupConfig()
    )

    private fun isStricter(old: AppGroup, new: AppGroup) =
        RestrictionComparator.appGroups(listOf(old), listOf(new))

    @Test fun allowingOneMoreWebsiteWaits() {
        assertFalse(isStricter(group(true, "a.com"), group(true, "a.com", "b.com")))
        assertTrue(isStricter(group(true, "a.com", "b.com"), group(true, "a.com")))
    }

    @Test fun changingTheKindOfListWaits() {
        assertFalse(isStricter(group(true, "a.com"), group(false, "a.com")))
        assertFalse(isStricter(group(false, "a.com"), group(true, "a.com")))
    }

    @Test fun showingTheScreenAgainWaits() {
        val hidden = group(false, "a.com")
        assertFalse(isStricter(hidden, hidden.copy(showsBlockScreen = true)))
        assertTrue(isStricter(hidden.copy(showsBlockScreen = true), hidden))
    }
}
