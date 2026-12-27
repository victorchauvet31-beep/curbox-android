package neth.iecal.curbox.data.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DelayPasswordTest {
    private val delayed = Settings(
        settingsChangeDelayConfig2 = SettingsChangeDelayConfig(isEnabled = true, delayMinutes = 60)
    )

    private fun withPassword(settings: Settings) = settings.copy(
        settingsChangeDelayConfig2 = settings.settingsChangeDelayConfig2.copy(
            passwordHash = DelayPassword.hash("secret1")
        )
    )

    @Test
    fun aFirstPasswordWaitsWhileADelayIsOn() {
        val config = delayed.requestPassword("secret1", 1000, false).settingsChangeDelayConfig2
        assertEquals("", config.passwordHash)
        assertEquals(1000 + 3_600_000L, config.pendingChanges.single().appliesAtMs)
    }

    @Test
    fun withoutADelayItWorksRightAway() {
        val config = Settings().requestPassword("secret1", 1000, false).settingsChangeDelayConfig2
        assertTrue(DelayPassword.matches("secret1", config.passwordHash))
    }

    @Test
    fun onlyTheRightPasswordSkipsAWait() {
        val pass = GroupBreak("pass", "g", durationMinutes = 60, readyAtMs = 1000 + 60 * 60_000L)
        val settings = withPassword(delayed).copy(appBreaks = listOf(pass))
        assertNull(settings.skipWait("pass", "wrong!!", 2000, false))
        val skipped = settings.skipWait("pass", "secret1", 2000, false)
        assertNotNull(skipped)
        assertTrue(skipped!!.appBreaks.single().isReady(2000))
    }

    @Test
    fun itCannotSkipItsOwnWait() {
        val pending = delayed.requestPassword("secret1", 1000, false)
        assertNull(pending.skipWait(PASSWORD_KEY, "secret1", 2000, false))
    }

    @Test
    fun theCommitmentLockStillHolds() {
        val held = withPassword(
            Settings(settingsChangeDelayConfig2 = SettingsChangeDelayConfig(requireTamperProtectionOff = true))
        ).copy(appBreaks = listOf(GroupBreak("pass", "g", durationMinutes = 60, readyAtMs = 1000 + 60 * 60_000L)))
        assertNull(held.skipWait("pass", "secret1", 2000, true))
    }
}
