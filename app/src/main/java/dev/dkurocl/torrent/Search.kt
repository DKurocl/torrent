package dev.dkurocl.torrent

import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.jsoup.Jsoup
import org.json.JSONObject
import java.io.ByteArrayInputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.net.URLEncoder

enum class Tracker(val label: String) {
    X("1337x"), NYAA("Nyaa"), RU("RuTracker"), ARCHIVE("Internet Archive"), CUSTOM("RSS");

    val interactive get() = this == X || this == RU

    fun website(query: String, page: Int = 1): String? {
        require(page > 0)
        val term = URLEncoder.encode(query, "UTF-8")
        return when (this) {
            X -> "https://1337x.to/search/${term.replace("+", "%20")}/$page/"
            NYAA -> "https://nyaa.si/?q=$term"
            RU -> "https://rutracker.org/forum/tracker.php?nm=" + URLEncoder.encode(query, "windows-1251")
            ARCHIVE -> "https://archive.org/search?query=$term"
            CUSTOM -> null
        }
    }
}

data class Hit(
    val title: String, val source: Tracker, val link: String, val size: String? = null,
    val seeds: Int? = null, val peers: Int? = null, val page: String? = null, val fromSite: Boolean = false,
) {
    val detail = listOfNotNull(size, seeds?.let { "$it seeds" }, peers?.let { "$it leeches" }).joinToString(" · ")
    val bytes = size?.let(::sizeInBytes)
    val resolution = resolutionOf(title)
}

data class SourceResults(
    val source: Tracker, val hits: List<Hit>, val error: String = "",
    val page: Int = 1, val more: Boolean = false, val needsBrowser: Boolean = false,
) {
    fun append(next: SourceResults): SourceResults {
        require(source == next.source && next.page == page + 1)
        if (next.error.isNotEmpty()) return copy(error = next.error, needsBrowser = next.needsBrowser)
        val merged = (hits + next.hits).distinctBy { it.link }
        return next.copy(hits = merged, more = next.more && merged.size > hits.size)
    }
}

private val videoQuality = Regex("""(?<![a-z0-9])(2160p|4k|1080[pi]|720p|480p)(?![a-z0-9])""", RegexOption.IGNORE_CASE)
internal fun resolutionOf(title: String): String? = when (val match = videoQuality.find(title)?.value?.lowercase()) {
    "4k", "2160p" -> "4K"
    "1080p", "1080i" -> "Full HD"
    else -> match
}

enum class Sort(val label: String) { DEFAULT("Relevance"), SEEDS("Seeds"), SMALL("Smallest"), LARGE("Largest") }

private val sizePattern = Regex("""([0-9]+(?:[.,][0-9]+)?)\s*([KMGT]?)I?B?""", RegexOption.IGNORE_CASE)
internal fun sizeInBytes(label: String): Long? {
    val match = sizePattern.matchEntire(label.trim()) ?: return null
    val unit = listOf("", "K", "M", "G", "T").indexOf(match.groupValues[2].uppercase())
    return (match.groupValues[1].replace(',', '.').toDouble() * (1L shl (10 * unit))).toLong()
}

internal fun List<Hit>.ranked(sort: Sort, seededOnly: Boolean): List<Hit> {
    val visible = if (seededOnly) filter { (it.seeds ?: 0) > 0 } else this
    return when (sort) {
        Sort.DEFAULT -> visible
        Sort.SEEDS -> visible.sortedByDescending { it.seeds }
        Sort.SMALL -> visible.sortedBy { it.bytes ?: Long.MAX_VALUE }
        Sort.LARGE -> visible.sortedByDescending { it.bytes }
    }
}

const val DEFAULT_FEED = "https://nyaa.si/?page=rss&q={query}"
internal fun feedUrl(template: String, query: String): String {
    require(template.startsWith("https://") && "{query}" in template) { "Use an HTTPS search URL containing {query}" }
    val url = template.replace("{query}", URLEncoder.encode(query, "UTF-8"))
    val parsed = java.net.URI(url)
    require(!parsed.host.isNullOrBlank() && parsed.userInfo == null &&
        "{query}" !in template.removePrefix("https://").substringBefore("/").substringBefore("?") && "{query}" !in template.substringAfter("#", "")) {
        "Place {query} in the URL path or query string"
    }
    return url
}
internal fun parseFeed(data: ByteArray, source: Tracker = Tracker.CUSTOM): List<Hit> {
    val hits = mutableListOf<Hit>()
    val parser = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().xmlReader
    parser.setFeature("http://xml.org/sax/features/external-general-entities", false)
    parser.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
    parser.entityResolver = org.xml.sax.EntityResolver { _, _ -> InputSource("".reader()) }
    val body = StringBuilder()
    val item = mutableMapOf<String,String>()
    var inItem = false
    var rss = false
    var itemsSeen = 0
    parser.contentHandler = object : DefaultHandler() {
        override fun startElement(uri: String, local: String, q: String, attr: Attributes) {
            body.setLength(0)
            when (local.lowercase()) {
                "rss", "rdf" -> rss = true
                "item" -> { item.clear(); inItem = true; itemsSeen++ }
                "enclosure" -> if (inItem) attr.getValue("url")?.let { item["enclosure"] = it }
                "attr" -> if (inItem) attr.getValue("name")?.let { k -> attr.getValue("value")?.let { item[k.lowercase()] = it } }
            }
        }
        override fun characters(ch: CharArray, start: Int, length: Int) { body.append(ch, start, length) }
        override fun endElement(uri: String, local: String, q: String) {
            if (!inItem) return
            val key = local.lowercase()
            val value = body.toString().trim()
            if (value.isNotEmpty()) item[key] = value
            if (key == "item") {
                val link = listOfNotNull(item["magneturi"], item["magneturl"], item["enclosure"], item["link"])
                    .firstOrNull { it.startsWith("magnet:?") || it.startsWith("https://") }
                val title = item["title"]
                if (!title.isNullOrBlank() && link != null && hits.size < 75) {
                    val size = item["size"]?.let { it.toLongOrNull()?.let(::amount) ?: it }
                    val page = item["guid"]?.takeIf { source == Tracker.NYAA && it.startsWith("https://nyaa.si/view/") }
                    hits += Hit(title, source, link, size, item["seeders"]?.toIntOrNull(),
                        item["leechers"]?.toIntOrNull(), page)
                }
                inItem = false
            }
        }
    }
    parser.parse(InputSource(ByteArrayInputStream(data)))
    require(rss) { "Source returned an unsupported feed" }
    check(itemsSeen == 0 || hits.isNotEmpty()) { "The feed no longer provides usable download links" }
    return hits.distinctBy { it.link }
}
private fun archive(query: String): List<Hit> {
    val url = Uri.parse("https://archive.org/advancedsearch.php").buildUpon()
        .appendQueryParameter("q", "(${query}) AND format:\"Archive BitTorrent\"")
        .appendQueryParameter("fl[]", "identifier").appendQueryParameter("fl[]", "title")
        .appendQueryParameter("rows","30").appendQueryParameter("output","json").build()
    val docs = JSONObject(String(getBytes(url.toString(), 1024 * 1024), Charsets.UTF_8))
        .getJSONObject("response").getJSONArray("docs")
    return List(docs.length()) {
        val doc = docs.getJSONObject(it)
        val id = Uri.encode(doc.getString("identifier"))
        Hit(doc.optString("title", id), Tracker.ARCHIVE, "https://archive.org/download/$id/${id}_archive.torrent",
            page = "https://archive.org/details/$id")
    }
}

private const val SEARCH_LIMIT = 2 * 1024 * 1024

private val detailPath = Regex("/torrent/[0-9]+/.*")
private val nyaaPage = Regex("https://nyaa[.]si/view/([0-9]+)/?(?:[?#].*)?")

private val ruTopic = Regex("""(?:https://rutracker[.]org/forum/|/forum/|[.]/)?viewtopic[.]php[?]t=([0-9]+)(?:[&#].*)?""")

internal fun parseRuTracker(html: String): List<Hit> {
    val doc = Jsoup.parse(html)
    val hits = doc.select("tr").mapNotNull { row ->
        val link = row.selectFirst("a.tLink[href*=viewtopic.php]") ?: return@mapNotNull null
        val id = ruTopic.matchEntire(link.attr("href"))?.groupValues?.get(1) ?: return@mapNotNull null
        val url = "https://rutracker.org/forum/viewtopic.php?t=$id"
        val size = row.selectFirst("td.tor-size")?.attr("data-ts_text")?.toLongOrNull()
        fun count(column: Int) = row.selectFirst("td:nth-child($column)")?.text()?.filter(Char::isDigit)?.toIntOrNull()
        Hit(link.text(), Tracker.RU, url, size?.let(::amount), count(7), count(8), url)
    }
    if (hits.isEmpty() && doc.selectFirst("input[type=password]") != null) throw BrowserRequired("Sign in on RuTracker to search")
    check(hits.isNotEmpty() || doc.text().contains("не найден", ignoreCase = true)) {
        "Open RuTracker to see the results"
    }
    return hits.distinctBy { it.link }.take(75)
}

internal val Tracker.host get() = when (this) {
    Tracker.X -> "1337x.to"
    Tracker.RU -> "rutracker.org"
    else -> error("No built-in browser for $label")
}

internal fun Tracker.allows(url: String): Boolean {
    if (!interactive || !url.startsWith("https://$host/") || '\\' in url) return false
    return try {
        val uri = java.net.URI(url)
        uri.rawAuthority == host && uri.path.split('/').none { it == "." || it == ".." }
    } catch (_: java.net.URISyntaxException) { false }
}

internal fun detailTracker(url: String): Tracker? = when {
    Tracker.X.allows(url) && detailPath.matches(url.removePrefix("https://1337x.to")) -> Tracker.X
    Tracker.RU.allows(url) && ruTopic.matches(url) -> Tracker.RU
    else -> null
}

internal fun SitePage.importResults(displayedUrl: String, html: String): SourceResults {
    require(tracker.allows(displayedUrl) && html.length <= 1_048_576)
    val parsed = when (tracker) {
        Tracker.X -> {
            val path = java.net.URI(displayedUrl).rawPath
            val term = path.removePrefix("/search/").trimEnd('/').substringBeforeLast('/')
            require(path.startsWith("/search/") && java.net.URLDecoder.decode(term, "UTF-8") == query) {
                "Return to the original search before importing."
            }
            val number = path.trimEnd('/').substringAfterLast('/').toIntOrNull()
            require(number != null && number > 0)
            parse1337xPage(html, number)
        }
        Tracker.RU -> {
            require(java.net.URI(displayedUrl).path == "/forum/tracker.php") { "Open RuTracker search results first." }
            SourceResults(tracker, parseRuTracker(html))
        }
        else -> error("Unsupported site")
    }
    return parsed.copy(hits = parsed.hits.map { it.copy(fromSite = true) })
}

internal fun parse1337x(html: String): List<Hit> = parse1337xPage(html, 1).hits

internal fun parse1337xPage(html: String, pageNumber: Int): SourceResults {
    val doc = Jsoup.parse(html)
    val hits = doc.select("tr").mapNotNull { row ->
        val anchor = row.selectFirst("td a[href^=/torrent/]") ?: return@mapNotNull null
        val path = anchor.attr("href")
        if (!path.matches(detailPath) || !Tracker.X.allows("https://1337x.to$path") || anchor.text().isBlank()) return@mapNotNull null
        val page = "https://1337x.to$path"
        fun count(column: String) = row.selectFirst(column)?.text()?.replace(",", "")?.toIntOrNull()
        Hit(anchor.text(), Tracker.X, page, row.selectFirst("td.coll-4")?.ownText(),
            count("td.coll-2"), count("td.coll-3"), page)
    }
    check(hits.isNotEmpty() || doc.text().contains("No results", ignoreCase = true)) {
        "Could not read the results. Try the website."
    }
    val more = doc.select(".pagination a[href]").any {
        it.attr("href").substringBefore('?').trimEnd('/').substringAfterLast('/').toIntOrNull() == pageNumber + 1
    }
    return SourceResults(Tracker.X, hits.distinctBy { it.link }.take(75), page = pageNumber, more = more)
}

internal fun magnetFromPage(html: String): String {
    val doc = Jsoup.parse(html)
    val magnet = doc.select("a[href^=magnet:?]").asSequence().map { it.attr("href") }
        .firstOrNull { it.contains("xt=urn:btih:", ignoreCase = true) }
    if (magnet != null) return magnet
    if (doc.selectFirst("input[type=password]") != null) throw BrowserRequired("Sign in on the tracker")
    error("No magnet found. Open this result on the website.")
}

internal fun resolveDownload(source: String): String =
    when {
        detailTracker(source) != null -> {
            magnetFromPage(getBytes(source, SEARCH_LIMIT).decodeToString())
        }
        nyaaPage.matches(source) -> nyaaPage.replace(source, "https://nyaa.si/download/$1.torrent")
        else -> source
    }

internal suspend fun search(tracker: Tracker, query: String, feed: String, page: Int = 1): SourceResults {
    return try {
        runInterruptible(Dispatchers.IO) {
            when (tracker) {
                Tracker.X -> {
                    val url = checkNotNull(tracker.website(query, page))
                    parse1337xPage(getBytes(url, SEARCH_LIMIT).decodeToString(), page)
                }
                Tracker.RU -> {
                    val url = checkNotNull(tracker.website(query))
                    SourceResults(tracker, parseRuTracker(String(getBytes(url, SEARCH_LIMIT), charset("windows-1251"))))
                }
                Tracker.ARCHIVE -> SourceResults(tracker, archive(query))
                Tracker.NYAA, Tracker.CUSTOM -> {
                    val template = if (tracker == Tracker.NYAA) DEFAULT_FEED else feed
                    SourceResults(tracker, parseFeed(getBytes(feedUrl(template, query), SEARCH_LIMIT), tracker))
                }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val message = when (e) {
            is java.net.SocketTimeoutException -> "Connection timed out"
            is java.net.UnknownHostException -> "Cannot reach the site"
            is org.xml.sax.SAXException -> "Could not read this feed"
            else -> e.message ?: "Source unavailable"
        }
        SourceResults(tracker, emptyList(), message, page, needsBrowser = tracker.interactive && e is BrowserRequired)
    }
}
