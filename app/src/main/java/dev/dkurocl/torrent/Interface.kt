@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)
package dev.dkurocl.torrent

import android.Manifest
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import ua.olex.family.*
import java.util.Locale
import kotlin.math.roundToLong

private val units = listOf("B", "KiB", "MiB", "GiB", "TiB")
internal fun amount(value: Long): String {
    var size = value.toDouble(); var unit = 0
    while (size >= 1024 && unit < units.lastIndex) { size /= 1024; unit++ }
    return String.format(Locale.US, if (unit > 0 && size < 10) "%.1f %s" else "%.0f %s", size, units[unit])
}

private val tabs = listOf(NavItem("Transfers", "download"), NavItem("Search", "search"), NavItem("Settings", "settings"))

@Composable fun TorrentApp(vm: TorrentModel) {
    val ctx = LocalContext.current
    FamilyTheme {
        val messages = remember { Messages() }
        var choosingCategory by rememberSaveable { mutableStateOf(Category.Series.name) }
        var repairing by rememberSaveable { mutableStateOf<String?>(null) }
        var opened by remember { mutableStateOf<Task?>(null) }
        var ratePage by rememberSaveable { mutableStateOf<String?>(null) }
        val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) vm.setFolder(Category.valueOf(choosingCategory), uri, repairing)
            repairing = null
        }
        val folder: (Category, String?) -> Unit = { group, repair ->
            choosingCategory = group.name; repairing = repair
            pick.launch(vm.folders[group]?.takeIf { it.isNotEmpty() }?.let(Uri::parse))
        }
        val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { vm.inspect(it.toString()) } }
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
        val openFile: (Entry) -> Unit = { e ->
            try {
                val intent = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(e.uri), mime(e.path))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                ctx.startActivity(intent)
            } catch (_: android.content.ActivityNotFoundException) { vm.message = "No app can open this file." }
            catch (_: SecurityException) { vm.message = "Folder access has changed. Check the file in your download folder." }
        }
        LaunchedEffect(vm.message) {
            if (vm.message.isNotBlank()) { messages.show(vm.message); vm.message = "" }
        }
        val site = vm.site
        val path = when {
            site != null -> site.tracker.label
            vm.adding -> "Add torrent"
            opened != null -> "Open file"
            ratePage != null -> ratePage
            else -> null
        }
        val back: () -> Unit = {
            when {
                vm.site != null -> vm.closeSite()
                vm.adding -> vm.closeAdd()
                opened != null -> opened = null
                else -> ratePage = null
            }
        }
        BackHandler(enabled = path == null && vm.screen != "Transfers") { vm.screen = "Transfers" }
        PageHost(path, backFrom = { null }, depth = { if (it == null) 0 else 1 }, onBack = back) { page ->
            val screens = rememberSaveableStateHolder()
            val title = page ?: vm.screen
            val fab = rememberFabState()
            val canAdd = title == "Transfers" && vm.store.tasks.collectAsState().value.isNotEmpty()
            PageScaffold(title, if (page == null) null else back, Modifier.imePadding(), scroll = false,
                bottomBar = {
                    MessageBar(messages) {
                        if (page == null) FamilyNavBar(tabs, tabs.indexOfFirst { it.label == vm.screen },
                            onSelect = { vm.screen = tabs[it].label })
                        else Spacer(Modifier.navigationBarsPadding())
                    }
                },
                floatingActionButton = {
                    if (canAdd) FamilyFab("Add torrent", Glyph.ADD, fab, { vm.adding = true })
                }, fab = fab.takeIf { canAdd },
                actions = {
                    if (title == "Transfers" && canAdd) {
                        val jobs by vm.store.tasks.collectAsState()
                        if (jobs.any { it.phase.active }) HeaderAction(Glyph.PAUSE, "Pause all", { vm.pauseQueue(true) })
                        if (jobs.any { it.phase == Phase.Paused }) HeaderAction(Glyph.PLAY_ARROW, "Resume all paused", { vm.pauseQueue(false) })
                    }
                    if (title == "Search") {
                        if (vm.searched.isNotBlank()) {
                            val saved = vm.searched in vm.savedQueries
                            HeaderAction(Glyph.STAR, if (saved) "Unpin search" else "Pin search",
                                { vm.pinQuery(vm.searched) }, filled = saved)
                        }
                        HeaderAction(Glyph.ADD, "Add torrent", { vm.adding = true })
                    }
                }
            ) {
                screens.SaveableStateProvider(title) {
                    when (title) {
                        "1337x", "RuTracker" -> if (site != null && title == site.tracker.label) key(site) { TrackerPage(site, vm, messages) }
                        "Add torrent" -> AddPane(vm, { file.launch(arrayOf("*/*")) },
                            { folder(vm.category, null) }, { permission.launch(Manifest.permission.POST_NOTIFICATIONS); vm.enqueue() })
                        "Open file" -> {
                            val files = opened?.files.orEmpty()
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(UiTokens.rowGap)) {
                                itemsIndexed(files, key = { _, e -> e.index }) { i, e ->
                                    FamilyRow(RowPlace(i == 0, i == files.lastIndex), e.path, amount(e.size)) { openFile(e) }
                                }
                            }
                        }
                        "Settings" -> Preferences(vm, folder) { ratePage = it }
                        "Download limit", "Upload limit" -> RatePage(vm.store, title == "Download limit")
                        "Search" -> SearchPane(vm, messages)
                        else -> Transfers(vm, folder) {
                            if (it.files.size == 1) openFile(it.files.first()) else opened = it
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun Transfers(vm: TorrentModel, folder: (Category, String?) -> Unit, open: (Task) -> Unit) {
    val jobs by vm.store.tasks.collectAsState()
    if (jobs.isEmpty()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            HeroCard {
                Symbol(Glyph.CLOUD_DOWNLOAD, size = 48.dp)
                Text("No transfers yet", style = MaterialTheme.typography.headlineMedium)
                Text("Find a torrent, paste a magnet link or open a file.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FamilyButton("Search", { vm.screen = "Search" }, kind = ButtonKind.PRIMARY, glyph = Glyph.SEARCH)
                    FamilyButton("Add torrent", { vm.adding = true }, glyph = Glyph.ADD)
                }
            }
            FolderRows(vm, folder)
        }
        return
    }
    val (queue, completed) = remember(jobs) { jobs.partition { it.phase != Phase.Ready } }
    var filter by rememberSaveable { mutableStateOf(0) }
    LazyColumn(Modifier.testTag("transfers"), contentPadding = PaddingValues(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(listOf("All · ${jobs.size}", "Queue · ${queue.size}", "Completed · ${completed.size}")) { index, text ->
                    FamilyChip(text, filter == index, { filter = index })
                }
            }
        }
        for ((i, group) in listOf(queue, completed).withIndex()) {
            if (filter != 0 && filter != i + 1) continue
            if (group.isEmpty()) {
                if (filter != 0) item { EmptyState(Glyph.DOWNLOAD, "Nothing here", "Try another filter.", action = "Show all", onAction = { filter = 0 }) }
                continue
            }
            item { GroupTitle(if (i == 0) "Queue" else "Completed") }
            items(group, key = { it.id }) { task ->
                TaskCard(task, vm, { folder(task.category, task.id) }, { open(task) }, Modifier.animateItem())
            }
        }
    }
}

@Composable internal fun TaskCard(task: Task, vm: TorrentModel, repair: () -> Unit, open: () -> Unit, modifier: Modifier) {
    var confirmRemove by remember { mutableStateOf(false) }
    val working = task.phase == Phase.Downloading || task.phase == Phase.Moving
    val meter = if (working) vm.store.meter.collectAsState().value?.takeIf { it.id == task.id } else null
    val ready = task.phase == Phase.Ready
    val colors = MaterialTheme.colorScheme
    HeroCard(modifier, when {
        working -> colors.primaryContainer
        task.phase == Phase.Failed -> colors.errorContainer
        else -> Surfaces.card
    }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Symbol(when (task.phase) {
                Phase.Failed -> Glyph.ERROR
                Phase.Paused -> Glyph.PAUSE
                Phase.Ready -> Glyph.CHECK_CIRCLE
                Phase.Queued -> Glyph.SCHEDULE
                Phase.Moving -> Glyph.DRIVE_FILE_MOVE
                Phase.Downloading -> Glyph.DOWNLOAD
            })
            Text("${task.phase} · ${task.category}", style = MaterialTheme.typography.labelLarge)
        }
        Text(task.name, style = MaterialTheme.typography.titleLarge)
        if (meter != null) Progress(meter)
        Text("${amount(task.size)} · ${task.files.size} file${if (task.files.size == 1) "" else "s"} · ${folderLabel(task.folder)}",
            style = MaterialTheme.typography.bodyMedium)
        if (task.error.isNotEmpty()) Text(task.error, style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FamilyButton(when { ready -> "Open"; task.phase.active -> "Pause"; task.phase == Phase.Failed -> "Retry"; else -> "Resume" },
                { if (ready) open() else vm.toggle(task) })
            if (task.phase == Phase.Failed) FamilyButton("Folder", repair, kind = ButtonKind.TEXT)
            if (!task.phase.active) FamilyButton("Remove", { confirmRemove = true }, kind = ButtonKind.TEXT)
        }
    }
    if (confirmRemove) FamilyDialog("Remove transfer?", { confirmRemove = false },
        confirmButton = { FamilyButton("Remove", { confirmRemove = false; vm.remove(task) }) },
        dismissButton = { FamilyButton("Cancel", { confirmRemove = false }, kind = ButtonKind.TEXT) }) {
        Text("Temporary files will be removed. Files already saved in your folder are kept.")
    }
}

@Composable private fun Progress(meter: Meter) {
    val target = if (meter.total > 0) (meter.bytes.toDouble() / meter.total).toFloat().coerceIn(0f, 1f) else 0f
    val fraction by animateFloatAsState(target, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "Progress")
    RollingNumber("${percent(meter.bytes, meter.total)}%", MaterialTheme.typography.displaySmall, tabular = true)
    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
    val seconds = if (meter.speed > 0) (meter.total - meter.bytes).coerceAtLeast(0) / meter.speed else 0
    val remaining = when {
        seconds >= 3600 -> " · ${seconds / 3600} h ${seconds % 3600 / 60} min left"
        seconds >= 60 -> " · ${(seconds / 60.0).roundToLong()} min left"
        seconds > 0 -> " · $seconds s left"
        else -> ""
    }
    val speed = if (meter.peers != null || meter.speed > 0) " · ${rateLabelForTransfer(meter)}$remaining" else ""
    Text(amount(meter.bytes) + speed, style = MaterialTheme.typography.bodyMedium)
    meter.peers?.let { peers ->
        Text("$peers peers · ${meter.seeds} seeds · ${amount(meter.upload.toLong())}/s up",
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable private fun FolderRows(vm: TorrentModel, choose: (Category, String?) -> Unit) {
    FamilyGroup("Download folders", Category.entries.map { group ->
        { place ->
            val (glyph, accent) = when (group) {
                Category.Series -> Glyph.TV to Accent.APPS
                Category.Movies -> Glyph.MOVIE to Accent.SOUND
                Category.Other -> Glyph.FOLDER to Accent.STORAGE
            }
            FamilyRow(place, group.name, vm.folders[group]?.takeIf { it.isNotEmpty() }?.let(::folderLabel) ?: "Choose folder",
                leading = { AccentDisc(glyph, accent) }) { choose(group, null) }
        }
    })
}

@Composable private fun RatePage(store: Store, download: Boolean) {
    val limits by store.limits.collectAsState()
    val current = if (download) limits.download else limits.upload
    LazyColumn(verticalArrangement = Arrangement.spacedBy(UiTokens.rowGap)) {
        itemsIndexed(rateOptions) { i, rate ->
            FamilyRow(RowPlace(i == 0, i == rateOptions.lastIndex), rateLabel(rate), null, selected = rate == current,
                leading = { RadioButton(selected = rate == current, onClick = null) }) {
                store.setLimits(if (download) limits.copy(download = rate) else limits.copy(upload = rate))
            }
        }
    }
}

@Composable private fun Preferences(vm: TorrentModel, folder: (Category, String?) -> Unit, ratePage: (String) -> Unit) {
    var url by rememberSaveable { mutableStateOf(vm.feed) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FolderRows(vm, folder)
        val limits by vm.store.limits.collectAsState()
        FamilyGroup("Transfer speed", listOf(
            { place -> FamilyRow(place, "Download limit", rateLabel(limits.download),
                leading = { AccentDisc(Glyph.DOWNLOAD, Accent.CONNECTION) }) { ratePage("Download limit") } },
            { place -> FamilyRow(place, "Upload limit", rateLabel(limits.upload),
                leading = { AccentDisc(Glyph.UPLOAD, Accent.BATTERY) }) { ratePage("Upload limit") } }
        ))
        GroupTitle("Search")
        SwitchRow(RowPlace.Alone, "Recent searches", "Turning this off clears your local history.",
            vm.rememberHistory, onChange = vm::changeHistory)
        SwitchRow(RowPlace.Alone, "Open tracker pages first",
            "Use the built-in browser for 1337x and RuTracker when searching one site.", vm.useSite, onChange = vm::preferSite)
        var clearSites by rememberSaveable { mutableStateOf(false) }
        FamilyButton("Clear site sessions", { clearSites = true }, kind = ButtonKind.TEXT)
        if (clearSites) FamilyDialog("Sign out of tracker sites?", { clearSites = false },
            confirmButton = {
                FamilyButton("Clear", {
                    clearSites = false
                    if (android.webkit.WebView.getCurrentWebViewPackage() != null) {
                        android.webkit.WebStorage.getInstance().deleteAllData()
                        android.webkit.CookieManager.getInstance().removeAllCookies {
                            vm.message = "Site sessions cleared"
                        }
                    } else vm.message = "WebView is unavailable"
                })
            }, dismissButton = { FamilyButton("Cancel", { clearSites = false }, kind = ButtonKind.TEXT) }) {
            Text("This clears cookies and site storage in Torrent. Your browser and transfers are unaffected.")
        }
        GroupTitle("RSS source")
        OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("RSS search URL") },
            supportingText = { Text("Use {query} for the search term. A custom feed appears alongside Nyaa.") },
            modifier = Modifier.fillMaxWidth())
        FlowRow {
            FamilyButton("Save", { if (vm.saveFeed(url)) vm.message = "Search source saved" }, enabled = url != vm.feed)
            if (url != DEFAULT_FEED) FamilyButton("Use default", { url = DEFAULT_FEED }, kind = ButtonKind.TEXT)
        }
    }
}
