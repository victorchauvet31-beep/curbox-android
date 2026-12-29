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

private val AppGroup.hasApps: Boolean get() = selectedPackages.isNotEmpty() || autoAddNewApps

val AppGroup.isWebsiteGroup: Boolean get() = !hasApps && hasWebsites
