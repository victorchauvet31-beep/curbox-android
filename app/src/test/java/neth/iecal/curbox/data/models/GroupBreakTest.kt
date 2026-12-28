package neth.iecal.curbox.data.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupBreakTest {
    private val minute = 60_000L
    private val clock = 1_000_000L
    private val wall = 5_000_000L
    private val readyClock = clock + 120 * minute
    private val readyWall = wall + 120 * minute

    private val group = AppGroup(
        id = "g", selectedPackages = listOf("video.app"), isActive = true
    )
    private val delayed = Settings(
        blockedAppGroups = listOf(group),
        settingsChangeDelayConfig2 = SettingsChangeDelayConfig(isEnabled = true, delayMinutes = 120)
    )

    private fun Settings.ask(packages: List<String> = emptyList(), duration: Int = 120, locked: Boolean = false) =
        withBreaks("id", mapOf("g" to packages), duration, clock, wall, locked)

    private val waiting = delayed.ask()!!.appBreaks.single()

    @Test
    fun waitsThenStaysReadyUntilStarted() {
        assertTrue(waiting.isWaiting(clock))
        assertTrue(waiting.isReady(readyClock + 10_000 * minute))
        assertFalse(waiting.isRunning(readyClock, readyWall))
        assertEquals(waiting, waiting.start(clock + minute, wall + 500 * minute))
    }

    @Test
    fun startsAtOnceWithoutADelay() {
        val settings = Settings(blockedAppGroups = listOf(group.copy(hasCustomDelay = true, delayMinutes = 0))).ask()!!
        assertTrue(settings.appBreaks.single().isRunning(clock, wall))
    }

    @Test
    fun endsByItselfAndStartingAgainAddsNothing() {
        val started = waiting.start(readyClock, readyWall)
        assertTrue(started.isRunning(readyClock + 119 * minute, readyWall + 119 * minute))
        assertTrue(started.isOver(readyClock + 120 * minute, readyWall + 120 * minute))
        assertEquals(started, started.start(readyClock + 100 * minute, readyWall + 100 * minute))
    }

    @Test
    fun aClockThatStoodStillCannotStretchIt() {
        val started = waiting.start(readyClock, readyWall)
        assertTrue(started.isOver(readyClock + 10 * minute, readyWall + 120 * minute))
    }

    @Test
    fun aGroupHasOneBreakAtATime() {
        assertNull(delayed.ask()!!.ask())
        assertNull(delayed.withBreaks("id", mapOf("gone" to emptyList()), 60, clock, wall, false))
    }

    @Test
    fun coversOnlyItsGroupAndApps() {
        val apps = delayed.ask(listOf("video.app"))!!.appBreaks.single()
        assertTrue(apps.covers("g", "video.app"))
        assertFalse(apps.covers("g", "other.app"))
        assertFalse(apps.covers("h", "video.app"))
        assertTrue(waiting.covers("g", "other.app"))
    }

    @Test
    fun theLockHoldsTheStartBack() {
        val config = delayed.settingsChangeDelayConfig2.copy(requireTamperProtectionOff = true)
        val asked = delayed.copy(settingsChangeDelayConfig2 = config).ask(locked = true)!!
        assertEquals(asked, asked.startingBreaks("id", readyClock, readyWall, true))
        assertTrue(asked.startingBreaks("id", readyClock, readyWall, false).appBreaks.single().isStarted)
    }

    @Test
    fun finishedBreaksAreDropped() {
        val settings = delayed.ask()!!.startingBreaks("id", readyClock, readyWall, false)
        val later = readyClock + 121 * minute
        assertTrue(settings.withoutFinishedBreaks(later, readyWall + 121 * minute).appBreaks.isEmpty())
        assertEquals(settings, settings.withoutFinishedBreaks(readyClock, readyWall))
    }

    @Test
    fun differentAppsOfAGroupCanEachHaveABreak() {
        val first = delayed.ask(listOf("video.app"))!!
        assertEquals(2, first.withBreaks("two", mapOf("g" to listOf("chat.app")), 60, clock, wall, false)!!.appBreaks.size)
        assertNull(first.withBreaks("two", mapOf("g" to emptyList()), 60, clock, wall, false))
    }

    @Test
    fun anAppUnlockLeavesPriorityGroupsShut() {
        val night = group.copy(id = "night", isPriority = true)
        val groups = listOf(group, night)
        assertEquals(setOf("g"), appUnlockTargets(groups, "video.app") { false }!!.keys)
        assertNull(appUnlockTargets(groups, "video.app") { it.id == "night" })
        assertEquals(setOf("night"), appUnlockTargets(listOf(night), "video.app") { true }!!.keys)
        assertNull(appUnlockTargets(listOf(group, group.copy(id = "x", warningScreenConfig = AppBlockerWarningScreenConfig(isProceedDisabled = true))), "video.app") { false })
    }

    @Test
    fun aCustomDelayTakesThePlaceOfTheChangeDelay() {
        fun readyAt(minutes: Int) = delayed
            .copy(blockedAppGroups = listOf(group.copy(hasCustomDelay = true, delayMinutes = minutes)))
            .ask()!!.appBreaks.single().readyAtMs
        assertEquals(clock + 5 * minute, readyAt(5))
        assertTrue(readyAt(0) <= clock)
        assertEquals(readyClock, waiting.readyAtMs)
    }

    @Test
    fun anAppInOnlyTaskGroupsIsNotUnlockedByItself() {
        val tag = AppBlockerWarningScreenConfig(isNfcUnlockRequirementEnabled = true)
        val tagged = group.copy(id = "tag", warningScreenConfig = tag)
        assertNull(appUnlockTargets(listOf(tagged), "video.app") { true })
        assertEquals(setOf("g", "tag"), appUnlockTargets(listOf(group, tagged), "video.app") { true }!!.keys)
    }

    @Test
    fun anAppByItselfWaitsForItsSlowestGroup() {
        val quick = group.copy(id = "quick", hasCustomDelay = true, delayMinutes = 5)
        val both = delayed.copy(blockedAppGroups = listOf(group, quick))
        fun readyAt(packages: List<String>) =
            both.withBreaks("id", mapOf("quick" to packages), 15, clock, wall, false)!!.appBreaks.single().readyAtMs
        assertEquals(clock + 5 * minute, readyAt(emptyList()))
        assertEquals(clock + 120 * minute, readyAt(listOf("video.app")))
    }

    @Test
    fun anEasierGroupWaitsBeforeItCanUnlockABlockedApp() {
        val quick = group.copy(id = "quick", hasCustomDelay = true, delayMinutes = 0)
        val saved = delayed.copy(blockedAppGroups = listOf(group, quick)).withActivationWaits(delayed, clock)
        assertEquals(clock + 120 * minute, saved.blockedAppGroups.last().unlockableAtMs)
        assertEquals(0L, saved.blockedAppGroups.first().unlockableAtMs)
        assertNull(saved.withBreaks("id", mapOf("quick" to emptyList()), 15, clock, wall, false))
        assertEquals(saved, saved.withActivationWaits(saved, clock + minute))
    }
}
