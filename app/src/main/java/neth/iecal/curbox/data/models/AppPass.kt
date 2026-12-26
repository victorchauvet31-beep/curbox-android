package neth.iecal.curbox.data.models

/**
 * Time the user gave themselves ahead for apps that a group blocks. It waits out the change delay,
 * opens the apps for [durationMinutes], then ends by itself and the group blocks them again.
 *
 * [startsAtMs] and [endsAtMs] are on [Settings.waitClock], so moving the phone's clock never starts
 * a pass early. That clock stands still while the phone is off, so [wallDeadlineMs], on the phone's
 * own clock, also ends the pass and keeps a restart from making it last longer.
 */
data class AppPass(
    val id: String = "",
    val packages: List<String> = emptyList(),
    val durationMinutes: Int = 0,
    val startsAtMs: Long = 0L,
    val endsAtMs: Long = 0L,
    val wallDeadlineMs: Long = 0L
) {
    fun isOver(clockMs: Long, wallMs: Long): Boolean = clockMs >= endsAtMs || wallMs >= wallDeadlineMs

    fun isWaiting(clockMs: Long, wallMs: Long): Boolean = !isOver(clockMs, wallMs) && clockMs < startsAtMs

    fun isRunning(clockMs: Long, wallMs: Long): Boolean = !isOver(clockMs, wallMs) && clockMs >= startsAtMs

    /** Time until a running pass ends. */
    fun remainingMs(clockMs: Long, wallMs: Long): Long =
        minOf(endsAtMs - clockMs, wallDeadlineMs - wallMs).coerceAtLeast(0L)

    companion object {
        const val MIN_MINUTES = 5
        const val MAX_MINUTES = 720

        fun create(
            id: String,
            packages: List<String>,
            durationMinutes: Int,
            waitMinutes: Int,
            clockMs: Long,
            wallMs: Long
        ): AppPass {
            val duration = durationMinutes.coerceIn(MIN_MINUTES, MAX_MINUTES)
            val startsAtMs = clockMs + waitMinutes.coerceAtLeast(0) * 60_000L
            val length = duration * 60_000L
            return AppPass(
                id = id,
                packages = packages,
                durationMinutes = duration,
                startsAtMs = startsAtMs,
                endsAtMs = startsAtMs + length,
                wallDeadlineMs = wallMs + (startsAtMs - clockMs) + length
            )
        }
    }
}
