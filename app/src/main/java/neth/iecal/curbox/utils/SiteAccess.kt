package neth.iecal.curbox.utils

import neth.iecal.curbox.data.models.AppGroup

/** What it takes for a group to stop blocking a website, asked for from the blocked screen. */
object SiteAccess {

    /** The website of a URL, without "www." or the mobile "m.". */
    fun siteOf(urlIdentifier: String): String = urlIdentifier.trim().lowercase()
        .substringAfter("://")
        .takeWhile { it != '/' && it != '?' && it != '#' }
        .removePrefix("www.")
        .removePrefix("m.")

    /**
     * [group] changed so that it lets [urlIdentifier] through: its website added to an allow
     * list, or taken off a block list. Null when a block comes from something that covers more
     * than one website, such as a word or an imported list ([isBlockedByImportedList]).
     */
    fun opened(group: AppGroup, urlIdentifier: String, isBlockedByImportedList: Boolean): AppGroup? {
        val site = siteOf(urlIdentifier)
        if (!site.contains('.')) return null
        if (group.allowsOnlyWebsites) {
            return group.copy(selectedKeywords = (group.selectedKeywords + "*.$site").distinct())
        }
        if (isBlockedByImportedList) return null
        val blocking = group.selectedKeywords.filter {
            KeywordMatcher.matchesPatterns(KeywordMatcher.compileKeywords(listOf(it)), urlIdentifier)
        }
        val hasReadyLists = group.websiteCategories.isNotEmpty()
        if ((blocking.isEmpty() && !hasReadyLists) || !blocking.all(::namesOneWebsite)) return null
        // Curbox doesn't hold the ready made lists, so the website is noted as an exception to them.
        return group.copy(
            selectedKeywords = group.selectedKeywords - blocking.toSet(),
            websiteExceptions =
                if (hasReadyLists) (group.websiteExceptions + "*.$site").distinct()
                else group.websiteExceptions
        )
    }

    /** True for entries like "youtube.com", "*.youtube.com" or "youtube.com/shorts". */
    private fun namesOneWebsite(entry: String): Boolean {
        val text = entry.trim().removePrefix("*.")
        return !text.startsWith("r:", ignoreCase = true) && !text.startsWith("/") &&
            !text.contains('*') && !text.contains('?') &&
            text.substringAfter("://").substringBefore('/').contains('.')
    }
}
