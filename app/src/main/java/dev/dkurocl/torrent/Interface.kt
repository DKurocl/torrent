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
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.draw.rotate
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
        val screens = rememberSaveableStateHolder()
        val title = when { vm.adding -> "Add torrent"; settings -> "Settings"; else -> vm.screen }
        Scaffold(containerColor = colors.surface, snackbarHost = { SnackbarHost(snack) }, bottomBar = {
            AnimatedVisibility(visible = !vm.adding && !settings,
                enter = expandVertically(expandFrom = Alignment.Bottom) + fadeIn(),
                exit = shrinkVertically(shrinkTowards = Alignment.Bottom) + fadeOut()) {
                NavigationBar(containerColor = colors.surfaceContainer) {
                listOf("Transfers" to Icons.AutoMirrored.Filled.List, "Search" to Icons.Default.Search).forEach { (tab, icon) ->
                    NavigationBarItem(selected = vm.screen == tab, onClick = { vm.screen = tab },
                        icon = { Icon(icon, null) }, label = { Text(tab) })
                }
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
                    Crossfade(title, modifier = Modifier.weight(1f), animationSpec = tween(140), label = "Page heading") { heading ->
                        Text(heading, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Medium)
                    }
                    IconButton(onClick = {
                        when { vm.adding -> vm.closeAdd(); settings -> settings = false; else -> settings = true }
                    }) { if (vm.adding || settings) Icon(Icons.Default.Close, "Close") else Icon(Icons.Default.Settings, "Settings") }
                }
                AnimatedContent(
                    targetState = title,
                    modifier = Modifier.fillMaxSize(),
                    transitionSpec = {
                        val forward = targetState == "Search" || targetState == "Settings" || targetState == "Add torrent"
                        val direction = if (forward) 1 else -1
                        (fadeIn(tween(180)) + slideInHorizontally(tween(220)) { direction * it / 18 })
                            .togetherWith(fadeOut(tween(100)) + slideOutHorizontally(tween(160)) { -direction * it / 28 })
                    },
                    label = "Page transition"
                ) { screen ->
                    screens.SaveableStateProvider(screen) {
                        when (screen) {
                            "Add torrent" -> AddPane(vm, { file.launch(arrayOf("*/*")) },
                                { folder(vm.category, null) }, { permission.launch(Manifest.permission.POST_NOTIFICATIONS); vm.enqueue() })
                            "Settings" -> Preferences(vm, folder)
                            "Search" -> SearchPane(vm)
                            else -> Transfers(vm, folder) { opened = it }
                        }
                    }
                }
            }
        }
        val openFile: (Entry) -> Unit = { e ->
            try {
                val intent = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(e.uri), mime(e.path))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                ctx.startActivity(intent)
            } catch (_: android.content.ActivityNotFoundException) { vm.message = "No app can open this file." }
            catch (_: SecurityException) { vm.message = "Folder access has changed. Check the file in your download folder." }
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
                    FolderArtwork()
                    Spacer(Modifier.height(18.dp))
                    Text("No transfers yet", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    Text("Add a magnet link or open a torrent file.", style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(22.dp))
                    Button(onClick = { vm.adding = true }) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Add torrent") }
                }
            }
            Spacer(Modifier.height(24.dp))
            Text("Download folders", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(10.dp))
            FolderRows(vm, folder)
            Spacer(Modifier.height(16.dp))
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
                TaskCard(task, vm, { folder(task.category, task.id) }, { open(task) }, Modifier.animateItem())
            }
        }
    }
}
@Composable private fun TaskCard(task: Task, vm: TorrentModel, repair: () -> Unit, open: () -> Unit, modifier: Modifier) {
    var confirmRemove by remember { mutableStateOf(false) }
    val working = task.phase == Phase.Downloading || task.phase == Phase.Moving
    val meter = if (working) vm.store.meter.collectAsState().value?.takeIf { it.id == task.id } else null
    val ready = task.phase == Phase.Ready
    val fill by animateColorAsState(
        when { working -> colors.primaryContainer; ready -> colors.secondaryContainer; else -> colors.surfaceContainer },
        label = "Card tone"
    )
    val radius by animateDpAsState(if (working) 28.dp else 18.dp, label = "Card corners")
    Surface(modifier = modifier, shape = RoundedCornerShape(radius), color = fill) {
        Column(Modifier.fillMaxWidth().animateContentSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(task.category.name, style = MaterialTheme.typography.labelLarge)
                Surface(shape = CircleShape, color = colors.surface.copy(alpha = .75f)) {
                    Crossfade(task.phase, animationSpec = tween(120), label = "Transfer state") { phase ->
                        Text(phase.name, Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            Text(task.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (meter != null) {
                val pct = percent(meter.bytes, meter.total)
                val target = if (meter.total > 0) (meter.bytes.toDouble() / meter.total).toFloat().coerceIn(0f, 1f) else 0f
                val fraction by key(task.phase) { animateFloatAsState(target, animationSpec = tween(360), label = "Transfer progress") }
                Text("$pct%", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Medium)
                if (meter.speed > 0 || task.phase == Phase.Moving) {
                    LinearWavyProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                }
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
                if (task.phase == Phase.Failed) TextButton(onClick = repair) { Text("Folder") }
                if (!task.phase.active) TextButton(onClick = { confirmRemove = true }) { Text("Remove") }
            }
        }
    }
    if (confirmRemove) AlertDialog(onDismissRequest = { confirmRemove = false },
        title = { Text("Remove transfer?") }, text = { Text("This removes the transfer and its temporary files. Files already saved in your folder are kept.") },
        confirmButton = { TextButton(onClick = { confirmRemove = false; vm.remove(task) }) { Text("Remove") } },
        dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } })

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
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    Category.entries.forEachIndexed { index, group ->
                        SegmentedButton(
                            selected = vm.category == group,
                            onClick = { vm.category = group },
                            shape = SegmentedButtonDefaults.itemShape(index, Category.entries.size)
                        ) { Text(group.name) }
                    }
                }
                Spacer(Modifier.height(12.dp))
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
        if (vm.query.isBlank() && vm.history.isNotEmpty()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Recent searches", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = vm::clearHistory) { Text("Clear") }
                }
            }
            items(vm.history, key = { "recent:$it" }) { term ->
                TextButton(onClick = { vm.query = term; submit() }) { Text(term) }
            }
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
                Surface(onClick = { vm.inspect(hit.link) }, modifier = Modifier.animateItem(), color = colors.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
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
        FolderRows(vm, folder)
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

@Composable private fun FolderRows(vm: TorrentModel, choose: (Category, String?) -> Unit) {
    Category.entries.forEachIndexed { index, group ->
        val top = if (index == 0) 22.dp else 5.dp
        val bottom = if (index == Category.entries.lastIndex) 22.dp else 5.dp
        Surface(onClick = { choose(group, null) }, shape = RoundedCornerShape(top, top, bottom, bottom),
            color = colors.surfaceContainer, modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(androidx.compose.ui.res.painterResource(when (group) {
                    Category.Series -> R.drawable.ic_series
                    Category.Movies -> R.drawable.ic_movies
                    Category.Other -> R.drawable.ic_folder
                }), null, tint = colors.onSurfaceVariant)
                Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                    Text(group.name, style = MaterialTheme.typography.titleMedium)
                    Text(vm.folders[group]?.takeIf { it.isNotEmpty() }?.let(::folderLabel) ?: "Choose folder",
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_chevron), "Choose ${group.name} folder",
                    modifier = Modifier.size(20.dp), tint = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable private fun FolderArtwork() {
    val palette = colors
    Box(Modifier.fillMaxWidth().height(84.dp), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.size(width = 112.dp, height = 76.dp)) {
            Canvas(Modifier.matchParentSize().rotate(-7f)) {
                val w = size.width; val h = size.height
                val folder = Path().apply {
                    moveTo(w * .05f, h * .25f)
                    quadraticTo(w * .05f, h * .14f, w * .14f, h * .14f)
                    lineTo(w * .39f, h * .14f); lineTo(w * .50f, h * .28f); lineTo(w * .84f, h * .28f)
                    quadraticTo(w * .93f, h * .28f, w * .93f, h * .41f)
                    lineTo(w * .93f, h * .84f); lineTo(w * .05f, h * .84f); close()
                }
                drawPath(folder, palette.primary)
            }
            Box(Modifier.align(Alignment.Center).rotate(7f).size(76.dp, 46.dp)
                .background(palette.tertiaryContainer, RoundedCornerShape(8.dp)))
            Box(Modifier.align(Alignment.BottomCenter).rotate(-5f).size(98.dp, 42.dp)
                .background(palette.primary, RoundedCornerShape(7.dp, 8.dp, 12.dp, 12.dp)),
                contentAlignment = Alignment.Center) {
                Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_transfer), null,
                    modifier = Modifier.size(23.dp), tint = palette.onPrimary)
            }
        }
    }
}
