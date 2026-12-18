package ai.scriptum.ocr.ui.document

import ai.scriptum.ocr.core.network.BaseUrlInterceptor
import ai.scriptum.ocr.data.remote.dto.CreateBookRequest
import ai.scriptum.ocr.data.remote.dto.DocumentPage
import ai.scriptum.ocr.data.remote.dto.OcrDocument
import ai.scriptum.ocr.data.remote.dto.TextRegion
import ai.scriptum.ocr.data.repo.DocumentRepository
import ai.scriptum.ocr.data.repo.LibraryRepository
import ai.scriptum.ocr.ui.components.AppTopBar
import ai.scriptum.ocr.ui.components.ConfidenceBadge
import ai.scriptum.ocr.ui.components.EmptyState
import ai.scriptum.ocr.ui.components.ErrorState
import ai.scriptum.ocr.ui.components.LoadingState
import ai.scriptum.ocr.ui.components.SectionCard
import ai.scriptum.ocr.ui.components.StatusPill
import ai.scriptum.ocr.ui.components.formatBytes
import ai.scriptum.ocr.ui.components.prettyDate
import ai.scriptum.ocr.ui.components.stageColor
import ai.scriptum.ocr.ui.navigation.LocalExpandedLayout
import ai.scriptum.ocr.ui.navigation.Nav
import ai.scriptum.ocr.ui.navigation.Route
import ai.scriptum.ocr.ui.theme.MonoStyle
import ai.scriptum.ocr.ui.theme.WarningAmber
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import coil3.compose.SubcomposeAsyncImage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class DocumentViewModel @Inject constructor(
    private val repo: DocumentRepository,
    private val library: LibraryRepository,
) : ViewModel() {
    private var docFlow: StateFlow<OcrDocument?>? = null
    private val _loading = MutableStateFlow(false)
    val loading = _loading.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    fun doc(id: String): StateFlow<OcrDocument?> =
        docFlow ?: repo.observeDocument(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null).also { docFlow = it; refresh(id) }

    fun refresh(id: String) = viewModelScope.launch {
        _loading.value = true
        repo.fetch(id).onFailure { _error.value = it.message }.onSuccess { _error.value = null }
        _loading.value = false
    }

    fun delete(id: String, then: () -> Unit) = viewModelScope.launch {
        repo.delete(id).onSuccess { then() }.onFailure { _message.value = it.message }
    }

    fun addToLibrary(doc: OcrDocument, title: String, author: String, onDone: (String) -> Unit) = viewModelScope.launch {
        library.createFromDocument(doc.id, CreateBookRequest(title = title.ifBlank { null }, author = author.ifBlank { null }))
            .onSuccess { onDone(it.id) }.onFailure { _message.value = it.message }
    }

    fun saveText(docId: String, page: Int, text: String, onDone: () -> Unit) = viewModelScope.launch {
        repo.updatePageText(docId, page, text)
            .onSuccess { _message.value = "Saved and synced"; onDone() }
            .onFailure { _message.value = "Saved on this device. It will sync when the server is reachable."; onDone() }
    }

    fun clearMessage() { _message.value = null }
}

@Composable
private fun rememberDoc(vm: DocumentViewModel, docId: String): OcrDocument? {
    val flow = remember(docId) { vm.doc(docId) }
    val d by flow.collectAsStateWithLifecycle()
    return d
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DocumentDetailScreen(nav: Nav, docId: String, vm: DocumentViewModel = hiltViewModel()) {
    val doc = rememberDoc(vm, docId)
    val loading by vm.loading.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    var confirmDelete by remember { mutableStateOf(false) }
    var showBookDialog by remember { mutableStateOf(false) }
    var pageIndex by rememberSaveable { mutableIntStateOf(0) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); vm.clearMessage() } }

    Scaffold(
        topBar = {
            AppTopBar(doc?.fileName ?: "Document", onBack = { nav.back() }, subtitle = doc?.let { "${it.totalPages} page(s) · ${it.primaryLanguage}" }) {
                IconButton(onClick = { vm.refresh(docId) }) { Icon(Icons.Default.Refresh, "Refresh") }
                if (doc?.isCompleted == true) {
                    IconButton(onClick = {
                        val text = doc.pages.joinToString("\n\n") { it.rawText }
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }, "Share text"))
                    }) { Icon(Icons.Default.Share, "Share text") }
                }
                IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "Delete document") }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        when {
            doc == null && loading -> LoadingState(modifier = Modifier.padding(padding))
            doc == null -> ErrorState(error ?: "Document not available offline.", { vm.refresh(docId) }, Modifier.padding(padding))
            !doc.isCompleted -> Column(Modifier.padding(padding).padding(16.dp)) {
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Status", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        StatusPill(doc.status, stageColor(doc.status))
                    }
                    doc.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
                    if (!doc.isTerminal) Text("Processing on the server (${doc.progress}%). Pull to refresh.", modifier = Modifier.padding(top = 8.dp))
                }
            }
            else -> {
                val page = doc.pages.getOrNull(pageIndex) ?: doc.pages.firstOrNull()
                LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item {
                        SectionCard {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                ConfidenceBadge(doc.averageConfidence)
                                StatusPill(doc.ocrProfile.replaceFirstChar { it.uppercase() }, MaterialTheme.colorScheme.primary)
                                if (doc.handwritingPercentage > 0) StatusPill("${doc.handwritingPercentage.toInt()}% handwriting", WarningAmber)
                                doc.scriptsDetected.forEach { StatusPill(it, MaterialTheme.colorScheme.secondary) }
                            }
                            doc.summary?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 10.dp)) }
                            Text("${formatBytes(doc.fileSize)} · ${prettyDate(doc.createdAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                    item {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AssistChip({ page?.let { nav.go(Route.TextEditor(doc.id, it.pageNumber)) } }, { Text("Edit text") }, leadingIcon = { Icon(Icons.Default.Edit, null) })
                            AssistChip({ nav.go(Route.DocumentPreview(doc.id, page?.pageNumber ?: 1)) }, { Text("Preview") }, leadingIcon = { Icon(Icons.Default.Image, null) })
                            AssistChip({ nav.go(Route.Handwriting(doc.id)) }, { Text("Handwriting") }, leadingIcon = { Icon(Icons.Default.Brush, null) })
                            AssistChip({ nav.go(Route.ExportStudio(doc.id)) }, { Text("Export") }, leadingIcon = { Icon(Icons.Default.FileDownload, null) })
                            AssistChip({ showBookDialog = true }, { Text("Add to library") }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.MenuBook, null) })
                        }
                    }
                    if (doc.pages.size > 1) item {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            doc.pages.forEachIndexed { i, p -> FilterChip(i == pageIndex, { pageIndex = i }, label = { Text("Page ${p.pageNumber}") }) }
                        }
                    }
                    if (page != null) {
                        item {
                            PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 0.dp) {
                                listOf("Text", "Regions (${page.regions.size})", "Tables (${page.tables.size})", "Math (${page.equations.size})", "Ambiguities (${page.characterDisambiguations.size})")
                                    .forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t) }) }
                            }
                        }
                        item { PageTab(page, tab) }
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete document?") },
            text = { Text("This removes the document and its OCR results from the server and this device.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; vm.delete(docId) { nav.back() } }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
    if (showBookDialog && doc != null) {
        var t by remember { mutableStateOf(doc.bookMetadata?.title ?: doc.fileName.substringBeforeLast('.')) }
        var a by remember { mutableStateOf(doc.bookMetadata?.author ?: "") }
        AlertDialog(
            onDismissRequest = { showBookDialog = false },
            title = { Text("Add to library") },
            text = {
                Column {
                    OutlinedTextField(t, { t = it }, label = { Text("Title") }, singleLine = true)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(a, { a = it }, label = { Text("Author") }, singleLine = true)
                }
            },
            confirmButton = { TextButton(onClick = { showBookDialog = false; vm.addToLibrary(doc, t, a) { nav.go(Route.BookDetail(it)) } }) { Text("Add") } },
            dismissButton = { TextButton(onClick = { showBookDialog = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PageTab(page: DocumentPage, tab: Int) {
    when (tab) {
        0 -> SectionCard {
            if (page.rawText.isBlank()) Text("No text was recognised on this page.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else SelectionContainer { Text(page.rawText, style = MaterialTheme.typography.bodyLarge) }
        }
        1 -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (page.regions.isEmpty()) EmptyState("No regions", "The engine returned no layout regions for this page.")
            page.regions.sortedBy { it.readingOrder }.forEach { r -> RegionCard(r) }
        }
        2 -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (page.tables.isEmpty()) EmptyState("No tables", "No tables were detected on this page.")
            page.tables.forEach { t ->
                SectionCard(title = t.title ?: "Table") {
                    ConfidenceBadge(t.confidence)
                    Spacer(Modifier.height(8.dp))
                    Column(Modifier.horizontalScroll(rememberScrollState())) {
                        Row { t.headers.forEach { h -> Text(h, Modifier.width(140.dp).border(0.5.dp, MaterialTheme.colorScheme.outlineVariant).background(MaterialTheme.colorScheme.primaryContainer).padding(6.dp), fontWeight = FontWeight.SemiBold) } }
                        t.rows.forEach { row -> Row { row.forEach { c -> Text(c, Modifier.width(140.dp).border(0.5.dp, MaterialTheme.colorScheme.outlineVariant).padding(6.dp)) } } }
                    }
                }
            }
        }
        3 -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (page.equations.isEmpty()) EmptyState("No equations", "No mathematical expressions were detected.")
            page.equations.forEach { e ->
                SectionCard {
                    Text(e.rawText, style = MaterialTheme.typography.titleMedium)
                    SelectionContainer { Text("LaTeX: ${e.latex}", style = MonoStyle, modifier = Modifier.padding(top = 6.dp)) }
                    if (e.description.isNotBlank()) Text(e.description, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
        else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (page.characterDisambiguations.isEmpty()) EmptyState("No ambiguities", "No uncertain characters (O/0, I/l/1, …) were reported.")
            page.characterDisambiguations.forEach { c ->
                SectionCard {
                    Text("“${c.original}” in …${c.contextSnippet}…", style = MaterialTheme.typography.bodyMedium)
                    Text(c.candidates.joinToString { "${it.char} (${(it.confidence * 100).toInt()}%)" }, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                    Text(c.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun RegionCard(r: TextRegion) {
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(r.type.replace('_', ' ').replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            if (r.isHandwritten) StatusPill("Handwritten", WarningAmber)
            Spacer(Modifier.width(6.dp))
            ConfidenceBadge(r.confidence)
        }
        Text(highlightUncertain(r.text, r.uncertainSpans), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
        Text("${r.language} · ${r.script}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun highlightUncertain(text: String, spans: List<String>) = buildAnnotatedString {
    append(text)
    val bg = MaterialTheme.colorScheme.errorContainer
    spans.filter { it.isNotBlank() }.forEach { s ->
        var idx = text.indexOf(s)
        while (idx >= 0) {
            addStyle(SpanStyle(background = bg, fontWeight = FontWeight.SemiBold), idx, idx + s.length)
            idx = text.indexOf(s, idx + s.length)
        }
    }
}

// ---------------------------------------------------------------- Text editor

@Composable
fun TextEditorScreen(nav: Nav, docId: String, pageNumber: Int, vm: DocumentViewModel = hiltViewModel()) {
    val doc = rememberDoc(vm, docId)
    val page = doc?.pages?.firstOrNull { it.pageNumber == pageNumber }
    var text by rememberSaveable(page?.rawText) { mutableStateOf(page?.rawText ?: "") }
    val dirty = page != null && text != page.rawText
    val message by vm.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); vm.clearMessage() } }
    val expanded = LocalExpandedLayout.current

    Scaffold(
        topBar = {
            AppTopBar("Edit text", onBack = { nav.back() }, subtitle = "Page $pageNumber · ${text.length} characters") {
                Button(onClick = { vm.saveText(docId, pageNumber, text) {} }, enabled = dirty, modifier = Modifier.padding(end = 8.dp)) { Text("Save") }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (page == null) { LoadingState(modifier = Modifier.padding(padding)); return@Scaffold }
        Row(Modifier.padding(padding).fillMaxSize().imePadding()) {
            if (expanded && page.imageUrl != null) {
                // Tablet: original image side-by-side with the editor.
                AsyncImage(BaseUrlInterceptor.serverUrl(page.imageUrl), "Original page", Modifier.weight(1f).fillMaxSize().padding(12.dp), contentScale = ContentScale.Fit)
            }
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.weight(1f).fillMaxSize().padding(12.dp),
                textStyle = MaterialTheme.typography.bodyLarge,
                label = { Text("Recognized text") },
            )
        }
    }
}

// ---------------------------------------------------------------- Handwriting

@Composable
fun HandwritingScreen(nav: Nav, docId: String, vm: DocumentViewModel = hiltViewModel()) {
    val doc = rememberDoc(vm, docId)
    Scaffold(topBar = { AppTopBar("Handwriting recognition", onBack = { nav.back() }, subtitle = doc?.let { "${it.handwritingPercentage.toInt()}% of content handwritten" }) }) { padding ->
        if (doc == null) { LoadingState(modifier = Modifier.padding(padding)); return@Scaffold }
        val regions = doc.pages.flatMap { p -> p.regions.filter { it.isHandwritten || it.type == "handwriting" || it.type == "signature" }.map { p.pageNumber to it } }
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                SectionCard {
                    Text("Handwritten regions are listed with the engine's confidence. Words the model was unsure about are highlighted, and alternative readings are shown so you can correct them in the text editor.", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (regions.isEmpty()) item {
                EmptyState("No handwriting found", "Re-run OCR with the Handwriting profile if this page contains handwritten text.", Icons.Default.Brush, "Scan handwriting", { nav.go(Route.Camera("HANDWRITING")) })
            }
            items(regions) { (pageNo, r) ->
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Page $pageNo · ${r.type}", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                        ConfidenceBadge(r.confidence)
                    }
                    Text(highlightUncertain(r.text, r.uncertainSpans), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 6.dp))
                    if (r.alternatives.isNotEmpty()) Text("Alternatives: " + r.alternatives.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { nav.go(Route.TextEditor(docId, pageNo)) }) { Text("Correct in editor") }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Preview with layout overlay

@Composable
fun DocumentPreviewScreen(nav: Nav, docId: String, page: Int, vm: DocumentViewModel = hiltViewModel()) {
    val doc = rememberDoc(vm, docId)
    var current by rememberSaveable { mutableIntStateOf(page) }
    var overlay by rememberSaveable { mutableStateOf(true) }
    Scaffold(topBar = {
        AppTopBar("Document preview", onBack = { nav.back() }, subtitle = "Page $current of ${doc?.totalPages ?: 0}") {
            FilterChip(overlay, { overlay = !overlay }, label = { Text("Layout") })
        }
    }) { padding ->
        val p = doc?.pages?.firstOrNull { it.pageNumber == current }
        if (doc == null) { LoadingState(modifier = Modifier.padding(padding)); return@Scaffold }
        Column(Modifier.padding(padding).fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth().background(Color(0xFF1B1F27)), contentAlignment = Alignment.Center) {
                if (p?.imageUrl == null || p.mimeType == "application/pdf") {
                    // PDFs/office files have no raster preview on the server; show the text layout instead.
                    SectionCard(Modifier.padding(16.dp).widthIn(max = 600.dp)) {
                        Text("Text preview", style = MaterialTheme.typography.titleMedium)
                        Text(p?.markdownText?.ifBlank { p.rawText } ?: "", modifier = Modifier.verticalScroll(rememberScrollState()).padding(top = 8.dp))
                    }
                } else {
                    Box(Modifier.padding(12.dp)) {
                        SubcomposeAsyncImage(
                            model = BaseUrlInterceptor.serverUrl(p.imageUrl),
                            contentDescription = "Page ${p.pageNumber}",
                            loading = { LoadingState("Loading page image…") },
                            error = { ErrorState("Page image unavailable offline.") },
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                            success = { state ->
                                val img = state.painter.intrinsicSize
                                Box(contentAlignment = Alignment.Center) {
                                    androidx.compose.foundation.Image(state.painter, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                                    if (overlay && img.width > 0) RegionOverlay(p.regions, Size(img.width, img.height))
                                }
                            },
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { current-- }, enabled = current > 1) { Text("Previous") }
                TextButton(onClick = { nav.go(Route.TextEditor(docId, current)) }) { Text("Edit text") }
                TextButton(onClick = { current++ }, enabled = current < (doc.totalPages)) { Text("Next") }
            }
        }
    }
}

/** Draws region boxes (0..100 normalised) over the fitted image. */
@Composable
private fun RegionOverlay(regions: List<TextRegion>, imageSize: Size) {
    val hw = WarningAmber
    val printed = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxSize()) {
        val scale = minOf(size.width / imageSize.width, size.height / imageSize.height)
        val w = imageSize.width * scale; val h = imageSize.height * scale
        val ox = (size.width - w) / 2; val oy = (size.height - h) / 2
        regions.forEach { r ->
            val c = if (r.isHandwritten) hw else printed
            val tl = Offset(ox + (r.bbox.x / 100f).toFloat() * w, oy + (r.bbox.y / 100f).toFloat() * h)
            val sz = Size((r.bbox.width / 100f).toFloat() * w, (r.bbox.height / 100f).toFloat() * h)
            drawRect(c.copy(alpha = 0.12f), tl, sz)
            drawRect(c, tl, sz, style = Stroke(1.5.dp.toPx()))
        }
    }
}
