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
        source?.let(model::inspect)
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
    var uaTemplate by mutableStateOf(store.prefs.getString("uaTemplate", "").orEmpty())
    var feed by mutableStateOf(store.prefs.getString("feed", DEFAULT_FEED) ?: DEFAULT_FEED)
    var history by mutableStateOf(org.json.JSONArray(store.prefs.getString("recent", "[]")).let { rows ->
        List(rows.length()) { rows.getString(it) }
    })
    var query by mutableStateOf("")
    var searched by mutableStateOf("")
    var tracker by mutableStateOf<Tracker?>(null)
    var sort by mutableStateOf(Sort.DEFAULT)
    var seededOnly by mutableStateOf(false)
    var rememberHistory by mutableStateOf(store.prefs.getBoolean("rememberHistory", true))
    val trackers get() = Tracker.entries.filter {
        when (it) {
            Tracker.CUSTOM -> feed != DEFAULT_FEED
            Tracker.UA -> uaTemplate.isNotEmpty()
            else -> true
        }
    }
    var pending by mutableStateOf(emptySet<Tracker>())
    val results = mutableStateMapOf<Tracker, SourceResults>()
    private var previewJob: Job? = null
    @OptIn(ExperimentalCoroutinesApi::class)
    private val previewDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val searches = mutableMapOf<Tracker, Job>()
    fun closeAdd() {
        if (submitting) return
        previewJob?.cancel()
        adding = false; inspecting = false; draft = null; source = ""
    }
    fun inspect(value: String) {
        previewJob?.cancel()
        source = value.trim(); adding = true; inspecting = true; draft = null
        val input = source
        previewJob = viewModelScope.launch {
            try {
                val loaded = withContext(previewDispatcher) { preview(store.context, resolveDownload(input)) }
                selected = loaded.entries.map { it.index }.toSet()
                draft = loaded
            } catch (e: CancellationException) { throw e }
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
    fun editSearch(text: String) {
        query = text
        if (text.trim() != searched && searched.isNotEmpty()) resetResults()
    }

    private fun resetResults() {
        searches.values.forEach { it.cancel() }
        searches.clear()
        pending = emptySet()
        searched = ""
        results.clear()
    }

    fun chooseTracker(next: Tracker?) {
        tracker = next
        if (searched.isNotEmpty()) {
            val missing = (next?.let(::listOf) ?: trackers).filter { source ->
                source !in pending && source !in results
            }
            missing.forEach(::request)
        }
    }

    fun runSearch() {
        val term = query.trim()
        if (term.isEmpty()) return
        if (term.startsWith("magnet:?") || term.startsWith("https://")) {
            inspect(term)
            return
        }
        if (rememberHistory) {
            history = (listOf(term) + history.filterNot { it.equals(term, ignoreCase = true) }).take(6)
            store.prefs.edit().putString("recent", org.json.JSONArray(history).toString()).apply()
        }
        if (term != searched) resetResults()
        searched = term
        (tracker?.let(::listOf) ?: trackers).forEach(::request)
    }

    fun request(source: Tracker) {
        if (source in pending || searched.isEmpty()) return
        pending = pending + source
        val term = searched
        val template = feed
        searches[source] = viewModelScope.launch {
            val group = search(source, term, template, uaTemplate)
            ensureActive()
            results[source] = group
            pending = pending - source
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
    fun saveSources(url: String, ua: String): Boolean {
        return try {
            feedUrl(url.trim(), "test")
            if (ua.isNotBlank()) feedUrl(ua.trim(), "test")
            resetResults()
            tracker = null
            uaTemplate = ua.trim()
            feed = url.trim()
            store.prefs.edit().putString("feed", feed).putString("uaTemplate", uaTemplate).apply()
            true
        } catch (e: Exception) { message = e.message.orEmpty(); false }
    }
}
