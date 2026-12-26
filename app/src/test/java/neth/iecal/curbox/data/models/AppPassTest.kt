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
        AppPass.create("id", listOf("video.app"), duration, wait, clock)

    private val readyClock = clock + 120 * minute
    private val readyWall = wall + 120 * minute

    @Test
    fun waitsThenStaysReadyUntilStarted() {
        val pass = pass()
        assertTrue(pass.isWaiting(clock))
        assertTrue(pass.isReady(readyClock))
        assertTrue(pass.isReady(readyClock + 10_000 * minute))
        assertFalse(pass.isRunning(readyClock, readyWall))
    }

    @Test
    fun cannotStartWhileWaiting() {
        assertEquals(pass(), pass().start(clock + minute, wall + 500 * minute))
    }

    @Test
    fun runsFromTheStartThenEnds() {
        val started = pass().start(readyClock + 60 * minute, readyWall + 60 * minute)
        assertTrue(started.isRunning(readyClock + 179 * minute, readyWall + 179 * minute))
        assertTrue(started.isOver(readyClock + 180 * minute, readyWall + 180 * minute))
    }

    @Test
    fun startingAgainDoesNotAddTime() {
        val started = pass().start(readyClock, readyWall)
        assertEquals(started, started.start(readyClock + 100 * minute, readyWall + 100 * minute))
    }

    @Test
    fun aClockThatStoodStillCannotStretchThePass() {
        val started = pass().start(readyClock, readyWall)
        assertTrue(started.isOver(readyClock + 10 * minute, readyWall + 120 * minute))
        assertEquals(minute, started.remainingMs(readyClock + 10 * minute, readyWall + 119 * minute))
    }

    @Test
    fun durationStaysWithinLimits() {
        assertEquals(AppPass.MIN_MINUTES, pass(duration = 0).durationMinutes)
        assertEquals(AppPass.MAX_MINUTES, pass(duration = 100_000).durationMinutes)
    }
}
