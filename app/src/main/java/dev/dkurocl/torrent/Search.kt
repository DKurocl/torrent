package dev.dkurocl.torrent

import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONObject
import java.io.ByteArrayInputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.net.URLEncoder

data class Hit(val title: String, val source: String, val link: String, val detail: String = "")
data class SourceResults(val source: String, val hits: List<Hit>, val error: String = "")
const val DEFAULT_FEED = "https://nyaa.si/?page=rss&q={query}"
internal fun feedUrl(template: String, query: String): String {
    require(template.startsWith("https://") && "{query}" in template) { "Use an HTTPS feed URL containing {query}" }
    return template.replace("{query}", URLEncoder.encode(query, "UTF-8"))
}
internal fun parseFeed(data: ByteArray): List<Hit> {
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
                    val details = listOfNotNull(item["size"], item["seeders"]?.let { "$it seeds" })
                    hits += Hit(title, "RSS", link, details.joinToString(" · "))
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
        Hit(doc.optString("title", id), "Internet Archive", "https://archive.org/download/$id/${id}_archive.torrent")
    }
}
suspend fun search(query: String, template: String, publish: (SourceResults) -> Unit) = coroutineScope {
    val sources: List<Pair<String, () -> List<Hit>>> = listOf(
        "Internet Archive" to { archive(query) },
        "RSS" to { parseFeed(getBytes(feedUrl(template, query), 2 * 1024 * 1024)) }
    )
    sources.map { (name, load) ->
        async {
            val result = try {
                SourceResults(name, kotlinx.coroutines.withContext(Dispatchers.IO) { load() })
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { SourceResults(name, emptyList(), e.message ?: "Source unavailable") }
            publish(result)
        }
    }.awaitAll()
}
