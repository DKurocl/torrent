package dev.dkurocl.torrent

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONTokener
import ua.olex.family.*

data class SitePage(val tracker: Tracker, val url: String, val query: String, val page: Int = 1) {
    init { require(tracker.allows(url)) }
}

internal fun openBrowser(context: Context, url: String, messages: Messages) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: ActivityNotFoundException) { messages.show("No browser installed") }
}

// Read only the public result rows or the magnet on the page the user chose to import.
// No JavaScript interface, cookies or credentials cross into the search client.
internal const val READ_PAGE = """
(() => {
    if (location.pathname.startsWith('/torrent/') || location.pathname === '/forum/viewtopic.php') {
        const magnet = document.querySelector('a.magnet-link[href^="magnet:?"], a[href^="magnet:?"]');
        return magnet ? magnet.getAttribute('href').slice(0, 16384) : '';
    }
    const rows = Array.from(document.querySelectorAll('tr')).filter(row =>
        row.querySelector('a[href^="/torrent/"], a.tLink[href*="viewtopic.php"]'));
    if (!rows.length) return '';
    const table = document.createElement('table');
    rows.slice(0, 75).forEach(row => {
        const copy = row.cloneNode(true);
        copy.querySelectorAll('input,script,form,iframe,style').forEach(node => node.remove());
        table.appendChild(copy);
    });
    const pages = document.querySelector('.pagination');
    return (table.outerHTML + (pages ? pages.outerHTML : '')).slice(0, 1048576);
})()
"""

@Composable internal fun TrackerPage(site: SitePage, vm: TorrentModel, messages: Messages) {
    val context = LocalContext.current
    var browser by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    var previous by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf(site.url) }
    var available by remember { mutableStateOf(WebView.getCurrentWebViewPackage() != null) }

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (previous) HeaderAction(Glyph.ARROW_BACK, "Previous page", { browser?.goBack() })
        Text(site.tracker.host, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        HeaderAction(Glyph.REFRESH, "Reload", { browser?.reload() })
        HeaderAction(Glyph.OPEN_IN_NEW, "Open in browser", { openBrowser(context, current, messages) })
    }
    if (!available) {
        EmptyState(Glyph.LANGUAGE, "Open in your browser", "Share a magnet link back to Torrent.",
            action = "Open browser", onAction = { openBrowser(context, current, messages) })
        return
    }
    Column(Modifier.fillMaxSize()) {
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.setSupportMultipleWindows(true)
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    settings.domStorageEnabled = true
                    settings.javaScriptEnabled = true
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val url = request.url.toString()
                            if (url.startsWith("magnet:?")) {
                                if (request.isForMainFrame && request.hasGesture() && site.tracker.allows(view.url.orEmpty()) && vm.site == site) {
                                    vm.useSiteContent(site, view.url.orEmpty(), url)
                                }
                                return true
                            }
                            return if (request.isForMainFrame) !site.tracker.allows(url) else request.url.scheme != "https"
                        }

                        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                            if (!site.tracker.allows(url)) {
                                view.stopLoading()
                                available = false
                                return
                            }
                            current = url
                            loading = true
                        }

                        override fun onPageFinished(view: WebView, url: String) {
                            if (url != view.url || !site.tracker.allows(url)) return
                            current = url
                            previous = view.canGoBack()
                            loading = false
                        }

                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                            if (request.isForMainFrame) {
                                loading = false
                                messages.show(error.description.toString())
                            }
                        }
                    }
                    browser = this
                    loadUrl(site.url)
                }
            },
            onRelease = { view ->
                browser = null
                view.stopLoading()
                view.webViewClient = WebViewClient()
                view.destroy()
            }
        )
        FamilyButton(if (detailTracker(current) == null) "Import results" else "Show files", {
            val view = browser ?: return@FamilyButton
            val url = view.url ?: return@FamilyButton
            if (!site.tracker.allows(url)) return@FamilyButton
            view.evaluateJavascript(READ_PAGE) { value ->
                if (vm.site == site && view === browser && url == view.url) {
                    val content = value?.let { JSONTokener(it).nextValue() as? String }.orEmpty()
                    vm.useSiteContent(site, url, content)
                }
            }
        }, Modifier.fillMaxWidth().padding(top = 8.dp), ButtonKind.PRIMARY, Glyph.DOWNLOAD,
            enabled = !loading, busy = vm.importing)
    }
}
