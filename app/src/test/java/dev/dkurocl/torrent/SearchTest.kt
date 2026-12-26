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

    @Test fun readsQualityFromWholeTokensOnly() {
        assertEquals("4K", resolutionOf("Example [2160p]"))
        assertEquals("Full HD", resolutionOf("Example.1080P.x265"))
        assertEquals("720p", resolutionOf("Example_720p"))
        assertNull(resolutionOf("64Kbit"))
    }

    @Test fun selectsMediaByOriginalFileIndex() {
        val files = listOf(Entry(2, "1.MKV", 123), Entry(4, "subs/movie.ass", 17), Entry(5, "info.txt", 5))
        assertEquals(setOf(2), files.mediaFiles(false))
        assertEquals(setOf(2, 4), files.mediaFiles(true))
    }

    @Test fun readsRuTrackerTopicSizeAndPeerStats() {
        assertEquals("https://rutracker.org/forum/tracker.php?nm=%D2%E5%F1%F2+%26+1", Tracker.RU.website("Тест & 1"))
        val html = """<table><tr><td></td><td></td><td></td>
            <td><a class="tLink" href="viewtopic.php?t=314">Лінукс</a></td><td></td>
            <td class="tor-size" data-ts_text="1048576"></td><td>23</td><td>4</td></tr></table>"""
        val hit = parseRuTracker(html).single()
        assertEquals("https://rutracker.org/forum/viewtopic.php?t=314", hit.link)
        assertEquals("1.0 MiB · 23 seeds · 4 leeches", hit.detail)
        assertEquals(Tracker.RU, detailTracker(hit.link))
        assertThrows(BrowserRequired::class.java) { parseRuTracker("<input type=password>") }
        assertThrows(IllegalArgumentException::class.java) { feedUrl("https://{query}.example.org", "query") }
    }

    @Test fun restrictsEmbeddedNavigationToTheSelectedTracker() {
        listOf("http://1337x.to/", "https://1337x.to.evil.test/", "https://1337x.to@evil.test/",
            "content://1337x.to/1", "file:///abc", "javascript:alert(1)", "https://1337x.to/../login",
            "https://rutracker.org/forum/").forEach { assertFalse(it, Tracker.X.allows(it)) }
        assertEquals(Tracker.X, detailTracker("https://1337x.to/torrent/123/linux/"))
        assertNull(detailTracker("https://1337x.to/search/linux/1/"))
    }

    @Test fun importsVisibleSearchAndAppendsNewResultsOnly() {
        val site = SitePage(Tracker.X, Tracker.X.website("Linux Mint")!!, "Linux Mint")
        val html = """<table><tr><td><a href="/torrent/23/Linux/">Linux</a></td></tr></table>
            <div class="pagination"><a href="/search/Linux%20Mint/2/">2</a></div>"""
        val first = site.importResults(site.url, html)
        assertTrue(first.more && first.hits.single().fromSite)
        assertThrows(IllegalArgumentException::class.java) { site.importResults("https://1337x.to/search/other/1/", html) }
        val second = site.importResults(Tracker.X.website("Linux Mint", 2)!!, html.replace("/23/", "/24/"))
        assertEquals(2, first.append(second).hits.size)
        assertFalse(first.append(second).more)
        val failed = first.append(SourceResults(Tracker.X, emptyList(), "Offline", 2))
        assertEquals(first.hits, failed.hits)
        assertEquals(1, failed.page)
        assertEquals("Offline", failed.error)
        assertEquals(1, first.append(first.copy(page = 2)).hits.size)
    }

    @Test fun acceptsSharedNyaaPagesWithoutRewritingUnrelatedUrls() {
        assertEquals("https://nyaa.si/download/123.torrent", resolveDownload("https://nyaa.si/view/123#comments"))
        assertEquals("https://example.org/view/123", resolveDownload("https://example.org/view/123"))
    }
}
