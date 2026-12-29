package neth.iecal.curbox.utils

/** Which picture stands for a website in a group's icon. */
object SiteIcons {
    /** The website a blocked entry points at, or null when it is only a word. */
    fun host(entry: String): String? {
        val host = entry.trim().lowercase().substringAfter("://").removePrefix("*.")
            .substringBefore('/').substringBefore('?').substringBefore(':').removePrefix("www.").removePrefix("m.")
        return host.takeIf { '.' in it && ' ' !in it && '*' !in it && !it.startsWith('.') && !it.endsWith('.') }
    }

    /** The longest listed domain wins, so music.youtube.com is not taken for youtube.com. */
    fun <T> match(host: String, byDomain: Map<String, T>): T? = byDomain.entries
        .filter { host == it.key || host.endsWith("." + it.key) }
        .maxByOrNull { it.key.length }?.value

    val SHOPS = setOf("amazon.fr", "amazon.com", "temu.com", "shein.com", "leboncoin.fr")

    /** Apps to borrow an icon from when there is no logo for the website. */
    val APPS = mapOf(
        "amazon.fr" to "com.amazon.mShop.android.shopping",
        "amazon.com" to "com.amazon.mShop.android.shopping",
        "primevideo.com" to "com.amazon.avod.thirdpartyclient",
        "disneyplus.com" to "com.disney.disneyplus",
        "xbox.com" to "com.microsoft.xboxone.smartglass",
        "temu.com" to "com.einnovation.temu",
        "shein.com" to "com.zzkko",
        "leboncoin.fr" to "fr.leboncoin"
    )
}
