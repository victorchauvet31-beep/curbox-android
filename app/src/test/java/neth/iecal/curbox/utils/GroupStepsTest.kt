package neth.iecal.curbox.utils

import neth.iecal.curbox.data.models.AppGroup
import neth.iecal.curbox.data.models.GroupStep
import neth.iecal.curbox.data.models.StagedGroups
import neth.iecal.curbox.data.models.stageGroupChanges
import neth.iecal.curbox.data.models.withGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupStepsTest {
    private fun group(id: String, vararg apps: String) = AppGroup(id = id, selectedPackages = apps.toList())
    private val live = listOf(group("a", "x", "y", "z"), group("b", "u", "v"))

    /** Stricter means that no app is let go. */
    private fun stage(before: StagedGroups, wanted: List<AppGroup>, nowMs: Long, wait: Int = 10): StagedGroups {
        val requested = before.steps.fold(before.live) { groups, step -> groups.withGroup(step.groupId, step.group) }
        return stageGroupChanges(
            before.live, before.steps, requested, wanted, nowMs, false,
            { old, new -> old.all { o -> new.any { it.id == o.id && it.selectedPackages.containsAll(o.selectedPackages) } } },
            { wait }
        )
    }

    private val start = StagedGroups(live, emptyList(), null)

    @Test
    fun aLaterChangeKeepsTheEarlierTime() {
        val first = stage(start, live.withGroup("a", group("a", "x", "y")), 0)
        val second = stage(first, live.withGroup("a", group("a", "x")), 60_000)
        assertEquals(listOf(600_000L, 660_000L), second.steps.map(GroupStep::appliesAtMs))
        assertEquals(listOf("x", "y"), second.steps[0].group?.selectedPackages)
        assertEquals(live, second.live)
    }

    @Test
    fun groupsWaitApart() {
        val first = stage(start, live.withGroup("a", group("a", "x")), 0)
        val wanted = live.withGroup("a", group("a", "x")).withGroup("b", group("b", "u"))
        val second = stage(first, wanted, 300_000, wait = 1)
        assertEquals(listOf(600_000L, 360_000L), second.steps.map(GroupStep::appliesAtMs))
    }

    @Test
    fun aShorterWaitDoesNotPassAnEarlierChange() {
        val first = stage(start, live.withGroup("a", group("a", "x", "y")), 0)
        val second = stage(first, live.withGroup("a", group("a", "x")), 60_000, wait = 1)
        assertEquals(600_000L, second.steps[1].appliesAtMs)
    }

    @Test
    fun takingBackTheWholeGroupAppliesAtOnce() {
        val first = stage(start, live.withGroup("a", group("a", "x")), 0)
        val second = stage(first, live, 60_000)
        assertTrue(second.steps.isEmpty())
        assertEquals(live, second.live)
    }

    @Test
    fun aStricterEditRidesOnTheLatestChange() {
        val first = stage(start, live.withGroup("a", group("a", "x")), 0)
        val second = stage(first, live.withGroup("a", group("a", "x", "w")), 60_000)
        assertEquals(1, second.steps.size)
        assertEquals(600_000L, second.steps[0].appliesAtMs)
        assertEquals(listOf("x", "w"), second.steps[0].group?.selectedPackages)
    }
}
