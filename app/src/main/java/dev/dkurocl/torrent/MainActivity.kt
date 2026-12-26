package dev.dkurocl.torrent

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
    private val model by viewModels<TorrentModel>()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) receive(intent)
        if (model.store.tasks.value.any { it.phase.active }) TransferService.wake(this)
        setContent { TorrentApp(model) }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); receive(intent) }
    private fun receive(intent: Intent) {
        val source = when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString
            Intent.ACTION_SEND -> intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)?.toString()
                ?: intent.getStringExtra(Intent.EXTRA_TEXT)?.let { Regex("""(?:magnet:\?|https://)\S+""").find(it)?.value }
            else -> null
        }
        if (source != null) {
            model.inspect(source)
        } else if (intent.action == Intent.ACTION_SEND) {
            intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.let { model.prepareSearch(it.toString()) }
        }
    }
}
class TorrentModel(app: Application) : AndroidViewModel(app) {
    val store = Store.get(app)
    var screen by mutableStateOf("Transfers")
    var adding by mutableStateOf(false)
    var inspecting by mutableStateOf(false)
    var draft by mutableStateOf<Draft?>(null)
    var selected by mutableStateOf(emptySet<Int>())
    var category by mutableStateOf(Category.Series)
    var submitting by mutableStateOf(false)
    var source by mutableStateOf("")
    var message by mutableStateOf("")
    var folders by mutableStateOf(Category.entries.associateWith { store.prefs.getString(it.name, "") ?: "" })
    var site by mutableStateOf<SitePage?>(null)
        private set
    var importing by mutableStateOf(false)
        private set
    private var importJob: Job? = null
    var useSite by mutableStateOf(store.prefs.getBoolean("useSite", false))
        private set
    var feed by mutableStateOf(store.prefs.getString("feed", DEFAULT_FEED) ?: DEFAULT_FEED)
    var history by mutableStateOf(org.json.JSONArray(store.prefs.getString("recent", "[]")).let { rows ->
        List(rows.length()) { rows.getString(it) }
    })
    var savedQueries by mutableStateOf(store.prefs.getStringSet("savedQueries", emptySet()).orEmpty().toSet())
        private set
    fun pinQuery(term: String) {
        val title = term.trim()
        if (title.isBlank() || title.startsWith("magnet:", true) || title.contains("://")) return
        savedQueries = if (title in savedQueries) savedQueries - title else savedQueries + title
        store.prefs.edit().putStringSet("savedQueries", savedQueries).apply()
    }

    var query by mutableStateOf("")
    var searched by mutableStateOf("")
    var tracker by mutableStateOf(when (val name = store.prefs.getString("tracker", null)) {
        "ALL" -> null
        else -> trackers.find { it.name == name } ?: Tracker.X
    })
        private set
    var sort by mutableStateOf(Sort.DEFAULT)
    var seededOnly by mutableStateOf(false)
    var resolution by mutableStateOf<String?>(null)
    var rememberHistory by mutableStateOf(store.prefs.getBoolean("rememberHistory", true))
    val trackers get() = Tracker.entries.filter {
        when (it) {
            Tracker.CUSTOM -> feed != DEFAULT_FEED
            else -> true
        }
    }
    var pending by mutableStateOf(emptySet<Tracker>())
    val results = mutableStateMapOf<Tracker, SourceResults>()
    private var previewJob: Job? = null
    @OptIn(ExperimentalCoroutinesApi::class)
    private val previewDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val searches = mutableMapOf<Tracker, Job>()
    fun preferSite(enabled: Boolean) {
        useSite = enabled
        store.prefs.edit().putBoolean("useSite", enabled).apply()
    }

    fun openSite(provider: Tracker, page: Int = 1, url: String? = null) {
        val target = url ?: provider.website(searched, page)
        if (target == null || !provider.allows(target)) {
            message = "Check the search term or tracker link"
            return
        }
        closeSite()
        site = SitePage(provider, target, searched, page)
    }

    fun closeSite() {
        importJob?.cancel()
        importing = false
        site = null
    }

    fun useSiteContent(current: SitePage, url: String, content: String) {
        if (site != current || importing || !current.tracker.allows(url)) return
        if (content.startsWith("magnet:?")) {
            if (content.length > 16384 || !content.contains("xt=urn:btih:", true)) {
                message = "No usable magnet found"
                return
            }
            inspect(content)
            return
        }
        if (content.isBlank() || current.query.isEmpty() || detailTracker(url) != null) {
            message = "Finish verification or sign in, then open results or tap a magnet."
            return
        }
        importing = true
        importJob = viewModelScope.launch {
            try {
                val group = withContext(Dispatchers.Default) { current.importResults(url, content) }
                if (current != site || current.query != searched) return@launch
                val provider = current.tracker
                searches.remove(provider)?.cancel()
                pending = pending - provider
                val old = results[provider]
                results[provider] = if (old != null && group.page == old.page + 1) old.append(group) else group
                site = null
                if (adding) closeAdd()
                screen = "Search"
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "Could not read the results" }
            finally { if (isActive) importing = false }
        }
    }

    fun inspectHit(hit: Hit) {
        if (hit.fromSite && detailTracker(hit.link) == hit.source) openSite(hit.source, url = hit.link)
        else inspect(hit.link)
    }

    fun closeAdd() {
        if (submitting) return
        previewJob?.cancel()
        adding = false; inspecting = false; draft = null; source = ""
    }
    fun inspect(value: String) {
        if (submitting) return
        closeSite()
        previewJob?.cancel()
        source = value.trim(); adding = true; inspecting = true; draft = null
        val input = source
        previewJob = viewModelScope.launch {
            try {
                val provider = detailTracker(input)
                if (provider != null && useSite) {
                    adding = false
                    openSite(provider, url = input)
                    return@launch
                }
                val loaded = runInterruptible(previewDispatcher) { preview(store.context, resolveDownload(input)) }
                selected = loaded.entries.map { it.index }.toSet()
                draft = loaded
            } catch (e: CancellationException) { throw e }
            catch (e: BrowserRequired) {
                val provider = detailTracker(input)
                if (provider != null) {
                    adding = false
                    openSite(provider, url = input)
                } else message = e.message.orEmpty()
            }
            catch (e: Exception) { message = e.message ?: "Could not read metadata" }
            finally { if (isActive) inspecting = false }
        }
    }
    fun setFolder(group: Category, uri: Uri, repair: String?) {
        try {
            store.context.contentResolver.takePersistableUriPermission(uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            store.prefs.edit().putString(group.name, uri.toString()).apply()
            folders = folders + (group to uri.toString())
            if (repair != null) store.change(repair) { job ->
                if (job.phase != Phase.Failed) job else job.copy(folder = uri.toString(), files =
                    if (job.folder == uri.toString()) job.files else job.files.map { it.copy(uri = "", copied = false) })
            }
        } catch (e: Exception) { message = e.message ?: "Could not access folder" }
    }
    fun enqueue() {
        val current = draft ?: return
        if (submitting) return
        val files = current.entries.filter { it.index in selected }
        val group = category
        val folder = folders[group].orEmpty()
        submitting = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { store.add(current, files, group, folder) }
                TransferService.wake(store.context)
                submitting = false; closeAdd(); screen = "Transfers"
            } catch (e: Exception) { message = e.message ?: "Could not start download" }
            finally { submitting = false }
        }
    }
    fun pauseQueue(pause: Boolean) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { store.pauseQueue(pause) }
                if (!pause && store.tasks.value.any { it.phase.active }) TransferService.wake(store.context)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "Could not update the queue" }
        }
    }

    fun toggle(task: Task) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                store.change(task.id) {
                    when {
                        it.phase == Phase.Ready -> it
                        it.phase.active -> it.copy(phase = Phase.Paused)
                        else -> it.copy(phase = Phase.Queued, error = "")
                    }
                }
            }
            if (store.tasks.value.any { it.phase.active }) TransferService.wake(store.context)
        }
    }
    fun prepareSearch(text: String) {
        val title = text.trim()
        if (title.isBlank() || submitting) return
        closeSite()
        closeAdd()
        editSearch(title)
        screen = "Search"
    }

    fun editSearch(text: String) {
        query = text
        if (text.trim() != searched && searched.isNotEmpty()) resetResults()
    }

    private fun resetResults() {
        searches.values.forEach { it.cancel() }
        searches.clear()
        pending = emptySet()
        searched = ""
        resolution = null
        results.clear()
    }

    fun chooseTracker(next: Tracker?) {
        tracker = next
        resolution = null
        store.prefs.edit().putString("tracker", next?.name ?: "ALL").apply()
        if (searched.isNotEmpty()) {
            val missing = (next?.let(::listOf) ?: trackers).filter { source ->
                source !in pending && source !in results
            }
            missing.forEach { request(it) }
        }
    }

    fun runSearch() {
        val term = query.trim()
        if (term.isEmpty()) return
        if (term.startsWith("magnet:", true) || term.contains("://")) {
            inspect(term)
            return
        }
        if (rememberHistory) {
            history = (listOf(term) + history.filterNot { it.equals(term, ignoreCase = true) }).take(6)
            store.prefs.edit().putString("recent", org.json.JSONArray(history).toString()).apply()
        }
        if (term != searched) resetResults()
        searched = term
        (tracker?.let(::listOf) ?: trackers).forEach { request(it) }
    }

    fun request(source: Tracker, page: Int = 1) {
        if (source in pending || searched.isEmpty()) return
        val old = results[source]
        if (source.interactive && ((useSite && tracker == source) || (page > 1 && old?.hits?.any { it.fromSite } == true))) {
            openSite(source, page)
            return
        }
        pending = pending + source
        val term = searched
        val template = feed
        searches[source] = viewModelScope.launch {
            val group = search(source, term, template, page)
            ensureActive()
            results[source] = if (page > 1 && old != null) old.append(group) else group
            pending = pending - source
            if (group.needsBrowser && tracker == source && screen == "Search" && !adding && site == null) {
                openSite(source, page)
            }
        }
    }

    fun changeHistory(enabled: Boolean) {
        rememberHistory = enabled
        store.prefs.edit().putBoolean("rememberHistory", enabled).apply()
        if (!enabled) clearHistory()
    }

    fun clearHistory() {
        history = emptyList()
        store.prefs.edit().remove("recent").apply()
    }
    fun remove(task: Task) {
        viewModelScope.launch(Dispatchers.IO) { store.remove(task.id) }
    }
    fun saveFeed(url: String): Boolean {
        return try {
            feedUrl(url.trim(), "test")
            resetResults()
            if (tracker == Tracker.CUSTOM && url.trim() == DEFAULT_FEED) chooseTracker(Tracker.X)
            feed = url.trim()
            store.prefs.edit().putString("feed", feed).remove("uaTemplate").apply()
            true
        } catch (e: Exception) { message = e.message.orEmpty(); false }
    }
}
