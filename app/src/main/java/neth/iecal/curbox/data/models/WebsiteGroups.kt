package neth.iecal.curbox.data.models

/** What a website group does on the websites it lists. */
object WebsiteContent {
    const val PAGE = "page"
    const val VIDEOS = "videos"
    /** Images and videos. */
    const val MEDIA = "media"

    val CATEGORIES = listOf("ads", "adult", "gambling", "social", "fakenews")

    /** The higher, the more is blocked. */
    fun strictness(content: String): Int = when (content) {
        VIDEOS -> 1
        MEDIA -> 2
        else -> 3
    }
}

private const val WEB_SUFFIX = "-web"

private val AppGroup.hasApps: Boolean get() = selectedPackages.isNotEmpty() || autoAddNewApps

val AppGroup.isWebsiteGroup: Boolean get() = !hasApps && hasWebsites

/**
 * Apps and websites are blocked by separate groups, since time spent can't be limited on websites.
 * A group holding both keeps its apps, and its websites move to a group of their own that blocks
 * them whenever its schedule is on.
 */
fun List<AppGroup>.splitMixedGroups(): List<AppGroup> {
    if (none { it.hasApps && it.hasWebsites }) return this
    val result = map { group ->
        if (!group.hasApps || !group.hasWebsites) group
        else group.copy(
            selectedKeywords = emptyList(),
            websiteLists = emptyList(),
            websiteCategories = emptyList(),
            websiteExceptions = emptyList(),
            allowsOnlyWebsites = false
        )
    }.toMutableList()
    for (group in filter { it.hasApps && it.hasWebsites }) {
        val id = group.id + WEB_SUFFIX
        val index = result.indexOfFirst { it.id == id }
        if (index >= 0) {
            val existing = result[index]
            result[index] = existing.copy(
                selectedKeywords = (existing.selectedKeywords + group.selectedKeywords).distinct(),
                websiteLists = (existing.websiteLists + group.websiteLists).distinctBy { it.id }
            )
        } else {
            result += group.copy(
                id = id,
                selectedPackages = emptyList(),
                autoAddNewApps = false,
                config = group.config?.copy(usage = AppUsageConfig(uniformLimit = 0)),
                warningScreenConfig = group.warningScreenConfig.copy(isOnOpenConfig = false)
            )
        }
    }
    return result
}
