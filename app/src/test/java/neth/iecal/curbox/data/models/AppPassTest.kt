package neth.iecal.curbox.data.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppPassTest {
    private val minute = 60_000L
    private val clock = 1_000_000L
    private val wall = 5_000_000L

    private fun pass(wait: Int = 120, duration: Int = 120) =
        AppPass.create("id", listOf("video.app"), duration, wait, clock, wall)

    @Test
    fun waitsThenRunsThenEnds() {
        val pass = pass()
        assertTrue(pass.isWaiting(clock, wall))
        assertFalse(pass.isRunning(clock + 119 * minute, wall + 119 * minute))
        assertTrue(pass.isRunning(clock + 120 * minute, wall + 120 * minute))
        assertTrue(pass.isRunning(clock + 239 * minute, wall + 239 * minute))
        assertTrue(pass.isOver(clock + 240 * minute, wall + 240 * minute))
    }

    @Test
    fun movingThePhoneClockNeverStartsItEarly() {
        assertFalse(pass().isRunning(clock + minute, wall + 121 * minute))
    }

    @Test
    fun aClockThatStoodStillCannotStretchThePass() {
        assertTrue(pass().isOver(clock + 130 * minute, wall + 240 * minute))
        assertEquals(minute, pass().remainingMs(clock + 130 * minute, wall + 239 * minute))
    }

    @Test
    fun durationStaysWithinLimits() {
        assertEquals(AppPass.MIN_MINUTES, pass(duration = 0).durationMinutes)
        assertEquals(AppPass.MAX_MINUTES, pass(duration = 100_000).durationMinutes)
    }

    @Test
    fun withNoWaitItRunsRightAway() {
        assertTrue(pass(wait = 0).isRunning(clock, wall))
    }
}
