package dev.prismo.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException

private const val BODY_PREVIEW_LINES = 6

@Composable
private fun CommitHeader(commit: Commit, body: String) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var expanded by rememberSaveable(commit.hash) { mutableStateOf(false) }
    var overflowing by remember(commit.hash, body) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text(commit.subject, fontSize = 16.sp, lineHeight = 21.sp,
            fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(commit.author + "  •  " + commitDate(commit.date) + "  •  " + commit.hash.take(8),
            fontSize = 11.sp, color = muted)
        val refs = sortedRefs(commit)
        if (refs.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                refs.forEach { CommitRefChip(it) }
            }
        }
        if (body.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                    Text(body, fontSize = 12.sp, lineHeight = 17.sp,
                        maxLines = if (expanded) Int.MAX_VALUE else BODY_PREVIEW_LINES,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { if (!expanded) overflowing = it.hasVisualOverflow })
                    if (overflowing || expanded) {
                        Text(if (expanded) "접기" else "더 보기", fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { expanded = !expanded }
                                .padding(top = 6.dp))
                    }
                }
            }
        }
    }
    HorizontalDivider()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CommitDetailPage(
    api: PrismoAPI, id: String, commit: Commit, refresh: Int, history: HistoryState,
    onBack: () -> Unit, open: (String, Boolean) -> Unit
) {
    var selectedFiles by history.selectedFiles
    var fileError by history.fileError
    var fileReload by history.fileReload
    var collapsed by history.collapsed
    // A commit never changes, so only a missing listing is requested again.
    LaunchedEffect(api, id, commit.hash, refresh, fileReload) {
        if (selectedFiles?.first == commit.hash) return@LaunchedEffect
        fileError = null
        try {
            val listing = api.commitFiles(id, commit.hash)
            requireNotNull(listing.changes) { "Invalid commit files response" }
            selectedFiles = commit.hash to listing
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            fileError = "커밋 파일을 불러올 수 없습니다."
        }
    }
    val files = selectedFiles?.takeIf { it.first == commit.hash }?.second
    val changes = remember(files) {
        files?.changes.orEmpty().map { Change(it.path, it.previousPath, null, it.kind) }
    }
    val rows = remember(changes, collapsed) { changeLines(changes, collapsed) }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(commit.hash.take(8)) },
            navigationIcon = { TextButton(onClick = onBack) { Text("‹") } }
        )
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), state = history.detailScroll,
            contentPadding = PaddingValues(bottom = 20.dp)) {
            item(key = "header") { CommitHeader(commit, files?.body.orEmpty()) }
            if (files == null) item(key = "pending") {
                if (fileError == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else Column {
                    ErrorText(fileError)
                    OutlinedButton(onClick = { fileReload++ },
                        modifier = Modifier.padding(horizontal = 14.dp)) { Text("다시 불러오기") }
                }
            } else {
                item(key = "count") {
                    Text("변경 파일 " + changes.size + "개", fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                }
                items(rows, key = { (if (it.directory) "folder:" else "file:") + it.path }) { line ->
                    val kind = line.change?.workingKind
                    ChangeTreeRow(line, expanded = line.path !in collapsed,
                        label = kind?.let(::changeKindLabel)) {
                        if (!line.directory) open(line.path, kind == "deleted")
                        else collapsed = if (line.path in collapsed) collapsed - line.path
                            else collapsed + line.path
                    }
                }
            }
        }
    }
}
