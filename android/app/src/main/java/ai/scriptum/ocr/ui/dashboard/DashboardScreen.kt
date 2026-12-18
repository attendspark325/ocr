package ai.scriptum.ocr.ui.dashboard

import ai.scriptum.ocr.data.local.CachedDocumentEntity
import ai.scriptum.ocr.data.local.PendingUploadEntity
import ai.scriptum.ocr.data.local.UploadState
import ai.scriptum.ocr.data.remote.dto.OverviewResponse
import ai.scriptum.ocr.data.repo.AuthRepository
import ai.scriptum.ocr.data.repo.DocumentRepository
import ai.scriptum.ocr.data.repo.OverviewRepository
import ai.scriptum.ocr.data.repo.UploadRepository
import ai.scriptum.ocr.ui.components.ConfidenceBadge
import ai.scriptum.ocr.ui.components.EmptyState
import ai.scriptum.ocr.ui.components.SectionCard
import ai.scriptum.ocr.ui.components.StatusPill
import ai.scriptum.ocr.ui.components.formatBytes
import ai.scriptum.ocr.ui.components.prettyDate
import ai.scriptum.ocr.ui.components.stageColor
import ai.scriptum.ocr.ui.navigation.LocalExpandedLayout
import ai.scriptum.ocr.ui.navigation.Nav
import ai.scriptum.ocr.ui.navigation.Route
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DynamicFeed
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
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
class DashboardViewModel @Inject constructor(
    private val overviewRepo: OverviewRepository,
    private val documents: DocumentRepository,
    uploads: UploadRepository,
    auth: AuthRepository,
) : ViewModel() {
    val overview = overviewRepo.overview
    val session = auth.session
    val recent = documents.observeDocuments().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val queue = uploads.observeQueue().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val _refreshing = MutableStateFlow(false)
    val refreshing = _refreshing.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    fun refresh() = viewModelScope.launch {
        _refreshing.value = true
        val a = overviewRepo.refresh()
        documents.refresh()
        _error.value = a.exceptionOrNull()?.message
        _refreshing.value = false
    }
}

private data class QuickAction(val label: String, val icon: ImageVector, val route: Route)

private val actions = listOf(
    QuickAction("Scan document", Icons.Default.CameraAlt, Route.Camera("GENERAL")),
    QuickAction("Handwriting", Icons.Default.Brush, Route.Camera("HANDWRITING")),
    QuickAction("Upload files", Icons.Default.FileUpload, Route.Import("GENERAL")),
    QuickAction("Batch upload", Icons.Default.DynamicFeed, Route.Import("BATCH")),
    QuickAction("Scan a book", Icons.AutoMirrored.Filled.MenuBook, Route.Camera("LIBRARY")),
    QuickAction("Answer sheets", Icons.Default.School, Route.Exams),
    QuickAction("Downloads", Icons.Default.Download, Route.Downloads),
    QuickAction("Settings", Icons.Default.Settings, Route.Settings),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(nav: Nav, vm: DashboardViewModel = hiltViewModel()) {
    val overview by vm.overview.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    val queue by vm.queue.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val session by vm.session.collectAsStateWithLifecycle()
    val expanded = LocalExpandedLayout.current
    LaunchedEffect(Unit) { vm.refresh() }

    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = {
                    Column {
                        Text("Hello, ${session?.user?.name?.substringBefore(' ') ?: "there"}")
                        overview?.organization?.name?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                },
                actions = { IconButton(onClick = { nav.go(Route.Settings) }) { Icon(Icons.Default.Settings, "Settings") } },
                scrollBehavior = scroll,
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { nav.go(Route.Camera("GENERAL")) }, icon = { Icon(Icons.Default.CameraAlt, null) }, text = { Text("Scan") })
        },
    ) { padding ->
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = { vm.refresh() }, modifier = Modifier.padding(padding).fillMaxSize()) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(if (expanded) 150.dp else 96.dp),
                contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) { UsageCard(overview, error) }
                items(if (session?.user?.isGuest == true) actions.filter { it.route != Route.Exams && it.route != Route.Camera("LIBRARY") } else actions) { a -> ActionTile(a) { nav.go(a.route) } }
                val active = queue.filter { it.state != UploadState.DONE && it.state != UploadState.CANCELLED }
                if (active.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { QueueCard(active) { nav.go(Route.Processing(it)) } }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text("Recent documents", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                }
                if (recent.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        EmptyState("No documents yet", "Scan or upload a document to see recognized text here.", Icons.Default.Description, "Scan now", { nav.go(Route.Camera("GENERAL")) })
                    }
                } else {
                    items(recent.take(8), span = { GridItemSpan(if (expanded) 2 else maxLineSpan) }) { d -> RecentDocRow(d) { nav.go(Route.DocumentDetail(d.id)) } }
                }
            }
        }
    }
}

@Composable
private fun UsageCard(o: OverviewResponse?, error: String?) {
    SectionCard {
        if (o == null) {
            Text(error ?: "Loading workspace usage…", style = MaterialTheme.typography.bodyMedium, color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            return@SectionCard
        }
        val org = o.organization
        val plan = o.plans.firstOrNull { it.id == org.planId }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${org.pagesUsed} / ${org.pageQuota} pages this month", style = MaterialTheme.typography.titleMedium)
                Text("${plan?.name ?: org.planId} plan · ${org.workspaceMode.replaceFirstChar { it.uppercase() }} workspace", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(10.dp))
        LinearProgressIndicator(progress = { if (org.pageQuota > 0) org.pagesUsed.toFloat() / org.pageQuota else 0f }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Stat("Documents", o.overview.totalDocuments.toString())
            Stat("Pages", o.overview.totalPages.toString())
            Stat("Avg. conf.", if (o.overview.completedJobs > 0) "${(o.overview.averageConfidence * 100).toInt()}%" else "—")
            Stat("Storage", formatBytes(o.overview.storageUsedBytes))
        }
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ActionTile(a: QuickAction, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)),
        modifier = Modifier.height(96.dp),
    ) {
        Column(Modifier.fillMaxSize().padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(a.icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
            Spacer(Modifier.height(8.dp))
            Text(a.label, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun QueueCard(items: List<PendingUploadEntity>, onOpen: (String) -> Unit) {
    SectionCard(title = "Processing queue") {
        items.take(4).forEach { q ->
            Column(Modifier.fillMaxWidth().clickable { onOpen(q.localId) }.padding(vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(q.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    StatusPill(q.state.name, stageColor(q.state.name))
                }
                q.stageMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (q.state == UploadState.UPLOADING || q.state == UploadState.PROCESSING) {
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(progress = { q.progress / 100f }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun RecentDocRow(d: CachedDocumentEntity, onClick: () -> Unit) {
    Card(onClick = onClick, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Description, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(d.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                Text(
                    "${d.totalPages} page(s) · ${d.primaryLanguage} · ${prettyDate(d.createdAt)}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                )
            }
            Spacer(Modifier.width(8.dp))
            if (d.status == "COMPLETED") ConfidenceBadge(d.averageConfidence) else StatusPill(d.status, stageColor(d.status))
        }
    }
}
