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
    val wallDeadlineMs: Long = 0L,
    /** Breaks asked for together share this, and are started and cancelled together. */
    val batchId: String = ""
) {
    val batch: String get() = batchId.ifEmpty { id }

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
        const val MAX_IMMEDIATE_MINUTES = 120
        const val MIN_MINUTES = 1
        const val MAX_MINUTES = 43_200
    }
}

/**
 * Adds breaks for [targets], a list of apps per group id where an empty list means the whole
 * group. They wait for the change delay when something holds weaker changes back and start at
 * once otherwise, or with [isImmediate], after the group's own checks were passed.
 *
 * Nothing can have two breaks at a time, so they can't be lined up back to back to get around
 * the wait. Returns null, adding none, when one is refused.
 */
fun Settings.withBreaks(
    batchId: String,
    targets: Map<String, List<String>>,
    durationMinutes: Int,
    clockMs: Long,
    wallMs: Long,
    isLocked: Boolean,
    isImmediate: Boolean = false
): Settings? {
    if (targets.isEmpty()) return null
    if (isImmediate && settingsChangeDelayConfig2.isHeldByLock(isLocked)) return null
    // Skipping a wait with the group's checks only opens it for a short while.
    val longest = if (isImmediate && holdsWeakerChanges(isLocked)) {
        GroupBreak.MAX_IMMEDIATE_MINUTES
    } else {
        GroupBreak.MAX_MINUTES
    }
    val current = appBreaks.filterNot { it.isOver(clockMs, wallMs) }
    val config = settingsChangeDelayConfig2
    val waitMinutes = if (config.isEnabled && !isImmediate) config.delayMinutes.coerceAtLeast(0) else 0
    val startsNow = isImmediate || !holdsWeakerChanges(isLocked)
    val added = targets.map { (groupId, packages) ->
        val group = blockedAppGroups.find { it.id == groupId } ?: return null
        if (group.unlockMethod == UnlockMethod.NEVER) return null
        val isTaken = current.any { other ->
            other.groupId == groupId &&
                (other.isWholeGroup || packages.isEmpty() || other.packages.any(packages::contains))
        }
        if (isTaken) return null
        val groupBreak = GroupBreak(
            id = "$batchId:$groupId",
            groupId = groupId,
            packages = packages,
            durationMinutes = durationMinutes.coerceIn(GroupBreak.MIN_MINUTES, longest),
            readyAtMs = clockMs + waitMinutes * 60_000L,
            batchId = batchId
        )
        if (startsNow) groupBreak.start(clockMs, wallMs) else groupBreak
    }
    return copy(appBreaks = current + added)
}

/** Starts a ready batch of breaks. "After I unlock" holds it back like any weaker change. */
fun Settings.startingBreaks(batch: String, clockMs: Long, wallMs: Long, isLocked: Boolean): Settings {
    if (settingsChangeDelayConfig2.isHeldByLock(isLocked)) return this
    val updated = appBreaks.map { if (it.batch == batch) it.start(clockMs, wallMs) else it }
    return if (updated == appBreaks) this else copy(appBreaks = updated)
}

/**
 * Which apps to open in which groups to unlock [packageName]. Priority groups are left out
 * when other groups hold the app too. Null when it can't be asked for: a group never unlocks, or
 * a priority group is blocking it now ([isBlocking]) and has to be opened by itself.
 */
fun appUnlockTargets(
    groups: List<AppGroup>,
    packageName: String,
    isBlocking: (AppGroup) -> Boolean
): Map<String, List<String>>? {
    val holding = groups.filter { group ->
        group.isActive && group.selectedPackages.any { it.trim() == packageName }
    }
    if (holding.isEmpty() || holding.any { it.unlockMethod == UnlockMethod.NEVER }) return null
    val (priority, normal) = holding.partition { it.isPriority }
    val opened = when {
        priority.isEmpty() -> normal
        holding.size == 1 -> holding
        priority.any(isBlocking) -> return null
        else -> normal
    }
    return opened.takeIf { it.isNotEmpty() }?.associate { it.id to listOf(packageName) }
}

/** Drops breaks that ended or whose group is gone. */
fun Settings.withoutFinishedBreaks(clockMs: Long, wallMs: Long): Settings {
    val groupIds = blockedAppGroups.mapTo(HashSet()) { it.id }
    val kept = appBreaks.filter { it.groupId in groupIds && !it.isOver(clockMs, wallMs) }
    return if (kept.size == appBreaks.size) this else copy(appBreaks = kept)
}
