package dev.dkurocl.torrent

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.unit.dp
import ua.olex.family.*

private val video = setOf("mkv", "mp4", "avi", "webm", "mov", "m4v", "ts", "m2ts")
private val subtitles = setOf("srt", "ass", "ssa", "sub", "vtt", "sup", "idx")

internal fun List<Entry>.mediaFiles(includeSubtitles: Boolean): Set<Int> =
    filter { file ->
        val extension = file.path.substringAfterLast('.', "").lowercase()
        extension in video || (includeSubtitles && extension in subtitles)
    }.mapTo(mutableSetOf()) { it.index }

internal fun List<Entry>.matching(text: String): List<Entry> =
    if (text.isBlank()) this else filter { it.path.contains(text.trim(), ignoreCase = true) }

@Composable internal fun AddPane(vm: TorrentModel, pickFile: () -> Unit, pickFolder: () -> Unit, start: () -> Unit) {
    val draft = vm.draft
    if (draft == null) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(value = vm.source, onValueChange = { vm.source = it }, label = { Text("Magnet or torrent URL") },
                enabled = !vm.inspecting, modifier = Modifier.fillMaxWidth(), maxLines = 3)
            FamilyButton("Show files", { vm.inspect(vm.source) }, Modifier.fillMaxWidth(), ButtonKind.PRIMARY,
                Glyph.LINK, enabled = vm.source.isNotBlank(), busy = vm.inspecting)
            FamilyButton("Open .torrent file", pickFile, Modifier.fillMaxWidth(), glyph = Glyph.FOLDER_OPEN, enabled = !vm.inspecting)
        }
        return
    }
    val files = draft.entries
    val all = remember(draft) { files.mapTo(mutableSetOf()) { it.index } }
    val videos = remember(draft) { files.mediaFiles(false) }
    val withSubs = remember(draft) { files.mediaFiles(true) }
    var filter by rememberSaveable(draft.name) { mutableStateOf("") }
    val visible = remember(draft, filter) { files.matching(filter) }
    val matching = remember(visible) { visible.mapTo(mutableSetOf()) { it.index } }
    val selected = vm.selected
    val selectedBytes = remember(draft, selected) { files.sumOf { if (it.index in selected) it.size else 0L } }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(UiTokens.rowGap)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(draft.name, style = MaterialTheme.typography.titleLarge)
                    ConnectedChoice(Category.entries.map { it.name }, vm.category.ordinal, { vm.category = Category.entries[it] })
                    FamilyRow(RowPlace.Alone, "Save finished files to",
                        vm.folders[vm.category]?.takeIf { it.isNotBlank() }?.let(::folderLabel) ?: "Choose folder",
                        leading = { EntryIcon(Glyph.FOLDER) }, onClick = pickFolder)
                    Text("${selected.size} of ${files.size} selected", style = MaterialTheme.typography.titleSmall)
                    if (files.size > 1) {
                        OutlinedTextField(filter, { filter = it }, Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text("Filter files or folders") }, leadingIcon = { Symbol(Glyph.SEARCH) },
                            trailingIcon = if (filter.isNotEmpty()) {
                                { HeaderAction(Glyph.CLOSE, "Clear filter", { filter = "" }) }
                            } else null)
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (filter.isNotBlank()) item {
                            val marked = selected.containsAll(matching)
                            FamilyButton(when {
                                matching.isEmpty() -> "No matches"
                                marked -> "Clear matches"
                                else -> "Select ${matching.size} matches"
                            }, { vm.selected = if (marked) selected - matching else selected + matching },
                                enabled = matching.isNotEmpty())
                        }
                        item { FamilyButton(if (vm.selected == all) "Clear" else "Select all",
                            { vm.selected = if (vm.selected == all) emptySet() else all }) }
                        if (videos.isNotEmpty() && videos != all) {
                            item { FamilyButton("Video only", { vm.selected = videos }) }
                            if (videos != withSubs) item { FamilyButton("Video + subs", { vm.selected = withSubs }) }
                        }
                    }
                }
            }
            itemsIndexed(visible, key = { _, e -> e.index }) { i, e ->
                val checked = e.index in vm.selected
                FamilyRow(RowPlace(i == 0, i == visible.lastIndex), e.path.substringAfterLast('/'),
                    listOf(e.path.substringBeforeLast('/', ""), amount(e.size)).filter(String::isNotEmpty).joinToString(" · "),
                    leading = { Checkbox(checked, null) }, highlighted = checked, toggle = checked) {
                    vm.selected = if (checked) vm.selected - e.index else vm.selected + e.index
                }
            }
        }
        FamilyButton("Download · ${amount(selectedBytes)}", start, Modifier.fillMaxWidth().padding(top = 8.dp),
            ButtonKind.PRIMARY, Glyph.DOWNLOAD, enabled = vm.selected.isNotEmpty() && !vm.folders[vm.category].isNullOrEmpty(),
            busy = vm.submitting)
    }
}
