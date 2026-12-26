package neth.iecal.curbox.utils

import neth.iecal.curbox.data.models.GatedSettingsField
import neth.iecal.curbox.data.models.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectedAppsRestrictionTest {
    private fun settings(vararg apps: String) = Settings(protectedApps = apps.toList())

    private fun allowedNow(from: Settings, to: Settings) =
        RestrictionComparator.isSameOrStricter(GatedSettingsField.PROTECTED_APPS, from, to)

    @Test
    fun addingAnAppAppliesNowAndRemovingOneWaits() {
        assertTrue(allowedNow(settings("a"), settings("a", "b")))
        assertFalse(allowedNow(settings("a", "b"), settings("a")))
        assertFalse(allowedNow(settings("a"), settings("b")))
    }

    @Test
    fun aSwapProtectsTheNewAppRightAway() {
        val merged = RestrictionComparator.applyStricterGroups(
            GatedSettingsField.PROTECTED_APPS, settings("a"), settings("b")
        )
        assertEquals(listOf("a", "b"), merged.protectedApps)
    }
}
