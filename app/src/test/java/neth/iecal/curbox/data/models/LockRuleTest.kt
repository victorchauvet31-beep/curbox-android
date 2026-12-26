package neth.iecal.curbox.data.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LockRuleTest {
    private val hour = 60 * 60_000L
    private val apps = GatedSettingsField.APP_GROUPS
    private val grayscale = GatedSettingsField.GRAYSCALE_GROUPS
    private val generalDay = Settings(
        settingsChangeDelayConfig2 = SettingsChangeDelayConfig(isEnabled = true, delayMinutes = 1440)
    )

    private fun Settings.config() = settingsChangeDelayConfig2
    private fun Settings.ask(field: GatedSettingsField, rule: LockRule?, now: Long = 0L) =
        requestLockRule(field, rule, now, isLocked = false)

    private fun withRule(rule: LockRule) = Settings(
        settingsChangeDelayConfig2 = SettingsChangeDelayConfig(
            fieldRules = mapOf(apps.name to rule),
            passwordHash = LockPassword.hash("secret1")
        )
    )

    @Test
    fun eachSettingWaitsOnlyItsOwnDelay() {
        val settings = generalDay.copy(
            settingsChangeDelayConfig2 = generalDay.config().copy(
                fieldRules = mapOf(grayscale.name to LockRule(10))
            )
        )
        assertEquals(10, settings.config().ruleFor(grayscale).delayMinutes)
        assertEquals(1440, settings.config().ruleFor(apps).delayMinutes)
        val changed = settings.ask(grayscale, LockRule(0))
        val pending = changed.config().pendingChanges.single()
        assertEquals(10 * 60_000L, pending.appliesAtMs)
    }

    @Test
    fun stricterRuleAppliesAtOnceAndWeakerOneWaits() {
        val strict = generalDay.ask(apps, LockRule(2880))
        assertEquals(LockRule(2880), strict.config().fieldRules[apps.name])
        val weaker = strict.ask(apps, LockRule(60))
        assertEquals(LockRule(2880), weaker.config().fieldRules[apps.name])
        val pending = weaker.config().pendingChanges.single()
        assertEquals(48 * hour, pending.appliesAtMs)
        assertEquals(LockRule(60), weaker.applyLockChange(pending)!!.config().fieldRules[apps.name])
    }

    @Test
    fun goingBackToTheGeneralDelayIsGatedToo() {
        val strict = generalDay.ask(apps, LockRule(2880))
        val back = strict.ask(apps, null)
        val pending = back.config().pendingChanges.single()
        assertEquals(48 * hour, pending.appliesAtMs)
        assertTrue(back.applyLockChange(pending)!!.config().fieldRules.isEmpty())
    }

    @Test
    fun passwordRuleIsRefusedWithoutAPassword() {
        val rule = LockRule(60, LockMethod.PASSWORD)
        assertEquals(generalDay, generalDay.ask(apps, rule))
    }

    @Test
    fun passwordStartsAPasswordChange() {
        val waiting = withRule(LockRule(0, LockMethod.PASSWORD)).ask(apps, LockRule(0))
        val key = LOCK_RULE_PREFIX + apps.name
        assertEquals(
            LockRule.FORGOT_PASSWORD_MINUTES * 60_000L,
            waiting.config().pendingChanges.single().appliesAtMs
        )
        assertNull(waiting.openWithPassword(key, "wrong12", 5L))
        val opened = waiting.openWithPassword(key, "secret1", 5L)
        assertEquals(5L, opened!!.config().pendingChanges.single().appliesAtMs)
    }

    @Test
    fun bothNeedsTheDelayBeforeThePassword() {
        val waiting = withRule(LockRule(60, LockMethod.BOTH)).ask(apps, LockRule(0))
        val key = LOCK_RULE_PREFIX + apps.name
        assertNull(waiting.openWithPassword(key, "secret1", hour - 1))
        assertNotNull(waiting.openWithPassword(key, "secret1", hour))
    }

    @Test
    fun passwordCannotOpenADelayOnlyChange() {
        val waiting = withRule(LockRule(60)).ask(apps, LockRule(0))
        assertNull(waiting.openWithPassword(LOCK_RULE_PREFIX + apps.name, "secret1", 10 * hour))
    }

    @Test
    fun methodChangesNeverGetEasierAtOnce() {
        val delay = LockRule(60)
        val either = LockRule(60, LockMethod.EITHER)
        val password = LockRule(60, LockMethod.PASSWORD)
        val both = LockRule(60, LockMethod.BOTH)
        assertTrue(!either.isSameOrStricterThan(delay))
        assertTrue(!password.isSameOrStricterThan(delay))
        assertTrue(!delay.isSameOrStricterThan(password))
        assertTrue(!delay.isSameOrStricterThan(both))
        assertTrue(!password.isSameOrStricterThan(both))
        assertTrue(delay.isSameOrStricterThan(either))
        assertTrue(both.isSameOrStricterThan(delay))
        assertTrue(both.isSameOrStricterThan(password))
    }

    @Test
    fun changingThePasswordNeedsTheCurrentOne() {
        val settings = withRule(LockRule(60, LockMethod.EITHER))
        assertNull(settings.withPassword("wrong12", "another1"))
        val changed = settings.withPassword("secret1", "another1")!!
        assertTrue(LockPassword.matches("another1", changed.config().passwordHash))
    }

    @Test
    fun forgottenPasswordIsRemovedOnlyAfterTheLongWait() {
        val waiting = withRule(LockRule(60, LockMethod.PASSWORD)).requestPasswordReset(0L)
        val pending = waiting.config().pendingChanges.single()
        assertEquals(LockRule.FORGOT_PASSWORD_MINUTES * 60_000L, pending.appliesAtMs)
        assertNull(waiting.openWithPassword(PASSWORD_RESET_KEY, "secret1", 1L))
        assertEquals("", waiting.applyLockChange(pending)!!.config().passwordHash)
    }

    @Test
    fun commitmentLockHoldsRuleChangesToo() {
        val settings = Settings(
            settingsChangeDelayConfig2 = SettingsChangeDelayConfig(requireTamperProtectionOff = true)
        ).requestLockRule(apps, LockRule(60), 0L, isLocked = true)
        val weaker = settings.requestLockRule(apps, LockRule(0), 0L, isLocked = true)
        assertEquals(1, weaker.config().pendingChanges.size)
    }
}
