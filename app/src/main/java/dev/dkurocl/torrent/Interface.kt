@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
package dev.dkurocl.torrent

import android.Manifest
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToLong

private val page = 20.dp
private val colors @Composable get() = MaterialTheme.colorScheme
internal fun amount(value: Long): String {
    val units = listOf("B", "KiB", "MiB", "GiB", "TiB")
    var size = value.toDouble(); var unit = 0
    while (size >= 1024 && unit < units.lastIndex) { size /= 1024; unit++ }
    return String.format(Locale.US, if (unit > 0 && size < 10) "%.1f %s" else "%.0f %s", size, units[unit])
}

@Composable fun TorrentApp(vm: TorrentModel) {
    val ctx = LocalContext.current
    val dark = isSystemInDarkTheme()
    MaterialExpressiveTheme(colorScheme = if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)) {
        val snack = remember { SnackbarHostState() }
        var settings by rememberSaveable { mutableStateOf(false) }
        var choosingCategory by rememberSaveable { mutableStateOf(Category.Series.name) }
        var repairing by rememberSaveable { mutableStateOf<String?>(null) }
        var opened by remember { mutableStateOf<Task?>(null) }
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
        LaunchedEffect(vm.message) {
            if (vm.message.isNotBlank()) { snack.showSnackbar(vm.message); vm.message = "" }
        }
        BackHandler(enabled = vm.adding || settings || vm.screen == "Search") {
            when { vm.adding -> vm.closeAdd(); settings -> settings = false; else -> vm.screen = "Transfers" }
        }
        val title = when { vm.adding -> "Add torrent"; settings -> "Settings"; else -> vm.screen }
        Scaffold(containerColor = colors.surface, snackbarHost = { SnackbarHost(snack) }, bottomBar = {
            if (!vm.adding && !settings) NavigationBar(containerColor = colors.surfaceContainer) {
                listOf("Transfers" to Icons.Default.List, "Search" to Icons.Default.Search).forEach { (tab, icon) ->
                    NavigationBarItem(selected = vm.screen == tab, onClick = { vm.screen = tab },
                        icon = { Icon(icon, null) }, label = { Text(tab) })
                }
            }
        }, floatingActionButton = {
            if (title == "Transfers" && vm.store.tasks.collectAsState().value.isNotEmpty())
                ExtendedFloatingActionButton(onClick = { vm.adding = true }, icon = { Icon(Icons.Default.Add, null) },
                    text = { Text("Add torrent") })
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                Row(Modifier.fillMaxWidth().padding(start = page, end = 12.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Medium)
                    IconButton(onClick = {
                        when { vm.adding -> vm.closeAdd(); settings -> settings = false; else -> settings = true }
                    }) { if (vm.adding || settings) Icon(Icons.Default.Close, "Close") else Icon(Icons.Default.Settings, "Settings") }
                }
                when {
                    vm.adding -> AddPane(vm, { file.launch(arrayOf("application/x-bittorrent", "application/octet-stream", "*/*")) },
                        { folder(vm.category, null) }, { permission.launch(Manifest.permission.POST_NOTIFICATIONS); vm.enqueue() })
                    settings -> Preferences(vm, folder)
                    vm.screen == "Search" -> SearchPane(vm)
                    else -> Transfers(vm, folder) { opened = it }
                }
            }
        }
        val openFile: (Entry) -> Unit = { e ->
            try {
                val intent = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(e.uri), mime(e.path))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                ctx.startActivity(intent)
            } catch (_: android.content.ActivityNotFoundException) { vm.message = "No app can open this file." }
        }
        opened?.let { task ->
            if (task.files.size == 1) LaunchedEffect(task.id) { opened = null; openFile(task.files.first()) }
            else ModalBottomSheet(onDismissRequest = { opened = null }) {
                Text("Open file", Modifier.padding(horizontal = page), style = MaterialTheme.typography.titleLarge)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 540.dp).padding(vertical = 12.dp)) {
                    items(task.files, key = { it.index }) { e ->
                        ListItem(headlineContent = { Text(e.path.substringAfterLast('/')) },
                            supportingContent = { Text(amount(e.size)) }, modifier = Modifier.clickable { opened = null; openFile(e) })
                    }
                }
            }
        }
    }
}

@Composable private fun Transfers(vm: TorrentModel, folder: (Category, String?) -> Unit, open: (Task) -> Unit) {
    val jobs by vm.store.tasks.collectAsState()
    if (jobs.isEmpty()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = page)) {
            Surface(shape = RoundedCornerShape(32.dp), color = colors.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(28.dp), horizontalAlignment = Alignment.Start) {
                    Surface(color = colors.primary, shape = RoundedCornerShape(25.dp, 25.dp, 12.dp, 25.dp)) {
                        Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_transfer), null, Modifier.padding(18.dp).size(32.dp), tint = colors.onPrimary)
                    }
                    Spacer(Modifier.height(42.dp))
                    Text("No transfers yet", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    Text("Add a magnet link or open a torrent file.", style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(22.dp))
                    Button(onClick = { vm.adding = true }) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Add torrent") }
                }
            }
            TextButton(onClick = { vm.screen = "Search" }, modifier = Modifier.padding(top = 8.dp)) {
                Icon(Icons.Default.Search, null); Spacer(Modifier.width(8.dp)); Text("Search torrents")
            }
        }
        return
    }
    val groups = remember(jobs) { jobs.groupBy { if (it.phase == Phase.Ready) "Completed" else "Queue" } }
    LazyColumn(contentPadding = PaddingValues(start = page, end = page, bottom = 90.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (name in listOf("Queue", "Completed")) {
            val items = groups[name].orEmpty()
            if (items.isEmpty()) continue
            item { Text("$name · ${items.size}", Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.titleSmall, color = colors.primary) }
            items(items, key = { it.id }) { task ->
                TaskCard(task, vm, { folder(task.category, task.id) }, { open(task) })
            }
        }
    }
}
@Composable private fun TaskCard(task: Task, vm: TorrentModel, repair: () -> Unit, open: () -> Unit) {
    val working = task.phase == Phase.Downloading || task.phase == Phase.Moving
    val meter = if (working) vm.store.meter.collectAsState().value?.takeIf { it.id == task.id } else null
    Surface(shape = RoundedCornerShape(if (working) 28.dp else 18.dp),
        color = if (working) colors.primaryContainer else colors.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(if (working) 22.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("${task.category.name}  ·  ${task.phase.name}", style = MaterialTheme.typography.labelLarge)
            Text(task.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (meter != null) {
                val pct = percent(meter.bytes, meter.total)
                val fraction by animateFloatAsState(pct / 100f, label = "Transfer progress")
                Text("$pct%", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Medium)
                LinearWavyProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                val seconds = if (meter.speed > 0) (meter.total - meter.bytes).coerceAtLeast(0) / meter.speed else 0
                val remaining = if (seconds >= 60) " · ${(seconds / 60.0).roundToLong()} min left" else ""
                Text("${amount(meter.bytes)} / ${amount(meter.total)}" +
                    (if (meter.speed > 0) " · ${amount(meter.speed.toLong())}/s$remaining" else ""), style = MaterialTheme.typography.bodySmall)
            }
            Text(folderLabel(task.folder), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (task.error.isNotEmpty()) Text(task.error, color = colors.error, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { if (task.phase == Phase.Ready) open() else vm.toggle(task) }) {
                    Text(when { task.phase == Phase.Ready -> "Open"; task.phase.active -> "Pause"; task.phase == Phase.Failed -> "Retry"; else -> "Resume" })
                }
                if (task.phase == Phase.Failed) TextButton(onClick = repair) { Text("Change folder") }
            }
        }
    }
}

@Composable private fun AddPane(vm: TorrentModel, pickFile: () -> Unit, pickFolder: () -> Unit, start: () -> Unit) {
    val draft = vm.draft
    if (draft == null) {
        Column(Modifier.padding(horizontal = page), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(value = vm.source, onValueChange = { vm.source = it }, label = { Text("Magnet or torrent URL") },
                enabled = !vm.inspecting, modifier = Modifier.fillMaxWidth(), maxLines = 3)
            if (vm.inspecting) {
                Row(verticalAlignment = Alignment.CenterVertically) { LoadingIndicator(); Text("Reading file list…") }
            } else {
                Button(onClick = { vm.inspect(vm.source) }, enabled = vm.source.isNotBlank()) { Text("Show files") }
                OutlinedButton(onClick = pickFile) { Text("Open .torrent file") }
            }
        }
        return
    }
    val selectedBytes = remember(draft, vm.selected) { draft.entries.filter { it.index in vm.selected }.sumOf { it.size } }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = page)) {
            item {
                Text(draft.name, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Category.entries.forEach { g -> FilterChip(selected = vm.category == g, onClick = { vm.category = g }, label = { Text(g.name) }) }
                }
                Surface(onClick = pickFolder, shape = RoundedCornerShape(18.dp), color = colors.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Save finished files to", style = MaterialTheme.typography.labelMedium)
                        Text(vm.folders[vm.category]?.takeIf { it.isNotBlank() }?.let(::folderLabel) ?: "Choose folder",
                            style = MaterialTheme.typography.titleMedium)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${vm.selected.size} of ${draft.entries.size} selected", Modifier.weight(1f))
                    val all = vm.selected.size == draft.entries.size
                    TextButton(onClick = { vm.selected = if (all) emptySet() else draft.entries.map { it.index }.toSet() }) { Text(if (all) "Clear" else "Select all") }
                }
            }
            items(draft.entries, key = { it.index }) { e ->
                val checked = e.index in vm.selected
                Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox) {
                    vm.selected = if (it) vm.selected + e.index else vm.selected - e.index
                }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked, null)
                    Column(Modifier.padding(start = 14.dp)) {
                        Text(e.path.substringAfterLast('/'), style = MaterialTheme.typography.bodyLarge)
                        Text(listOf(e.path.substringBeforeLast('/', ""), amount(e.size)).filter(String::isNotEmpty).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
        Button(onClick = start, enabled = !vm.submitting && vm.selected.isNotEmpty() && !vm.folders[vm.category].isNullOrEmpty(),
            modifier = Modifier.fillMaxWidth().padding(horizontal = page, vertical = 8.dp).heightIn(min = 52.dp)) {
            Text("Download · ${amount(selectedBytes)}")
        }
    }
}

@Composable private fun SearchPane(vm: TorrentModel) {
    val keyboard = LocalSoftwareKeyboardController.current
    val submit = { keyboard?.hide(); vm.runSearch() }
    LazyColumn(contentPadding = PaddingValues(start = page, end = page, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            OutlinedTextField(value = vm.query, onValueChange = { vm.query = it }, modifier = Modifier.fillMaxWidth(),
                shape = CircleShape, placeholder = { Text("Search torrents") }, singleLine = true,
                trailingIcon = { IconButton(onClick = submit, enabled = vm.query.isNotBlank()) { Icon(Icons.Default.Search, "Search") } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { submit() }))
        }
        if (vm.searching) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (vm.searched.isBlank()) item {
            Text("Search Internet Archive and your RSS source.", color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp))
        }
        for (group in vm.results) {
            item(key = group.source) {
                Text(group.source, Modifier.padding(top = 12.dp, bottom = 2.dp), style = MaterialTheme.typography.titleSmall, color = colors.primary)
                if (group.error.isNotBlank()) {
                    Text(group.error, color = colors.error)
                    TextButton(onClick = submit) { Text("Try again") }
                } else if (group.hits.isEmpty()) Text("No matches for “${vm.searched}”.")
            }
            items(group.hits.distinctBy { it.link }, key = { group.source + it.link }) { hit ->
                Surface(onClick = { vm.inspect(hit.link) }, color = colors.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(hit.title, style = MaterialTheme.typography.titleMedium)
                        if (hit.detail.isNotEmpty()) Text(hit.detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
@Composable private fun Preferences(vm: TorrentModel, folder: (Category, String?) -> Unit) {
    var url by rememberSaveable { mutableStateOf(vm.feed) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = page),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Download folders", style = MaterialTheme.typography.titleMedium, color = colors.primary)
        Category.entries.forEach { group ->
            Surface(onClick = { folder(group, null) }, shape = RoundedCornerShape(16.dp), color = colors.surfaceContainer) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(group.name, style = MaterialTheme.typography.titleMedium)
                    Text(vm.folders[group]?.takeIf { it.isNotEmpty() }?.let(::folderLabel) ?: "Choose folder",
                        style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("Search source", style = MaterialTheme.typography.titleMedium, color = colors.primary)
        OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("RSS search URL") },
            supportingText = { Text("Use {query} where the search term belongs.") }, modifier = Modifier.fillMaxWidth())
        Row {
            Button(enabled = url != vm.feed, onClick = { if (vm.saveFeed(url)) vm.message = "Search source saved" }) { Text("Save") }
            if (url != DEFAULT_FEED) TextButton(onClick = { url = DEFAULT_FEED }) { Text("Use default") }
        }
        Spacer(Modifier.height(20.dp))
    }
}
