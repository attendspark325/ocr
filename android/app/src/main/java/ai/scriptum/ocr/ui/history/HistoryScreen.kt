package ai.scriptum.ocr.ui.history

import ai.scriptum.ocr.data.local.CachedDocumentEntity
import ai.scriptum.ocr.data.local.LocalOcrDao
import ai.scriptum.ocr.data.local.PendingUploadEntity
import ai.scriptum.ocr.data.local.UploadState
import ai.scriptum.ocr.data.repo.DocumentRepository
import ai.scriptum.ocr.data.repo.UploadRepository
import ai.scriptum.ocr.ui.components.AppTopBar
import ai.scriptum.ocr.ui.components.ConfidenceBadge
import ai.scriptum.ocr.ui.components.EmptyState
import ai.scriptum.ocr.ui.components.StatusPill
import ai.scriptum.ocr.ui.components.prettyDate
import ai.scriptum.ocr.ui.components.prettyMillis
import ai.scriptum.ocr.ui.components.stageColor
import ai.scriptum.ocr.ui.navigation.Nav
import ai.scriptum.ocr.ui.navigation.Route
import ai.scriptum.ocr.ui.theme.SuccessGreen
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val documents: DocumentRepository,
    private val uploads: UploadRepository,
    localOcr: LocalOcrDao,
) : ViewModel() {
    val docs = documents.observeDocuments().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val queue = uploads.observeQueue().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val local = localOcr.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val _refreshing = MutableStateFlow(false)
    val refreshing = _refreshing.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    fun refresh() = viewModelScope.launch {
        _refreshing.value = true
        documents.refresh().onFailure { _error.value = "Offline copy shown · ${it.message}" }.onSuccess { _error.value = null }
        _refreshing.value = false
    }
    fun retry(id: String) = viewModelScope.launch { uploads.retry(id) }
    fun remove(id: String) = viewModelScope.launch { uploads.remove(id) }
    fun retryAll() = viewModelScope.launch { uploads.retryAllFailed() }
    fun clearDone() = viewModelScope.launch { uploads.clearCompleted() }
}

@Composable
fun HistoryScreen(nav: Nav, vm: HistoryViewModel = hiltViewModel()) {
    val docs by vm.docs.collectAsStateWithLifecycle()
    val queue by vm.queue.collectAsStateWithLifecycle()
    val local by vm.local.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { vm.refresh() }

    Scaffold(topBar = { AppTopBar("Processing history") }) { padding ->
        Column(Modifier.padding(padding)) {
            PrimaryTabRow(tab) {
                Tab(tab == 0, { tab = 0 }, text = { Text("Documents (${docs.size})") })
                Tab(tab == 1, { tab = 1 }, text = { Text("Queue (${queue.count { it.state != UploadState.DONE }})") })
                Tab(tab == 2, { tab = 2 }, text = { Text("On-device (${local.size})") })
            }
            PullToRefreshBox(refreshing, { vm.refresh() }, Modifier.fillMaxSize()) {
                LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
                    when (tab) {
                        0 -> {
                            item {
                                OutlinedTextField(query, { query = it }, placeholder = { Text("Filter by name or language") }, leadingIcon = { Icon(Icons.Default.Search, null) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                                    listOf(null to "All", "COMPLETED" to "Completed", "FAILED" to "Failed").forEach { (s, l) -> FilterChip(status == s, { status = s }, label = { Text(l) }) }
                                }
                                error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp)) }
                            }
                            val filtered = docs.filter { d ->
                                (status == null || d.status == status || (status == "FAILED" && d.status == "CANCELLED")) &&
                                    (query.isBlank() || d.fileName.contains(query, true) || d.primaryLanguage.contains(query, true))
                            }
                            if (filtered.isEmpty()) item { EmptyState("No documents", "Your OCR history will appear here and stays available offline.", Icons.Default.History) }
                            items(filtered, key = { it.id }) { d -> DocRow(d) { nav.go(Route.DocumentDetail(d.id)) } }
                        }
                        1 -> {
                            item {
                                Row {
                                    TextButton(onClick = { vm.retryAll() }) { Text("Retry all failed") }
                                    TextButton(onClick = { vm.clearDone() }) { Text("Clear completed") }
                                }
                            }
                            if (queue.isEmpty()) item { EmptyState("Queue is empty", "Uploads made while offline wait here and sync automatically.") }
                            items(queue, key = { it.localId }) { q -> QueueRow(q, { nav.go(Route.Processing(q.localId)) }, { vm.retry(q.localId) }, { vm.remove(q.localId) }) }
                        }
                        else -> {
                            if (local.isEmpty()) item { EmptyState("No on-device results", "Quick offline OCR results are saved here (encrypted on this device).") }
                            items(local, key = { it.id }) { l ->
                                Card(onClick = { nav.go(Route.OnDeviceResult(l.id)) }) {
                                    ListItem(
                                        headlineContent = { Text(l.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        supportingContent = { Text("${l.script} · ${prettyMillis(l.createdAt)} · ${l.text.take(80)}", maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                        trailingContent = { StatusPill("Offline", SuccessGreen) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DocRow(d: CachedDocumentEntity, onClick: () -> Unit) {
    Card(onClick = onClick) {
        ListItem(
            headlineContent = { Text(d.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            supportingContent = {
                Column {
                    Text("${d.totalPages} page(s) · ${d.primaryLanguage} · ${d.ocrProfile} · ${prettyDate(d.createdAt)}", maxLines = 1)
                    if (d.pendingTextSync) Text("Edits waiting to sync", color = MaterialTheme.colorScheme.tertiary)
                    d.error?.let { Text(it, color = MaterialTheme.colorScheme.error, maxLines = 2) }
                }
            },
            trailingContent = { if (d.status == "COMPLETED") ConfidenceBadge(d.averageConfidence) else StatusPill(d.status, stageColor(d.status)) },
        )
    }
}

@Composable
private fun QueueRow(q: PendingUploadEntity, onOpen: () -> Unit, onRetry: () -> Unit, onRemove: () -> Unit) {
    Card(onClick = onOpen) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(q.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    Text("${q.kind.name.lowercase()} · ${q.paths.size} file(s) · ${prettyMillis(q.createdAt)} · attempt ${q.attempts}", style = MaterialTheme.typography.bodySmall)
                }
                StatusPill(q.state.name, stageColor(q.state.name))
                if (q.state == UploadState.FAILED || q.state == UploadState.CANCELLED) IconButton(onClick = onRetry) { Icon(Icons.Default.Refresh, "Retry") }
                IconButton(onClick = onRemove) { Icon(Icons.Default.Close, "Remove from queue") }
            }
            (q.lastError ?: q.stageMessage)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (q.state == UploadState.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }
            if (q.state == UploadState.UPLOADING || q.state == UploadState.PROCESSING) LinearProgressIndicator(progress = { q.progress / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        }
    }
}
