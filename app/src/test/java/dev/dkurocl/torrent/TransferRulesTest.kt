package dev.dkurocl.torrent

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

class TransferRulesTest {
    @Test fun filtersFilesWithoutChangingTheirIndices() {
        val entries = listOf(Entry(3, "S01/intro.mkv", 1), Entry(7, "S02/01.MKV", 2), Entry(9, "S02/01.ass", 3))
        assertEquals(listOf(7, 9), entries.matching(" s02 ").map { it.index })
        assertEquals(listOf(3, 7), entries.matching(".mkv").map { it.index })
        assertTrue(entries.matching("missing").isEmpty())
        assertSame(entries, entries.matching(""))
    }

    @Test fun keepsSeasonHierarchyAndUnicode() {
        assertEquals(listOf("Серіал", "Season 01", "01.srt"), safeParts("Серіал/Season 01/01.srt"))
    }
    @Test fun rejectsPathsOutsideStaging() {
        listOf("../episode", "/outside", "ok/../outside", "dir\\name", "a//b").forEach {
            assertThrows(IllegalArgumentException::class.java) { safeParts(it) }
        }
    }
    @Test fun existingEpisodeNeverGetsReplaced() {
        val existing = setOf("01.mkv", "01 (2).mkv")
        assertEquals("01 (3).mkv", availableName("01.mkv", existing::contains))
        assertEquals("01.srt", availableName("01.srt", existing::contains))
    }
    @Test fun handlesHiddenAndExtensionlessCollisions() {
        assertEquals(".meta (2)", availableName(".meta") { it == ".meta" })
        assertEquals("README (2)", availableName("README") { it == "README" })
    }
    @Test fun boundsProgressWithEmptyAndLargeFiles() {
        assertEquals(0, percent(1, 0))
        assertEquals(50, percent(Long.MAX_VALUE / 2, Long.MAX_VALUE))
        assertEquals(100, percent(2048, 1024))
    }
    @Test fun limitsNetworkResponses() {
        assertEquals(8, ByteArrayInputStream(ByteArray(8)).readLimited(8).size)
        assertThrows(IllegalArgumentException::class.java) { ByteArrayInputStream(ByteArray(9)).readLimited(8) }
    }
    @Test fun encodesFeedQueryAndRejectsMissingPlaceholder() {
        assertEquals("https://feed.test/?q=A%26B+S01", feedUrl("https://feed.test/?q={query}", "A&B S01"))
        assertThrows(IllegalArgumentException::class.java) { feedUrl("https://feed.test/", "a") }
    }
    @Test fun readsNamespacedFeedAndPrefersDownload() {
        val feed = """<rss xmlns:x="urn:source"><channel><item><title>Episode 1</title>
            <link>https://example.org/details</link><enclosure url="https://example.org/1.torrent"/>
            <x:seeders>7</x:seeders><x:size>300 MiB</x:size></item></channel></rss>"""
        val hit = parseFeed(feed.toByteArray()).single()
        assertEquals("https://example.org/1.torrent", hit.link)
        assertEquals("300 MiB · 7 seeds", hit.detail)
    }
    @Test fun detectsMarkupChanges() {
        assertThrows(IllegalArgumentException::class.java) { parseFeed("<html/>".toByteArray()) }
    }
    @Test fun acceptsTorznabMagnetAndDeduplicatesRows() {
        val item = """<item><title>Episode</title><t:attr name="magneturl" value="magnet:?xt=urn:btih:ABC"/></item>"""
        val result = parseFeed("""<rss xmlns:t="urn:torznab"><channel>$item$item</channel></rss>""".toByteArray())
        assertEquals("magnet:?xt=urn:btih:ABC", result.single().link)
    }
}
