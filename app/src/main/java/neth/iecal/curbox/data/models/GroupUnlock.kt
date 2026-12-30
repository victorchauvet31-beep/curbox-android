package neth.iecal.curbox.data.models

import neth.iecal.curbox.utils.SiteIcons

/** An NFC tag, QR code or goal that has to be shown before the group can be unlocked. */
val AppBlockerWarningScreenConfig.hasUnlockTask: Boolean
    get() = isQrUnlockRequirementEnabled || isNfcUnlockRequirementEnabled || externalUnlockCondition != null

/** False when the warning screen is set to never let the user back in. */
val AppGroup.canBeUnlocked: Boolean
    get() = !warningScreenConfig.isProceedDisabled && !warningScreenConfig.isWarningDialogHidden

/** An "on each open" group is nothing without its screen, so it always shows it. */
val AppGroup.showsScreenWhenBlocking: Boolean
    get() = showsBlockScreen || warningScreenConfig.isOnOpenConfig

val Settings.changeDelayMinutes: Int
    get() = settingsChangeDelayConfig2.let { if (it.isEnabled) it.delayMinutes.coerceAtLeast(0) else 0 }

/** How long unlocking the group takes: its own delay, or else the change delay. */
fun AppGroup.unlockDelayMinutes(changeDelayMinutes: Int): Int =
    if (hasCustomDelay) delayMinutes.coerceAtLeast(0) else changeDelayMinutes

/**
 * The warning screen as the group's delay allows it. With a delay it offers no way in, since
 * the unlock has to be asked for ahead.
 */
fun AppGroup.withUnlockRule(changeDelayMinutes: Int): AppGroup =
    if (unlockDelayMinutes(changeDelayMinutes) <= 0 && unlockableAtMs <= 0L) this
    else copy(warningScreenConfig = warningScreenConfig.copy(isProceedDisabled = true))

/** The unlocking choices of a group that are edited along with its warning screen. */
data class GroupUnlockOptions(
    val hasCustomDelay: Boolean = false,
    val delayMinutes: Int = 0,
    val isPriority: Boolean = false,
    val showInUnlock: Boolean = true,
    val showsBlockScreen: Boolean = false,
    val isSoftBlock: Boolean = false
)

/**
 * A group that newly takes an app already held by a group with a longer delay can't be unlocked
 * until that delay has passed, so adding it to an easier group is no way around the wait.
 * [before] is what was saved, and [nowMs] is on [Settings.waitClock].
 */
fun Settings.withActivationWaits(before: Settings, nowMs: Long): Settings {
    val changeDelay = before.changeDelayMinutes
    val previous = before.blockedAppGroups.associateBy { it.id }
    return copy(blockedAppGroups = blockedAppGroups.map { group ->
        val old = previous[group.id]
        val oldApps = if (old?.isActive == true) old.selectedPackages.toSet() else emptySet()
        val added = if (group.isActive) group.selectedPackages.filterNot(oldApps::contains).toSet()
        else emptySet()
        // Websites the same way, leaving aside lists of allowed ones.
        val oldSites = if (old?.isActive == true && !old.allowsOnlyWebsites) old.selectedKeywords.toSet() else emptySet()
        val addedSites = if (group.isActive && !group.allowsOnlyWebsites) {
            group.selectedKeywords.filterNot(oldSites::contains)
        } else {
            emptyList()
        }
        val longest = before.blockedAppGroups
            .filter { other ->
                other.id != group.id && other.isActive && !other.isPriority &&
                    (other.selectedPackages.any(added::contains) ||
                        !other.allowsOnlyWebsites && sharesWebsite(addedSites, other.selectedKeywords))
            }
            .maxOfOrNull { it.unlockDelayMinutes(changeDelay) } ?: 0
        val wait = if (longest > group.unlockDelayMinutes(changeDelay)) nowMs + longest * 60_000L else 0L
        group.copy(unlockableAtMs = maxOf(old?.unlockableAtMs ?: 0L, wait))
    })
}

/** Whether an entry of [added] points at a website, or uses a word, that [held] already has. */
private fun sharesWebsite(added: List<String>, held: List<String>): Boolean {
    if (added.isEmpty()) return false
    val words = held.map { it.trim().lowercase() }.toHashSet()
    val hosts = held.mapNotNull(SiteIcons::host)
    return added.any { entry ->
        val host = SiteIcons.host(entry)
        entry.trim().lowercase() in words || host != null && hosts.any {
            host == it || host.endsWith(".$it") || it.endsWith(".$host")
        }
    }
}
