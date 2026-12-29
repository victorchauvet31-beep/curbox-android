package neth.iecal.curbox.data.models

data class AppGroup(
    val id: String = "",
    val name: String = "name",
    val selectedPackages: List<String> = listOf(),
    /** Websites and keywords blocked by this group. They share its schedule and usage limit. */
    val selectedKeywords: List<String> = listOf(),
    /** Website lists imported from files. Their websites are in WebsiteLists, not in settings. */
    val websiteLists: List<WebsiteListRef> = listOf(),
    val config: AppGroupConfig? = null,
    val isActive: Boolean = false,
    /** Non-zero only while the group is using the opt-in temporary-disable escape hatch. */
    val temporarilyDisabledUntilMs: Long = 0L,
    val warningScreenConfig : AppBlockerWarningScreenConfig = AppBlockerWarningScreenConfig(),
    val autoAddNewApps: Boolean = false,
    // Advanced after every check, so an auto-added app the user removes stays removed.
    val autoAddCheckedUntilMs: Long = 0L,
    /** Whether the group waits [delayMinutes] to be unlocked, instead of the change delay. */
    val hasCustomDelay: Boolean = false,
    /** The group's own wait, which can be 0. Only used with [hasCustomDelay]. */
    val delayMinutes: Int = 0,
    /** An unlock asked for through another group does not open the apps of a priority group. */
    val isPriority: Boolean = false,
    /** Whether the whole group is offered by the Unlock button. Its apps always are. */
    val showInUnlock: Boolean = true,
    /** The websites listed are the only ones allowed, rather than the ones blocked. */
    val allowsOnlyWebsites: Boolean = false,
    /** What happens on a listed website: one of [WebsiteContent]. */
    val blockedContent: String = WebsiteContent.PAGE,
    /** Ready made lists, one of [WebsiteContent.CATEGORIES] each. Only the browser extension has them. */
    val websiteCategories: List<String> = listOf(),
    /** Websites left open although one of the ready made lists holds them. */
    val websiteExceptions: List<String> = listOf(),
    /** Whether blocking shows the warning screen. Without it, the app or page just closes. */
    val showsBlockScreen: Boolean = false,
    /** Never paused, so the apps keep working in the background. They are only kept off screen. */
    val isSoftBlock: Boolean = false,
    /** Until then on [Settings.waitClock], it blocks but can't be unlocked. 0 when it can. */
    val unlockableAtMs: Long = 0L,
    /** The picture the user chose: "emoji:" or "file:" and its value. Empty for the automatic one. */
    val icon: String = "",
    // Kept only so settings written by older versions can be migrated.
    @Deprecated("Use config")
    val blockingType: AppBlockingType = AppBlockingType.Usage, // "USAGE" or "TIME"
    @Deprecated("Use config")
    val setting:String = "",
    @Deprecated("Use config")
    val linkedTimeGroupId: String? = null,
)

/** A website list imported from a file. */
data class WebsiteListRef(
    /** A hash of the list's websites, which also names the file they are saved in. */
    val id: String = "",
    /** The name of the file it was imported from. */
    val name: String = "",
    val count: Int = 0
)

/** Websites and keywords typed into the group plus those in its imported lists. */
val AppGroup.websiteCount: Int get() = selectedKeywords.size + websiteLists.sumOf { it.count }

val AppGroup.hasWebsites: Boolean get() = allowsOnlyWebsites || selectedKeywords.isNotEmpty() ||
    websiteLists.isNotEmpty() || websiteCategories.isNotEmpty()

enum class AppBlockingType{
    Usage, Timed, OnOpen
}

data class ScheduledUsageConfig(
    val schedule: AppTimeConfig = AppTimeConfig.allDay(),
    val usage: AppUsageConfig = AppUsageConfig()
)

typealias AppGroupConfig = ScheduledUsageConfig

data class AppTimeConfig(
    var isEveryday: Boolean = true,
    var everydayIntervals: MutableList<TimeInterval> = mutableListOf(TimeInterval()),
    var dailyIntervals: MutableMap<Int, MutableList<TimeInterval>> = mutableMapOf()
) {
    companion object {
        fun allDay() = AppTimeConfig(
            isEveryday = true,
            everydayIntervals = mutableListOf(TimeInterval(0, 0, 24, 0))
        )
    }
}


data class AppUsageConfig(
    var isDailyUniform: Boolean = true,
    var uniformLimit: Long = 60,
    val dailyLimits: LongArray = LongArray(7) { 0 } // 0=Sunday
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as AppUsageConfig

        if (isDailyUniform != other.isDailyUniform) return false
        if (uniformLimit != other.uniformLimit) return false
        if (!dailyLimits.contentEquals(other.dailyLimits)) return false

        return true
    }

    override fun hashCode(): Int {
        var result = isDailyUniform.hashCode()
        result = 31 * result + uniformLimit.hashCode()
        result = 31 * result + dailyLimits.contentHashCode()
        return result
    }
}
