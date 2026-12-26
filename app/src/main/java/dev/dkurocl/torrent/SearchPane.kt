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
                    Text(when (vm.tracker) {
                        Tracker.X -> "Find releases by title, season or quality."
                        Tracker.RU -> "Search forum topics. Sign in on the site if prompted."
                        else -> vm.tracker?.let { "Search only ${it.label}." }
                        ?: vm.trackers.joinToString(" · ") { it.label }
                    })
                    FamilyButton("Search", submit, Modifier.fillMaxWidth(), ButtonKind.PRIMARY, Glyph.SEARCH,
                        enabled = vm.query.isNotBlank())
                }
            }
            val saved = vm.savedQueries.sortedWith(String.CASE_INSENSITIVE_ORDER)
            if (saved.isNotEmpty()) {
                item { GroupTitle("Saved searches") }
                itemsIndexed(saved, key = { _, term -> "saved:$term" }) { index, term ->
                    FamilyRow(RowPlace(index == 0, index == saved.lastIndex), term, null,
                        leading = { EntryIcon(Glyph.STAR) },
                        trailing = { HeaderAction(Glyph.CLOSE, "Unpin $term", { vm.pinQuery(term) }) }) {
                        vm.editSearch(term)
                        submit()
                    }
                }
            }
            val recent = vm.history.filterNot { it in vm.savedQueries }
            if (recent.isNotEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GroupTitle("Recent searches", Modifier.weight(1f))
                        FamilyButton("Clear", vm::clearHistory, kind = ButtonKind.TEXT)
                    }
                }
                itemsIndexed(recent, key = { _, term -> "recent:$term" }) { i, term ->
                    FamilyRow(RowPlace(i == 0, i == recent.lastIndex), term, null, leading = { EntryIcon(Glyph.HISTORY) }) {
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
    val allHits = remember(groups) { groups.flatMap { it.hits } }
    val qualities = remember(allHits) {
        val available = allHits.mapNotNullTo(mutableSetOf()) { it.resolution }
        listOf("4K", "Full HD", "720p", "480p").filter { it in available }
    }
    val hits = remember(allHits, vm.sort, vm.seededOnly, vm.resolution) {
        val visible = if (vm.resolution == null) allHits else allHits.filter { it.resolution == vm.resolution }
        visible.ranked(vm.sort, vm.seededOnly)
    }
    val single = vm.tracker
    val issue = groups.singleOrNull()
    if (single?.interactive == true && allHits.isEmpty() && !loading &&
        (issue == null || issue.error.isNotBlank())) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            HeroCard {
                Symbol(Glyph.LANGUAGE, size = 36.dp)
                Text("Open ${single.label}", style = MaterialTheme.typography.headlineSmall)
                if (issue != null) Text(issue.error, style = MaterialTheme.typography.titleMedium)
                Text("Complete any checks on the site, then tap Import results to see the list here.")
                FamilyButton("Open in Torrent", { vm.openSite(single) }, Modifier.fillMaxWidth(), ButtonKind.PRIMARY, Glyph.EXPLORE)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    single.website(vm.searched)?.let { url ->
                        FamilyButton("Open in browser", { browse(url) }, glyph = Glyph.OPEN_IN_NEW)
                    }
                    FamilyButton("Retry", { vm.request(single) }, kind = ButtonKind.TEXT)
                }
            }
            Text("In your browser, share a magnet link with Torrent to choose files.",
                Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val state = when {
        groups.isEmpty() && loading -> Load.Loading
        allHits.isEmpty() && groups.none { it.error.isNotEmpty() } && !loading -> Load.Empty
        else -> Load.Ready(hits, refreshing = loading)
    }
    if (allHits.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                EmptyState(Glyph.SEARCH, "No matches",
                    "Try another source or change your search.", Modifier.verticalScroll(rememberScrollState()),
                    action = "Clear search", onAction = { vm.editSearch(""); focusSearch = true })
            }
        ) { results ->
            LazyColumn(verticalArrangement = Arrangement.spacedBy(UiTokens.rowGap)) {
                if (allHits.isNotEmpty()) item {
                    SwitchRow(RowPlace.Alone, "Seeded only", "${results.size} results", vm.seededOnly) { vm.seededOnly = it }
                }
                if (qualities.isNotEmpty() || vm.resolution != null) item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { FamilyChip("Any quality", vm.resolution == null, { vm.resolution = null }) }
                        items(qualities) { quality ->
                            FamilyChip(quality, vm.resolution == quality, { vm.resolution = quality })
                        }
                    }
                }
                if (results.isEmpty() && allHits.isNotEmpty() && !loading) item {
                    FamilyRow(RowPlace.Alone, "No matches with these filters", "Tap to clear filters") {
                        vm.seededOnly = false
                        vm.resolution = null
                    }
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
