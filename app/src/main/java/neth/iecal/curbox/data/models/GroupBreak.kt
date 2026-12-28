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

    val isWebsites: Boolean get() = packages == listOf(WEBSITES)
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
        /** Stands in [packages] for the websites of a group. */
        const val WEBSITES = "web:"
        const val MIN_MINUTES = 1
        const val MAX_MINUTES = 43_200
    }
}

/** What a break waits for before it can be started. */
enum class BreakWait {
    /** The unlock delay of the group. */
    GROUP_DELAY,
    /** The shorter wait of a group whose proof was just shown. */
    SKIPPED,
    /** Turning a group off waits for the change delay, or the group's own when that is longer. */
    TURN_OFF
}

/**
 * Adds breaks for [targets], a list of apps per group id where an empty list means the whole
 * group. They start together after the longest wait among them, or at once when there is none.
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
    wait: BreakWait = BreakWait.GROUP_DELAY
): Settings? {
    if (targets.isEmpty()) return null
    val current = appBreaks.filterNot { it.isOver(clockMs, wallMs) }
    val config = settingsChangeDelayConfig2
    val changeDelay = if (config.isEnabled) config.delayMinutes.coerceAtLeast(0) else 0
    var waitMinutes = 0
    for ((groupId, packages) in targets) {
        val group = blockedAppGroups.find { it.id == groupId } ?: return null
        if (wait != BreakWait.TURN_OFF && !group.canBeUnlocked) return null
        val isTaken = current.any { other ->
            other.groupId == groupId &&
                (other.isWholeGroup || packages.isEmpty() || other.packages.any(packages::contains))
        }
        if (isTaken) return null
        val minutes = when (wait) {
            BreakWait.GROUP_DELAY -> group.delayMinutes
            BreakWait.SKIPPED -> when {
                group.delayMinutes <= 0 -> 0
                group.warningScreenConfig.canSkipDelay -> group.skipDelayMinutes
                else -> return null
            }
            BreakWait.TURN_OFF -> maxOf(changeDelay, group.delayMinutes)
        }
        waitMinutes = maxOf(waitMinutes, minutes)
    }
    val startsNow = waitMinutes <= 0 && !config.isHeldByLock(isLocked)
    // Without any wait, opening something does not get around the change delay for long.
    val longest = if (wait != BreakWait.TURN_OFF && startsNow && holdsWeakerChanges(isLocked)) {
        GroupBreak.MAX_IMMEDIATE_MINUTES
    } else {
        GroupBreak.MAX_MINUTES
    }
    val added = targets.map { (groupId, packages) ->
        val groupBreak = GroupBreak(
            id = "$batchId:$groupId",
            groupId = groupId,
            packages = packages,
            durationMinutes = durationMinutes.coerceIn(GroupBreak.MIN_MINUTES, longest),
            readyAtMs = clockMs + waitMinutes.coerceAtLeast(0) * 60_000L,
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
    if (holding.isEmpty() || holding.any { !it.canBeUnlocked }) return null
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
