package dev.dkurocl.torrent

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import ua.olex.family.*

@Composable internal fun SearchPane(vm: TorrentModel, messages: Messages) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val submit = { focus.clearFocus(); vm.runSearch() }
    val browse: (String) -> Unit = { openBrowser(context, it, messages) }
    var focusSearch by rememberSaveable { mutableStateOf(vm.searched.isEmpty()) }
    DirectorySearch("Search torrents", vm.query, true, vm::editSearch, {}, { vm.editSearch("") },
        requestKeyboard = focusSearch, onKeyboardRequested = { focusSearch = false }, onSearch = submit)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item { FamilyChip("All", vm.tracker == null, { vm.chooseTracker(null) }) }
        items(vm.trackers) { source ->
            FamilyChip(source.label, vm.tracker == source, { vm.chooseTracker(source) })
        }
    }
    if (vm.searched.isEmpty()) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(UiTokens.rowGap)) {
            item {
                HeroCard {
                    Symbol(Glyph.EXPLORE, size = 36.dp)
                    Text(vm.tracker?.label ?: "All sources", style = MaterialTheme.typography.titleLarge)
                    Text(vm.tracker?.let { "Search only ${it.label}." }
                        ?: vm.trackers.joinToString(" · ") { it.label })
                    FamilyButton("Search", submit, Modifier.fillMaxWidth(), ButtonKind.PRIMARY, Glyph.SEARCH,
                        enabled = vm.query.isNotBlank())
                }
            }
            if (vm.history.isNotEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GroupTitle("Recent searches", Modifier.weight(1f))
                        FamilyButton("Clear", vm::clearHistory, kind = ButtonKind.TEXT)
                    }
                }
                itemsIndexed(vm.history, key = { _, term -> term }) { i, term ->
                    FamilyRow(RowPlace(i == 0, i == vm.history.lastIndex), term, null, leading = { EntryIcon(Glyph.HISTORY) }) {
                        vm.editSearch(term)
                        submit()
                    }
                }
            }
        }
        return
    }
    val groups = (vm.tracker?.let(::listOf) ?: vm.trackers).mapNotNull(vm.results::get)
    val loading = vm.pending.any { vm.tracker == null || it == vm.tracker }
    val hits = remember(groups, vm.sort, vm.seededOnly) {
        groups.flatMap { it.hits }.ranked(vm.sort, vm.seededOnly)
    }
    val state = when {
        groups.isEmpty() && !loading && vm.tracker?.interactive == true -> Load.Ready(emptyList<Hit>())
        groups.isEmpty() && loading -> Load.Loading
        hits.isEmpty() && groups.none { it.error.isNotEmpty() } && !loading -> Load.Empty
        else -> Load.Ready(hits, refreshing = loading)
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(Sort.entries) { sort -> FamilyChip(sort.label, vm.sort == sort, { vm.sort = sort }) }
    }
    key(vm.searched, vm.tracker) {
        LoadHost(state, messages, Modifier.fillMaxSize(),
            skeleton = {
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.rowGap)) {
                    repeat(4) { HeroCard(Modifier.height(80.dp), container = Surfaces.card) {} }
                }
            },
            empty = {
                EmptyState(Glyph.SEARCH, if (vm.seededOnly) "No confirmed seeds" else "No matches",
                    "Try another source or change your search.", Modifier.verticalScroll(rememberScrollState()),
                    action = if (vm.seededOnly) "Show all" else "Clear search",
                    onAction = { if (vm.seededOnly) vm.seededOnly = false else { vm.editSearch(""); focusSearch = true } })
            }
        ) { results ->
            LazyColumn(verticalArrangement = Arrangement.spacedBy(UiTokens.rowGap)) {
                item {
                    SwitchRow(RowPlace.Alone, "Seeded only", "${results.size} results", vm.seededOnly) { vm.seededOnly = it }
                }
                if (groups.isEmpty() && !loading) item {
                    vm.tracker?.let { tracker -> FamilyButton("Open ${tracker.label}", { vm.openSite(tracker) }) }
                }
                items(groups.filter { it.error.isNotBlank() }, key = { it.source.name }) { group ->
                    FlowRow(itemVerticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${group.source.label} · ${group.error}", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val page = if (group.more) group.page + 1 else 1
                        if (group.source.interactive) FamilyButton("Open in Torrent", { vm.openSite(group.source, page) })
                        FamilyButton("Retry", { vm.request(group.source, page) }, kind = ButtonKind.TEXT, enabled = group.source !in vm.pending)
                        group.source.website(vm.searched, page)?.let { url ->
                            FamilyButton("Website", { browse(url) }, kind = ButtonKind.TEXT)
                        }
                    }
                }
                itemsIndexed(results, key = { _, hit -> "${hit.source}:${hit.link}" }) { i, hit ->
                    val detail = listOf(hit.source.label, hit.detail).filter(String::isNotBlank).joinToString(" · ")
                    FamilyRow(RowPlace(i == 0, i == results.lastIndex), hit.title, detail,
                        trailing = hit.page?.let { url ->
                            { HeaderAction(Glyph.OPEN_IN_NEW, "Open ${hit.title} on ${hit.source.label}", { browse(url) }) }
                        }) { vm.inspectHit(hit) }
                }
                groups.firstOrNull { it.more && it.error.isEmpty() }?.let { group ->
                    item {
                        FamilyButton("More from ${group.source.label}", { vm.request(group.source, group.page + 1) },
                            Modifier.fillMaxWidth(), glyph = Glyph.ADD, busy = group.source in vm.pending)
                    }
                }
            }
        }
    }
}
