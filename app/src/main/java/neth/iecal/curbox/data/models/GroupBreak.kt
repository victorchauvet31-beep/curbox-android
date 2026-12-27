package neth.iecal.curbox.data.models

/**
 * A group, or some apps of it, left open for a while before going back to normal by itself. The
 * group itself is never edited, so there is nothing to put back afterwards. An empty [packages]
 * turns the whole group off, websites included.
 *
 * It first waits out the change delay, then stays ready until the user starts it.
 *
 * [readyAtMs] and [endsAtMs] are on [Settings.waitClock], so moving the phone's clock never makes
 * it ready early. That clock stands still while the phone is off, so [wallDeadlineMs], on the
 * phone's own clock, also ends a started one and keeps a restart from making it last longer.
 * [endsAtMs] is 0 until it is started.
 */
data class GroupBreak(
    val id: String = "",
    val groupId: String = "",
    val packages: List<String> = emptyList(),
    val durationMinutes: Int = 0,
    val readyAtMs: Long = 0L,
    val endsAtMs: Long = 0L,
    val wallDeadlineMs: Long = 0L
) {
    val isWholeGroup: Boolean get() = packages.isEmpty()

    val isStarted: Boolean get() = endsAtMs > 0L

    fun isOver(clockMs: Long, wallMs: Long): Boolean =
        isStarted && (clockMs >= endsAtMs || wallMs >= wallDeadlineMs)

    fun isWaiting(clockMs: Long): Boolean = !isStarted && clockMs < readyAtMs

    fun isReady(clockMs: Long): Boolean = !isStarted && clockMs >= readyAtMs

    fun isRunning(clockMs: Long, wallMs: Long): Boolean = isStarted && !isOver(clockMs, wallMs)

    /** Whether this leaves [packageName] open in the group [ofGroupId], once running. */
    fun covers(ofGroupId: String, packageName: String): Boolean =
        groupId == ofGroupId && (isWholeGroup || packageName in packages)

    /** Time until a started one ends. */
    fun remainingMs(clockMs: Long, wallMs: Long): Long =
        minOf(endsAtMs - clockMs, wallDeadlineMs - wallMs).coerceAtLeast(0L)

    /** Starts the time now. Does nothing while it still waits or has already started. */
    fun start(clockMs: Long, wallMs: Long): GroupBreak {
        if (!isReady(clockMs)) return this
        val length = durationMinutes * 60_000L
        return copy(endsAtMs = clockMs + length, wallDeadlineMs = wallMs + length)
    }

    companion object {
        const val MIN_MINUTES = 1
        const val MAX_MINUTES = 43_200
    }
}

/**
 * Adds a break for a group, waiting for the change delay when something holds weaker changes back
 * and starting at once otherwise. A group has one at a time, so they can't be lined up back to
 * back to get around the wait. Returns null when the group already has one or does not exist.
 */
fun Settings.withBreak(
    id: String,
    groupId: String,
    packages: List<String>,
    durationMinutes: Int,
    clockMs: Long,
    wallMs: Long,
    isLocked: Boolean
): Settings? {
    if (blockedAppGroups.none { it.id == groupId }) return null
    val others = appBreaks.filterNot { it.isOver(clockMs, wallMs) }
    if (others.any { it.groupId == groupId }) return null
    val config = settingsChangeDelayConfig2
    val waitMinutes = if (config.isEnabled) config.delayMinutes.coerceAtLeast(0) else 0
    val added = GroupBreak(
        id = id,
        groupId = groupId,
        packages = packages,
        durationMinutes = durationMinutes.coerceIn(GroupBreak.MIN_MINUTES, GroupBreak.MAX_MINUTES),
        readyAtMs = clockMs + waitMinutes * 60_000L
    )
    val placed = if (holdsWeakerChanges(isLocked)) added else added.start(clockMs, wallMs)
    return copy(appBreaks = others + placed)
}

/** Starts a ready break. "After I unlock" holds it back like any weaker change. */
fun Settings.startingBreak(id: String, clockMs: Long, wallMs: Long, isLocked: Boolean): Settings {
    if (settingsChangeDelayConfig2.isHeldByLock(isLocked)) return this
    val updated = appBreaks.map { if (it.id == id) it.start(clockMs, wallMs) else it }
    return if (updated == appBreaks) this else copy(appBreaks = updated)
}

/** Drops breaks that ended or whose group is gone. */
fun Settings.withoutFinishedBreaks(clockMs: Long, wallMs: Long): Settings {
    val groupIds = blockedAppGroups.mapTo(HashSet()) { it.id }
    val kept = appBreaks.filter { it.groupId in groupIds && !it.isOver(clockMs, wallMs) }
    return if (kept.size == appBreaks.size) this else copy(appBreaks = kept)
}
