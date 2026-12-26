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
    X("1337x"), NYAA("Nyaa"), UA("UAtracker"), ARCHIVE("Internet Archive"), CUSTOM("RSS");

    fun website(query: String, uaTemplate: String = ""): String? {
        val term = URLEncoder.encode(query, "UTF-8")
        return when (this) {
            X -> "https://1337x.to/search/${term.replace("+", "%20")}/1/"
            NYAA -> "https://nyaa.si/?q=$term"
            UA -> uaTemplate.takeIf { it.isNotBlank() }?.let { feedUrl(it, query) }
            ARCHIVE -> "https://archive.org/search?query=$term"
            CUSTOM -> null
        }
    }
}

data class Hit(
    val title: String, val source: Tracker, val link: String, val size: String? = null,
    val seeds: Int? = null, val peers: Int? = null, val page: String? = null,
) {
    val detail = listOfNotNull(size, seeds?.let { "$it seeds" }, peers?.let { "$it leeches" }).joinToString(" · ")
    val bytes = size?.let(::sizeInBytes)
}

data class SourceResults(val source: Tracker, val hits: List<Hit>, val error: String = "")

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

internal fun parseUaTracker(data: ByteArray, url: String): List<Hit> {
    val html = data.decodeToString()
    val doc = Jsoup.parse(html, url)
    if (doc.selectFirst("rss, rdf|RDF") != null) return parseFeed(data, Tracker.UA)
    val hits = doc.select("a[href]").asSequence().mapNotNull { anchor ->
        val href = anchor.attr("href")
        val link = when {
            href.startsWith("magnet:?xt=urn:btih:", true) -> href
            href.substringBefore('?').endsWith(".torrent", true) ->
                anchor.absUrl("href").takeIf { it.startsWith("https://") } ?: return@mapNotNull null
            else -> return@mapNotNull null
        }
        val title = anchor.closest("tr, article, li")?.selectFirst("h2, h3, a.title, a.topictitle, [itemprop=name]")?.text()
            ?: anchor.attr("title").ifBlank { anchor.text() }
        Hit(title.ifBlank { "Torrent" }, Tracker.UA, link, page = url)
    }.distinctBy { it.link }.take(75).toList()
    check(hits.isNotEmpty()) { "No direct links found. Try the website." }
    return hits
}

internal fun parse1337x(html: String): List<Hit> {
    val doc = Jsoup.parse(html)
    val hits = doc.select("tr").mapNotNull { row ->
        val anchor = row.selectFirst("td a[href^=/torrent/]") ?: return@mapNotNull null
        val path = anchor.attr("href")
        if (!path.matches(detailPath) || anchor.text().isBlank()) return@mapNotNull null
        val page = "https://1337x.to$path"
        fun count(column: String) = row.selectFirst(column)?.text()?.replace(",", "")?.toIntOrNull()
        Hit(anchor.text(), Tracker.X, page, row.selectFirst("td.coll-4")?.ownText(),
            count("td.coll-2"), count("td.coll-3"), page)
    }
    check(hits.isNotEmpty() || doc.text().contains("No results", ignoreCase = true)) {
        "Could not read the results. Try the website."
    }
    return hits.distinctBy { it.link }.take(75)
}

internal fun magnetFromPage(html: String): String =
    Jsoup.parse(html).select("a[href^=magnet:?]").asSequence().map { it.attr("href") }
        .firstOrNull { it.contains("xt=urn:btih:", ignoreCase = true) }
        ?: error("No magnet found. Open this result on the website.")

internal fun resolveDownload(source: String): String =
    when {
        source.startsWith("https://1337x.to/torrent/") -> magnetFromPage(getBytes(source, SEARCH_LIMIT).decodeToString())
        nyaaPage.matches(source) -> nyaaPage.replace(source, "https://nyaa.si/download/$1.torrent")
        else -> source
    }

internal suspend fun search(tracker: Tracker, query: String, feed: String, uaTemplate: String): SourceResults {
    return try {
        val hits = runInterruptible(Dispatchers.IO) {
            when (tracker) {
                Tracker.UA -> {
                    val url = checkNotNull(tracker.website(query, uaTemplate))
                    parseUaTracker(getBytes(url, SEARCH_LIMIT), url)
                }
                Tracker.ARCHIVE -> archive(query)
                Tracker.X -> parse1337x(getBytes(checkNotNull(tracker.website(query)), SEARCH_LIMIT).decodeToString())
                Tracker.NYAA, Tracker.CUSTOM -> {
                    val template = if (tracker == Tracker.NYAA) DEFAULT_FEED else feed
                    parseFeed(getBytes(feedUrl(template, query), SEARCH_LIMIT), tracker)
                }
            }
        }
        SourceResults(tracker, hits)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val message = when (e) {
            is java.net.SocketTimeoutException -> "Connection timed out"
            is java.net.UnknownHostException -> "Cannot reach the site"
            is org.xml.sax.SAXException -> "Could not read this feed"
            else -> e.message ?: "Source unavailable"
        }
        SourceResults(tracker, emptyList(), message)
    }
}
