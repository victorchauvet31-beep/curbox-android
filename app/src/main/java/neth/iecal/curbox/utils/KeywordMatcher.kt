package neth.iecal.curbox.utils

import java.net.URLDecoder
import java.util.Locale

/**
 * Keywords ready to match against URLs. Websites and paths sit in sorted arrays, so a list of
 * hundreds of thousands of websites costs a few lookups per URL instead of a full scan.
 */
class CompiledKeywords internal constructor(
    internal val regexes: List<Regex>,
    /** Websites and words matched from the start of the URL, like "youtube.com/shorts". */
    internal val prefixes: Array<String>,
    /** Paths matched from the start of the URL's path, like "/shorts". */
    internal val paths: Array<String>,
    /** Plain words with no '.' or '/', like "youtube". They are also in [prefixes]. */
    internal val words: List<String>,
    /** Imported website lists. Each is compiled once and shared, see [WebsiteLists]. */
    internal val lists: List<CompiledKeywords> = emptyList(),
    /** The patterns name the only websites allowed, so matching finds every other website. */
    internal val isAllowList: Boolean = false
) {
    val isEmpty: Boolean
        get() = !isAllowList && regexes.isEmpty() && prefixes.isEmpty() && paths.isEmpty() && lists.all { it.isEmpty }

    fun withLists(lists: List<CompiledKeywords>): CompiledKeywords =
        CompiledKeywords(regexes, prefixes, paths, words, lists, isAllowList)

    fun asAllowList(): CompiledKeywords =
        CompiledKeywords(regexes, prefixes, paths, words, lists, isAllowList = true)

    companion object {
        val EMPTY = CompiledKeywords(emptyList(), emptyArray(), emptyArray(), emptyList())
    }
}

/**
 * Pure URL/keyword matching logic shared by the keyword blocker and the UI.
 */
object KeywordMatcher {

    /**
     * Compiles a collection of keyword patterns into pre-built regexes and literals.
     *
     * Pattern types:
     *   r:<expr>   – raw regex (e.g. r:(?:shorts|reels))
     *   *  / ?     – glob wildcard (* = any chars, ? = one char)
     *   otherwise  – URL-aware literal (domain, path, or plain word)
     */
    fun compileKeywords(keywords: Iterable<String>): CompiledKeywords {
        val regexes = mutableListOf<Regex>()
        val prefixes = mutableListOf<String>()
        val paths = mutableListOf<String>()
        val words = mutableListOf<String>()
        for (input in keywords) {
            val keyword = input.trim()
            if (keyword.isEmpty()) continue

            when {
                keyword.startsWith("r:", ignoreCase = true) ->
                    runCatching { Regex(keyword.substring(2), RegexOption.IGNORE_CASE) }.getOrNull()
                        ?.let { regexes.add(it) }
                keyword.contains('*') || keyword.contains('?') ->
                    regexes.add(wildcardToRegex(normalize(keyword)))
                else -> {
                    val literal = normalize(keyword)
                    if (literal.startsWith("/")) {
                        paths.add(literal)
                    } else {
                        prefixes.add(literal)
                        if (!literal.contains('.') && !literal.contains('/')) words.add(literal)
                    }
                }
            }
        }
        return CompiledKeywords(
            regexes = regexes,
            prefixes = prefixes.toTypedArray().apply { sort() },
            paths = paths.toTypedArray().apply { sort() },
            words = words
        )
    }

    private fun wildcardToRegex(pattern: String): Regex {
        val optionalSubdomain = pattern.startsWith("*.")
        val glob = if (optionalSubdomain) pattern.removePrefix("*.") else pattern
        val escaped = buildString {
            glob.forEach { character ->
                append(
                    when (character) {
                        '*' -> ".*"
                        '?' -> "."
                        else -> Regex.escape(character.toString())
                    }
                )
            }
        }
        val prefix = when {
            optionalSubdomain -> "^(?:[^/]+\\.)?"
            pattern.startsWith("/") -> "^[^/]+"
            pattern.substringBefore('/').contains('.') -> "^"
            else -> ""
        }
        val suffix = if (optionalSubdomain && !pattern.contains('/')) "(?=$|[/?#])" else ""
        return Regex(prefix + escaped + suffix, RegexOption.IGNORE_CASE)
    }

    private fun normalize(value: String): String = value
        .trim()
        .lowercase(Locale.ROOT)
        .removePrefix("https://")
        .removePrefix("http://")
        .removePrefix("www.")
        .trimEnd('/')

    /**
     * True when [sorted] holds [text], or the part of [text] before a '/', '?' or '#'.
     * So "youtube.com" matches "youtube.com/shorts", but "youtube.co" does not.
     */
    private fun hasPrefixOf(sorted: Array<String>, text: String): Boolean {
        if (sorted.isEmpty()) return false
        for (end in 0..text.length) {
            if (end < text.length && text[end] != '/' && text[end] != '?' && text[end] != '#') continue
            if (sorted.binarySearch(text.substring(0, end)) >= 0) return true
        }
        return false
    }

    // The URL identifier keeps the raw query, so "q=youtube+shorts" must be decoded
    // before it can match the keyword "youtube shorts".
    private fun decode(url: String): String =
        runCatching { URLDecoder.decode(url, "UTF-8") }.getOrDefault(url)

    /**
     * [urlIdentifier] is a domain+path string like "youtube.com/shorts". Literals match like this:
     *   - Exact domain match:   "youtube.com"  → "youtube.com"
     *   - Domain prefix:        "youtube.com"  → "youtube.com/shorts"
     *   - www normalisation:    "www.x.com"    → "x.com/..." and vice-versa
     *   - Path segment:         "/shorts"      → "youtube.com/shorts"
     *   - Plain word anywhere:  "youtube"      → "xyzyoutube.com", "google.com/search?q=youtube"
     *   - Domain word only:     "youtube"      → "youtube.com", "m.youtube.com"
     *     (when [plainWordsMatchAnywhere] is false, so an allow list stays strict)
     *
     * Pass false for [plainWordsMatchAnywhere] when a match allows a website, so "wiki" cannot
     * allow "youtube.com/?q=wiki".
     */
    fun matchesPatterns(
        patterns: CompiledKeywords,
        urlIdentifier: String,
        plainWordsMatchAnywhere: Boolean = true
    ): Boolean =
        if (patterns.isAllowList) isOutsideAllowList(patterns, normalize(urlIdentifier))
        else matchesNormalized(patterns, normalize(urlIdentifier), plainWordsMatchAnywhere)

    private val browserPages = listOf("chrome:", "about:", "brave:", "edge:", "vivaldi:")
    private val googleHost = Regex("google(\\.[a-z]{2,3}){1,2}")
    /** Pages of search results, which stay open so allowed websites can still be found. */
    private val searchPages = mapOf(
        "bing.com" to "/search",
        "duckduckgo.com" to "",
        "qwant.com" to "",
        "ecosia.org" to "/search",
        "search.brave.com" to "/search",
        "startpage.com" to "",
        "search.yahoo.com" to "/search"
    )

    private fun isOutsideAllowList(patterns: CompiledKeywords, url: String): Boolean {
        if (browserPages.any(url::startsWith) || url.contains(' ')) return false
        val hostEnd = url.indexOfAny(charArrayOf('/', '?', '#')).let { if (it < 0) url.length else it }
        val host = url.substring(0, hostEnd)
        // Without a dot it is not a website, such as the browser's new tab page.
        if (!host.contains('.') || isSearchPage(host, url.substring(hostEnd))) return false
        // Allowing a website allows its subdomains, so each parent domain is tried too.
        val labels = host.split('.')
        return (0..labels.size - 2).none { skipped ->
            val parent = labels.drop(skipped).joinToString(".") + url.substring(hostEnd)
            matchesNormalized(patterns, parent, plainWordsMatchAnywhere = false)
        }
    }

    private fun isSearchPage(host: String, rest: String): Boolean {
        val isHome = rest.isEmpty() || rest.startsWith("/?") || rest.startsWith("?")
        if (googleHost.matches(host)) return isHome || rest.startsWith("/search")
        val path = searchPages[host] ?: return false
        // Some keep their results under other paths, so all of theirs stay open.
        return isHome || path.isEmpty() || rest.startsWith(path)
    }

    private fun matchesNormalized(
        patterns: CompiledKeywords,
        url: String,
        plainWordsMatchAnywhere: Boolean
    ): Boolean {
        if (patterns.lists.any { matchesNormalized(it, url, plainWordsMatchAnywhere) }) return true
        if (patterns.regexes.any { it.containsMatchIn(url) }) return true
        if (hasPrefixOf(patterns.prefixes, url)) return true

        val pathStart = url.indexOf('/')
        if (pathStart >= 0 && hasPrefixOf(patterns.paths, url.substring(pathStart))) return true

        if (patterns.words.isEmpty()) return false
        if (plainWordsMatchAnywhere) {
            val decoded = decode(url)
            return patterns.words.any { decoded.contains(it) }
        }
        val domainLabels = url.substringBefore('/').substringBefore('?').substringBefore('#').split('.')
        return patterns.words.any { it in domainLabels }
    }
}
