package dev.dkurocl.torrent

import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONTokener
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class TrackerDeviceTest {
    @Test fun opensMetadataWithNativeEngine() {
        val data = "d4:infod6:lengthi1e4:name8:demo.mkv12:piece lengthi16384e6:pieces20:12345678901234567890ee"
        val draft = parseMetadata(data.toByteArray())
        assertEquals("demo.mkv", draft.name)
        assertEquals(1L, draft.entries.single().size)
    }

    @Test fun readsRenderedRowsAndMagnetInAndroidWebView() {
        val url = "https://1337x.to/search/Ubuntu/1/"
        val html = """<input type="password" value="private"><table><tr>
            <td><a href="/torrent/42/Ubuntu/">Ubuntu Linux</a></td>
            <td class="coll-2">42</td><td class="coll-3">5</td><td class="coll-4">2.4 GB</td>
            </tr></table>"""
        val rows = render(url, html)
        assertFalse(rows.contains("private"))
        val hit = SitePage(Tracker.X, url, "Ubuntu").importResults(url, rows).hits.single()
        assertEquals(42, hit.seeds)
        val magnet = "magnet:?xt=urn:btih:0123456789012345678901234567890123456789"
        assertEquals(magnet, render(hit.link, """<a href="$magnet">Magnet</a>"""))
    }

    @Test fun readsRuTrackerTopicInWebView() {
        val url = checkNotNull(Tracker.RU.website("Лінукс"))
        val html = """<table><tr><td><a class="tLink" href="viewtopic.php?t=314">Лінукс</a></td>
            <td class="tor-size" data-ts_text="1048576"><input value="private"></td></tr></table>"""
        val rows = render(url, html)
        assertFalse(rows.contains("private"))
        val hit = SitePage(Tracker.RU, url, "Лінукс").importResults(url, rows).hits.single()
        assertEquals("Лінукс", hit.title)
        assertEquals("https://rutracker.org/forum/viewtopic.php?t=314", hit.link)
        assertEquals("1.0 MiB", hit.size)
    }

    @Test fun readsNyaaFeedUsingAndroidXmlParser() {
        val rss = """<rss xmlns:nyaa="https://nyaa.si/xmlns/nyaa"><channel><item>
            <title>Demo 1080p</title><link>https://nyaa.si/download/42.torrent</link>
            <nyaa:seeders>32</nyaa:seeders></item></channel></rss>"""
        val hit = parseFeed(rss.toByteArray(), Tracker.NYAA).single()
        assertEquals(32, hit.seeds)
        assertEquals("Full HD", hit.resolution)
    }

    private fun render(url: String, html: String): String {
        val result = CompletableFuture<String>()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var view: WebView
            scenario.onActivity { activity ->
                view = WebView(activity)
                view.settings.javaScriptEnabled = true
                view.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(webView: WebView, page: String) {
                        webView.evaluateJavascript(READ_PAGE) { value -> result.complete(value) }
                    }
                }
                view.loadDataWithBaseURL(url, html, "text/html", "UTF-8", null)
            }
            try {
                return JSONTokener(result.get(15, TimeUnit.SECONDS)).nextValue() as String
            } finally {
                scenario.onActivity { view.destroy() }
            }
        }
    }
}
