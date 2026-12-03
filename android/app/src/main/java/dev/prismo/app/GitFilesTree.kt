package dev.prismo.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import retrofit2.HttpException

internal sealed interface FileTreeRow {
    val level: Int
    val key: String

    data class Entry(
        val item: TreeEntry, val label: String, override val level: Int
    ) : FileTreeRow {
        override val key get() = "entry:" + item.path
    }

    data class Loading(val folder: String, override val level: Int) : FileTreeRow {
        override val key get() = "loading:" + folder
    }

    data class LoadMore(val folder: String, override val level: Int) : FileTreeRow {
        override val key get() = "more:" + folder
    }
}

internal fun fileRows(
    pages: Map<String, List<TreeEntry>>,
    cursors: Map<String, String?>,
    expanded: Set<String>
): List<FileTreeRow> {
    val output = mutableListOf<FileTreeRow>()
    fun visit(folder: String, level: Int) {
        for (entry in pages[folder].orEmpty()) {
            var deepest = entry
            val names = mutableListOf(entry.name)
            if (entry.directory) {
                while (deepest.path in expanded) {
                    val children = pages[deepest.path] ?: break
                    if (cursors[deepest.path] != null || children.size != 1) break
                    val next = children.single()
                    if (!next.directory || next.path !in expanded
                        || !pages.containsKey(next.path)) break
                    deepest = next
                    names += next.name
                }
            }
            output += FileTreeRow.Entry(
                entry, if (entry.directory) compactFolderLabel(names) else entry.name, level
            )
            if (entry.directory && entry.path in expanded) {
                if (pages.containsKey(deepest.path)) visit(deepest.path, level + 1)
                else output += FileTreeRow.Loading(deepest.path, level + 1)
            }
        }
        if (cursors[folder] != null) output += FileTreeRow.LoadMore(folder, level)
    }
    visit("", 0)
    return output
}

/** The root and every expanded folder reachable through the loaded listings, parents first. */
internal fun openFolders(pages: Map<String, List<TreeEntry>>, expanded: Set<String>): List<String> {
    val output = mutableListOf("")
    var index = 0
    while (index < output.size) {
        pages[output[index++]]?.forEach {
            if (it.directory && it.path in expanded) output += it.path
        }
    }
    return output
}

/** Reads a folder from its first page until it holds at least `count` entries or ends. */
internal suspend fun PrismoAPI.listing(id: String, folder: String, count: Int): TreeList {
    var page = tree(id, folder)
    var entries = page.entries
    while (entries.size < count) {
        val cursor = page.nextCursor ?: break
        page = tree(id, folder, cursor)
        entries = entries + page.entries
    }
    return TreeList(entries, page.nextCursor)
}

/** Loaded listings of one repository. A refresh replaces them as they are read again. */
internal class FileTreeState {
    val pages = mutableStateMapOf<String, List<TreeEntry>>()
    val cursors = mutableStateMapOf<String, String?>()
    /** The refresh during which each folder was last read. */
    val revisions = mutableStateMapOf<String, Int>()
}

@Composable
internal fun GitFilesTree(
    api: PrismoAPI,
    id: String,
    refresh: Int,
    state: FileTreeState,
    scroll: LazyListState,
    expanded: List<String>,
    onToggle: (String) -> Unit,
    open: (String) -> Unit
) {
    val pages = state.pages
    val cursors = state.cursors
    val failedFolders = remember(api, id, refresh) { mutableStateMapOf<String, Boolean>() }
    val loadingFolders = remember(api, id, refresh) { mutableStateMapOf<String, Boolean>() }
    val scope = rememberCoroutineScope()
    val requestJob = remember(api, id, refresh) { SupervisorJob(scope.coroutineContext[Job]) }
    DisposableEffect(requestJob) {
        onDispose { requestJob.cancel() }
    }
    val concurrency = remember(id, refresh) { Semaphore(4) }

    fun loadFolder(folder: String, more: Boolean = false) {
        val current = state.revisions[folder] == refresh
        if (loadingFolders.containsKey(folder) || (!more && current)) return
        if (more && cursors[folder] == null) return
        loadingFolders[folder] = true
        scope.launch(requestJob) {
            try {
                concurrency.withPermit {
                    val shown = pages[folder].orEmpty()
                    // Read as far as the list already reached, so its position holds.
                    val wanted = if (more) shown.size + 1 else shown.size
                    val loaded = if (more && current) {
                        try {
                            val page = api.tree(id, folder, cursors[folder])
                            TreeList(shown + page.entries, page.nextCursor)
                        } catch (exception: HttpException) {
                            if (exception.code() != 410) throw exception
                            api.listing(id, folder, wanted)
                        }
                    } else api.listing(id, folder, wanted)
                    pages[folder] = loaded.entries
                    cursors[folder] = loaded.nextCursor
                    state.revisions[folder] = refresh
                }
                failedFolders.remove(folder)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                failedFolders[folder] = true
            } finally {
                loadingFolders.remove(folder)
            }
        }
    }

    val expandedSet = expanded.toSet()
    val rows = fileRows(pages, cursors, expandedSet)
    val folders = openFolders(pages, expandedSet)
    // A cached folder is read again only after its parent confirms it still exists.
    val due = folders.filter {
        state.revisions[it] != refresh && !failedFolders.containsKey(it) &&
            (it.isEmpty() || !pages.containsKey(it) ||
                state.revisions[it.substringBeforeLast('/', "")] == refresh)
    }
    val failed = folders.filter { failedFolders.containsKey(it) }

    LaunchedEffect(api, id, refresh, due) {
        due.forEach { loadFolder(it) }
    }
    Column(Modifier.fillMaxSize()) {
        Text("파일 탐색기", style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
        if (failed.isNotEmpty()) {
            Text("일부 폴더를 불러오지 못했습니다.",
                modifier = Modifier.padding(horizontal = 12.dp),
                color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            TextButton(onClick = {
                failed.forEach {
                    failedFolders.remove(it)
                    loadFolder(it, more = state.revisions[it] == refresh)
                }
            }) { Text("다시 시도") }
        }
        if (loadingFolders.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(state = scroll, contentPadding = PaddingValues(bottom = 20.dp)) {
            if (!pages.containsKey("") && !failedFolders.containsKey("")) item {
                Row(Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("PC에서 파일 목록을 불러오는 중…", fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(rows, key = { it.key }) { row ->
                val entry = (row as? FileTreeRow.Entry)?.item
                val isFolder = entry?.directory == true
                val name = when (row) {
                    is FileTreeRow.Entry -> row.label
                    is FileTreeRow.Loading ->
                        if (failedFolders.containsKey(row.folder)) "불러오기 실패 · 다시 시도"
                        else "읽는 중…"
                    is FileTreeRow.LoadMore -> "더 보기"
                }
                Row(Modifier.fillMaxWidth()
                    .clickable(enabled = (row !is FileTreeRow.Loading
                        || failedFolders.containsKey(row.folder))
                        && !(row is FileTreeRow.LoadMore && loadingFolders.containsKey(row.folder))) {
                        when (row) {
                            is FileTreeRow.Entry ->
                                if (row.item.directory) onToggle(row.item.path)
                                else open(row.item.path)
                            is FileTreeRow.LoadMore -> loadFolder(row.folder, more = true)
                            is FileTreeRow.Loading -> {
                                if (failedFolders.containsKey(row.folder)) {
                                    failedFolders.remove(row.folder)
                                    loadFolder(row.folder)
                                }
                            }
                        }
                    }
                    .padding(start = treeIndent(row.level), end = 12.dp)
                    .heightIn(min = 38.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (isFolder) {
                        val expandedFolder = requireNotNull(entry).path in expandedSet
                        Icon(if (expandedFolder) Icons.Outlined.ExpandMore
                            else Icons.Outlined.ChevronRight,
                            contentDescription = null, modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Icon(if (expandedFolder) Icons.Outlined.FolderOpen
                            else Icons.Outlined.Folder,
                            contentDescription = null, modifier = Modifier.size(18.dp),
                            tint = Color(0xFFD3A85F))
                    } else {
                        Spacer(Modifier.width(16.dp))
                        if (entry != null) {
                            Icon(gitFileIcon(entry.name), contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else Spacer(Modifier.width(18.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(name, modifier = Modifier.weight(1f), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, fontSize = 13.sp,
                        fontWeight = if (isFolder) FontWeight.Medium else FontWeight.Normal,
                        color = if (row is FileTreeRow.LoadMore) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface)
                }
            }
            if (rows.isEmpty() && pages.containsKey("") &&
                loadingFolders.isEmpty() && failed.isEmpty()) item {
                Text("파일이 없습니다.", modifier = Modifier.padding(16.dp),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
