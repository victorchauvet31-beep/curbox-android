package neth.iecal.curbox.data.models

/** One waiting change to one group: the group as it will be, or null once it is deleted. */
data class GroupStep(val groupId: String, val group: AppGroup?, val requestedAtMs: Long, val appliesAtMs: Long)

/** [live] works from now on. [steps] still wait, and [addedWaitMs] is the longest new wait, if any. */
data class StagedGroups(val live: List<AppGroup>, val steps: List<GroupStep>, val addedWaitMs: Long?)

fun List<AppGroup>.withGroup(id: String, group: AppGroup?): List<AppGroup> = when {
    group == null -> filterNot { it.id == id }
    any { it.id == id } -> map { if (it.id == id) group else it }
    else -> this + group
}

/**
 * Sorts an edit of the groups into what starts now and what waits. Every weaker change waits on
 * its own, so a later one never pushes an earlier one back. The changes of one group build on
 * each other, so a later one can't start before an earlier one either.
 *
 * [requested] is the groups as last asked for, and [wanted] as asked for now. [waitMinutes] is how
 * long a weaker change of a group waits, given the groups with that change made.
 */
fun stageGroupChanges(
    live: List<AppGroup>,
    steps: List<GroupStep>,
    requested: List<AppGroup>,
    wanted: List<AppGroup>,
    nowMs: Long,
    isHeldByLock: Boolean,
    isSameOrStricter: (old: List<AppGroup>, new: List<AppGroup>) -> Boolean,
    waitMinutes: (candidate: List<AppGroup>) -> Int
): StagedGroups {
    // A new picture opens nothing, so it never waits, and waiting changes take it too.
    val icons = wanted.associate { it.id to it.icon }
    fun AppGroup.repainted() = icons[id]?.let { if (it == icon) this else copy(icon = it) } ?: this
    var newLive = live.map { it.repainted() }
    val newSteps = steps.map { it.copy(group = it.group?.repainted()) }.toMutableList()
    var addedWaitMs: Long? = null
    for (id in (requested + wanted).map { it.id }.distinct()) {
        val before = requested.find { it.id == id }?.repainted()
        val next = wanted.find { it.id == id }
        if (before == next) continue
        val candidate = newLive.withGroup(id, next)
        val wait = waitMinutes(candidate)
        if ((wait <= 0 && !isHeldByLock) ||
            isSameOrStricter(listOfNotNull(newLive.find { it.id == id }), listOfNotNull(next))
        ) {
            newLive = newLive.withGroup(id, next)
            newSteps.removeAll { it.groupId == id }
            continue
        }
        val last = newSteps.indexOfLast { it.groupId == id }
        if (last >= 0 && next != null && newSteps[last].group != null &&
            isSameOrStricter(listOfNotNull(before), listOfNotNull(next))
        ) {
            // Only adds restrictions to what already waits, so it rides along.
            newSteps[last] = newSteps[last].copy(group = next)
            continue
        }
        val appliesAt = maxOf(nowMs + wait * 60_000L, if (last >= 0) newSteps[last].appliesAtMs else 0L)
        newSteps += GroupStep(id, next, nowMs, appliesAt)
        addedWaitMs = maxOf(addedWaitMs ?: 0L, appliesAt - nowMs)
    }
    return StagedGroups(newLive, newSteps, addedWaitMs)
}
