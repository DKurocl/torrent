package dev.dkurocl.torrent

import org.junit.Assert.*
import org.junit.Test

class SearchTest {
    @Test fun escapesPathAndQuerySeparately() {
        assertEquals("https://1337x.to/search/A%2FB%20%26%20C%2B/1/", Tracker.X.website("A/B & C+"))
        assertEquals("https://nyaa.si/?q=%D0%AF+%26+B", Tracker.NYAA.website("Я & B"))
        assertThrows(IllegalArgumentException::class.java) { feedUrl("https:///search?q={query}", "hello") }
    }

    @Test fun extracts1337xDetailsAndMagnetWithoutOpeningAds() {
        val row = """<tr><td class="coll-1"><a href="/sub/1/">Apps</a>
            <a href="/torrent/42/linux/">Linux &amp; tools</a></td>
            <td class="coll-2 seeds">1,234</td><td class="coll-3">6</td>
            <td class="coll-4 size">1.5 GB <span>1,234</span></td></tr>"""
        val hit = parse1337x("<table>$row$row</table>").single()
        assertEquals("Linux & tools", hit.title)
        assertEquals("1.5 GB · 1234 seeds · 6 leeches", hit.detail)
        assertEquals("https://1337x.to/torrent/42/linux/", hit.link)
        assertEquals("magnet:?xt=urn:btih:ABC&dn=Linux",
            magnetFromPage("""<a href="magnet:?xt=urn:btih:ABC&amp;dn=Linux">Download</a>"""))
        assertThrows(IllegalStateException::class.java) { magnetFromPage("""<a href="https://example.org">Ad</a>""") }
    }

    @Test fun distinguishesNoMatchesFromUnavailableSource() {
        assertTrue(parse1337x("<h1>No results were returned.</h1>").isEmpty())
        assertThrows(IllegalStateException::class.java) { parse1337x("<title>Check your browser</title>") }
    }

    @Test fun readsNyaaAndRanksMissingStatsLast() {
        val feed = """<rss xmlns:n="urn:nyaa"><channel><item><title>Linux</title>
            <link>https://nyaa.si/download/1.torrent</link><guid>https://nyaa.si/view/1</guid>
            <n:seeders>5</n:seeders><n:leechers>2</n:leechers><n:size>1.2 GiB</n:size></item></channel></rss>"""
        val hit = parseFeed(feed.toByteArray(), Tracker.NYAA).single()
        assertEquals("https://nyaa.si/view/1", hit.page)
        val small = Hit("Small", Tracker.X, "2", "900 MiB", 0)
        val unknown = Hit("Unknown", Tracker.ARCHIVE, "3")
        val list = listOf(unknown, small, hit)
        assertEquals(listOf(hit), list.ranked(Sort.DEFAULT, true))
        assertEquals(listOf(small, hit, unknown), list.ranked(Sort.SMALL, false))
        assertEquals(listOf(hit, small, unknown), list.ranked(Sort.LARGE, false))
        assertEquals(listOf(hit, small, unknown), list.ranked(Sort.SEEDS, false))
    }

    @Test fun selectsMediaByOriginalFileIndex() {
        val files = listOf(Entry(2, "1.MKV", 123), Entry(4, "subs/movie.ass", 17), Entry(5, "info.txt", 5))
        assertEquals(setOf(2), files.mediaFiles(false))
        assertEquals(setOf(2, 4), files.mediaFiles(true))
    }

    @Test fun supportsConfiguredSearchWithRelativeTorrentsMagnetsAndRss() {
        val url = "https://example.org/search?q=Linux"
        assertEquals(url, Tracker.UA.website("Linux", "https://example.org/search?q={query}"))
        assertNull(Tracker.UA.website("Linux"))
        val page = """<article><h2>Linux Live</h2><a href="/1.torrent">Download</a></article>
            <a href="magnet:?xt=urn:btih:ABC">Magnet</a><a href="http://example.org/3.torrent">Other</a>"""
        val results = parseUaTracker(page.toByteArray(), url)
        assertEquals(listOf("https://example.org/1.torrent", "magnet:?xt=urn:btih:ABC"), results.map { it.link })
        assertEquals("Linux Live", results.first().title)
        val rss = """<rss><channel><item><title>Linux</title><link>https://example.org/1.torrent</link></item></channel></rss>"""
        assertEquals(Tracker.UA, parseUaTracker(rss.toByteArray(), url).single().source)
        assertThrows(IllegalArgumentException::class.java) { feedUrl("https://{query}.example.org", "query") }
        assertThrows(IllegalStateException::class.java) { parseUaTracker("<html/>".toByteArray(), url) }
    }

    @Test fun acceptsSharedNyaaPagesWithoutRewritingUnrelatedUrls() {
        assertEquals("https://nyaa.si/download/123.torrent", resolveDownload("https://nyaa.si/view/123#comments"))
        assertEquals("https://example.org/view/123", resolveDownload("https://example.org/view/123"))
    }
}
