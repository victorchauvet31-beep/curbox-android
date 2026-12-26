package neth.iecal.curbox.data.models

/**
 * Time the user gave themselves ahead for apps that a group blocks. It first waits out the change
 * delay, then stays ready until the user starts it. Once started it opens the apps for
 * [durationMinutes], ends by itself and the group blocks them again.
 *
 * [readyAtMs] and [endsAtMs] are on [Settings.waitClock], so moving the phone's clock never makes a
 * pass ready early. That clock stands still while the phone is off, so [wallDeadlineMs], on the
 * phone's own clock, also ends a started pass and keeps a restart from making it last longer.
 * [endsAtMs] is 0 until the pass is started.
 */
data class AppPass(
    val id: String = "",
    val packages: List<String> = emptyList(),
    val durationMinutes: Int = 0,
    val readyAtMs: Long = 0L,
    val endsAtMs: Long = 0L,
    val wallDeadlineMs: Long = 0L
) {
    val isStarted: Boolean get() = endsAtMs > 0L

    fun isOver(clockMs: Long, wallMs: Long): Boolean =
        isStarted && (clockMs >= endsAtMs || wallMs >= wallDeadlineMs)

    fun isWaiting(clockMs: Long): Boolean = !isStarted && clockMs < readyAtMs

    fun isReady(clockMs: Long): Boolean = !isStarted && clockMs >= readyAtMs

    fun isRunning(clockMs: Long, wallMs: Long): Boolean = isStarted && !isOver(clockMs, wallMs)

    /** Time until a started pass ends. */
    fun remainingMs(clockMs: Long, wallMs: Long): Long =
        minOf(endsAtMs - clockMs, wallDeadlineMs - wallMs).coerceAtLeast(0L)

    /** Starts the time now. Does nothing while the pass still waits or has already started. */
    fun start(clockMs: Long, wallMs: Long): AppPass {
        if (!isReady(clockMs)) return this
        val length = durationMinutes * 60_000L
        return copy(endsAtMs = clockMs + length, wallDeadlineMs = wallMs + length)
    }

    companion object {
        const val MIN_MINUTES = 5
        const val MAX_MINUTES = 720

        fun create(
            id: String,
            packages: List<String>,
            durationMinutes: Int,
            waitMinutes: Int,
            clockMs: Long
        ): AppPass = AppPass(
            id = id,
            packages = packages,
            durationMinutes = durationMinutes.coerceIn(MIN_MINUTES, MAX_MINUTES),
            readyAtMs = clockMs + waitMinutes.coerceAtLeast(0) * 60_000L
        )
    }
}
