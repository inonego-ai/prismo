package dev.prismo.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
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
import retrofit2.HttpException
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** History list and opened commit of one repository. Outlives both screens. */
internal class HistoryState(refresh: Int) {
    val commits = mutableStateOf<List<Commit>>(emptyList())
    val cursor = mutableStateOf<String?>(null)
    val nextCursor = mutableStateOf<String?>(null)
    val loading = mutableStateOf(false)
    val selected = mutableStateOf<Commit?>(null)
    val selectedFiles = mutableStateOf<Pair<String, CommitFiles>?>(null)
    val collapsed = mutableStateOf<Set<String>>(emptySet())
    val pageError = mutableStateOf<String?>(null)
    val fileError = mutableStateOf<String?>(null)
    val reload = mutableIntStateOf(0)
    val fileReload = mutableIntStateOf(0)
    val pageRequestId = mutableIntStateOf(0)
    val loadedPageRequestId = mutableIntStateOf(-1)
    val loadedRefresh = mutableIntStateOf(refresh)
    val scroll = LazyListState()
    var detailScroll = LazyListState()
        private set

    fun select(commit: Commit?) {
        selected.value = commit
        selectedFiles.value = null
        collapsed.value = emptySet()
        fileError.value = null
        detailScroll = LazyListState()
    }
}

internal fun commitDate(iso: String, today: LocalDate = LocalDate.now()): String =
    runCatching {
        val time = OffsetDateTime.parse(iso).atZoneSameInstant(ZoneId.systemDefault())
        val pattern = if (time.year == today.year) "MM-dd HH:mm" else "yyyy-MM-dd"
        time.format(DateTimeFormatter.ofPattern(pattern))
    }.getOrDefault(iso.take(10))

private val refOrder = listOf("head", "branch", "tag", "remote")
internal fun sortedRefs(commit: Commit): List<CommitRef> =
    commit.refs.sortedBy { refOrder.indexOf(it.kind) }

@Composable
internal fun CommitRefChip(ref: CommitRef, modifier: Modifier = Modifier) {
    val color = when (ref.kind) {
        "head" -> Color(0xFF4EA1FF)
        "tag" -> Color(0xFFE5A33B)
        "branch" -> Color(0xFF5CC689)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        modifier = modifier, shape = RoundedCornerShape(4.dp),
        color = color.copy(alpha = if (ref.kind == "head") 0.22f else 0.08f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.55f))
    ) {
        Text(ref.name, modifier = Modifier.padding(horizontal = 4.dp),
            fontSize = 10.sp, lineHeight = 14.sp, color = color,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CommitRow(commit: Commit, graph: GraphRow, lanes: Int, onClick: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    // Rows touch each other so the graph lines stay continuous.
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = 44.dp)
        .clickable(onClick = onClick).padding(start = 6.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        CommitGraphCell(graph, Modifier.width(graphLaneWidth * lanes).fillMaxHeight())
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f).padding(vertical = 5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val refs = sortedRefs(commit)
                refs.firstOrNull()?.let {
                    CommitRefChip(it, Modifier.widthIn(max = 104.dp))
                    Spacer(Modifier.width(4.dp))
                }
                if (refs.size > 1) {
                    Text("+" + (refs.size - 1), fontSize = 10.sp, color = muted)
                    Spacer(Modifier.width(4.dp))
                }
                Text(commit.subject, modifier = Modifier.weight(1f), fontSize = 13.sp,
                    lineHeight = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (graph.merge) FontWeight.Normal else FontWeight.Medium,
                    color = if (graph.merge) muted else MaterialTheme.colorScheme.onSurface)
            }
            Row {
                Text(commit.author, modifier = Modifier.weight(1f), fontSize = 10.sp,
                    lineHeight = 14.sp, color = muted, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Text(commit.hash.take(7) + "  " + commitDate(commit.date),
                    fontSize = 10.sp, lineHeight = 14.sp, color = muted, maxLines = 1)
            }
        }
    }
}

@Composable
internal fun HistoryPage(api: PrismoAPI, id: String, refresh: Int, history: HistoryState,
                         open: (Commit) -> Unit) {
    var commits by history.commits
    var cursor by history.cursor
    var nextCursor by history.nextCursor
    var loading by history.loading
    var pageError by history.pageError
    var reload by history.reload
    var pageRequestId by history.pageRequestId
    var loadedPageRequestId by history.loadedPageRequestId
    var loadedRefresh by history.loadedRefresh
    LaunchedEffect(api, id, refresh, reload, pageRequestId) {
        if (loadedRefresh == refresh && loadedPageRequestId == pageRequestId) return@LaunchedEffect
        loading = true
        pageError = null
        val requestCursor = requestPageCursor(refresh, loadedRefresh, cursor)
        try {
            val page = api.commits(id, requestCursor)
            page.commits.forEach { requireNotNull(it.parents) { "Invalid history response" } }
            // An unchanged history keeps the loaded pages and the scroll position.
            val unchanged = requestCursor == null &&
                commits.take(page.commits.size) == page.commits
            if (!unchanged) {
                commits = mergePage(commits, page.commits, requestCursor == null)
                nextCursor = page.nextCursor
                cursor = requestCursor
            }
            loadedRefresh = refresh
            loadedPageRequestId = pageRequestId
        } catch (e: CancellationException) { throw e }
        catch (e: HttpException) {
            if (requestCursor != null && e.code() == 404) {
                cursor = null
                pageRequestId++
            }
            else pageError = "커밋 기록을 불러올 수 없습니다."
        } catch (_: Exception) {
            pageError = "커밋 기록을 불러올 수 없습니다."
        } finally {
            loading = false
        }
    }
    val graph = remember(commits) { layoutCommitGraph(commits) }
    val lanes = graph.maxOfOrNull { it.lanes }?.coerceAtMost(MAX_GRAPH_LANES) ?: 0
    Column(Modifier.fillMaxSize()) {
        ErrorText(pageError)
        if (pageError != null && !loading) {
            OutlinedButton(onClick = { reload++ },
                modifier = Modifier.padding(horizontal = 12.dp)) { Text("다시 불러오기") }
        }
        LazyColumn(state = history.scroll) {
            itemsIndexed(commits, key = { _, commit -> commit.hash }) { index, commit ->
                CommitRow(commit, graph[index], lanes) { open(commit) }
            }
            if (nextCursor != null) item {
                OutlinedButton(onClick = {
                    cursor = nextCursor
                    pageRequestId++
                }, enabled = !loading && pageError == null,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Text("더 보기")
                }
            }
            if (loading) item {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}
