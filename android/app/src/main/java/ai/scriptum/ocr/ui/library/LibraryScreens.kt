package ai.scriptum.ocr.ui.library

import ai.scriptum.ocr.data.remote.dto.LibraryBook
import ai.scriptum.ocr.data.remote.dto.OcrDocument
import ai.scriptum.ocr.data.remote.dto.SearchMatch
import ai.scriptum.ocr.data.repo.DocumentRepository
import ai.scriptum.ocr.data.repo.ExportRepository
import ai.scriptum.ocr.data.repo.LibraryRepository
import ai.scriptum.ocr.ui.components.AppTopBar
import ai.scriptum.ocr.ui.components.EmptyState
import ai.scriptum.ocr.ui.components.ErrorState
import ai.scriptum.ocr.ui.components.LoadingState
import ai.scriptum.ocr.ui.components.SectionCard
import ai.scriptum.ocr.ui.components.StatusPill
import ai.scriptum.ocr.ui.navigation.Nav
import ai.scriptum.ocr.ui.navigation.Route
import ai.scriptum.ocr.ui.theme.SuccessGreen
import ai.scriptum.ocr.ui.theme.WarningAmber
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val repo: LibraryRepository,
    private val documents: DocumentRepository,
    private val exports: ExportRepository,
) : ViewModel() {
    val books = repo.books
    private val _refreshing = MutableStateFlow(false)
    val refreshing = _refreshing.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val _results = MutableStateFlow<List<SearchMatch>?>(null)
    val results = _results.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()
    private var searchJob: Job? = null

    init { refresh() }

    fun refresh() = viewModelScope.launch {
        _refreshing.value = true
        repo.refresh().onFailure { _error.value = it.message }.onSuccess { _error.value = null }
        _refreshing.value = false
    }

    fun search(q: String, language: String?) {
        searchJob?.cancel()
        if (q.isBlank()) { _results.value = null; return }
        searchJob = viewModelScope.launch {
            delay(350) // debounce typing
            repo.search(q, language).onSuccess { _results.value = it.matches }.onFailure { _error.value = it.message }
        }
    }

    private var docFlow: StateFlow<OcrDocument?>? = null
    fun document(id: String): StateFlow<OcrDocument?> = docFlow ?: documents.observeDocument(id)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null).also { docFlow = it; viewModelScope.launch { documents.fetch(id) } }

    fun downloadArchive(book: LibraryBook) = viewModelScope.launch {
        exports.enqueueDownload(repo.archiveUrl(book.id), "${book.title}_archive.zip", "ZIP", book.documentId)
        _message.value = "Archive download started — see Downloads."
    }

    fun clearMessage() { _message.value = null }
}

@Composable
fun LibraryScreen(nav: Nav, vm: LibraryViewModel = hiltViewModel()) {
    val books by vm.books.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val results by vm.results.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var language by rememberSaveable { mutableStateOf<String?>(null) }
    val languages = books.map { it.language }.filter { it.isNotBlank() }.distinct()

    Scaffold(
        topBar = { AppTopBar("Library", subtitle = "${books.size} book(s) digitised") { IconButton(onClick = { vm.refresh() }) { Icon(Icons.Default.Sync, "Sync library with cloud") } } },
        floatingActionButton = { ExtendedFloatingActionButton(onClick = { nav.go(Route.Camera("LIBRARY")) }, icon = { Icon(Icons.Default.CameraAlt, null) }, text = { Text("Scan book") }) },
    ) { padding ->
        PullToRefreshBox(refreshing, { vm.refresh() }, Modifier.padding(padding).fillMaxSize()) {
            LazyVerticalGrid(GridCells.Adaptive(320.dp), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it; vm.search(it, language) },
                        placeholder = { Text("Search inside all books…") }, singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = ""; vm.search("", null) }) { Icon(Icons.Default.Clear, "Clear search") } },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { vm.search(query, language) }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (languages.size > 1) item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(language == null, { language = null; vm.search(query, null) }, label = { Text("All") })
                        languages.forEach { l -> FilterChip(language == l, { language = l; vm.search(query, l) }, label = { Text(l) }) }
                    }
                }
                error?.let { e -> item(span = { GridItemSpan(maxLineSpan) }) { Text("Showing offline copy · $e", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) } }
                val r = results
                if (r != null) {
                    item(span = { GridItemSpan(maxLineSpan) }) { Text("${r.size} match(es)", style = MaterialTheme.typography.titleSmall) }
                    items(r, span = { GridItemSpan(maxLineSpan) }) { m ->
                        Card(onClick = { nav.go(Route.DocumentPreview(m.documentId, m.pageNumber)) }) {
                            Column(Modifier.padding(14.dp)) {
                                Text("${m.bookTitle} · p.${m.pageNumber}", style = MaterialTheme.typography.titleSmall)
                                Text(m.snippet, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                } else if (books.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        EmptyState("Your library is empty", "Scan book pages or upload a PDF in Library mode to digitise it with chapters and metadata.", Icons.AutoMirrored.Filled.MenuBook, "Upload book pages", { nav.go(Route.Import("LIBRARY")) })
                    }
                } else {
                    items(books, key = { it.id }) { b -> BookCard(b) { nav.go(Route.BookDetail(b.id)) } }
                }
            }
        }
    }
}

@Composable
private fun BookCard(b: LibraryBook, onClick: () -> Unit) {
    Card(onClick = onClick) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Filled.MenuBook, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(b.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${b.author} · ${b.language} · ${b.totalPages} page(s)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StatusPill(b.qualityIndicator, if (b.qualityIndicator == "High") SuccessGreen else WarningAmber)
        }
    }
}

@Composable
fun BookDetailScreen(nav: Nav, bookId: String, vm: LibraryViewModel = hiltViewModel()) {
    val books by vm.books.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val book = books.firstOrNull { it.id == bookId }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); vm.clearMessage() } }
    var selectedChapter by rememberSaveable { mutableIntStateOf(-1) }

    Scaffold(topBar = { AppTopBar(book?.title ?: "Book", onBack = { nav.back() }, subtitle = book?.author) }, snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        if (book == null) { ErrorState("Book not found in the offline catalogue.", { vm.refresh() }, Modifier.padding(padding)); return@Scaffold }
        val docFlow = remember(book.documentId) { vm.document(book.documentId) }
        val doc by docFlow.collectAsStateWithLifecycle()
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                SectionCard(title = "Metadata") {
                    listOf("Publisher" to book.publisher, "Edition" to book.edition, "Year" to book.publicationYear, "ISBN" to book.isbn, "Language" to book.language, "Pages" to book.totalPages.toString())
                        .forEach { (k, v) -> Row(Modifier.padding(vertical = 2.dp)) { Text(k, Modifier.width(100.dp), color = MaterialTheme.colorScheme.onSurfaceVariant); Text(v) } }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip({ nav.go(Route.ExportStudio(book.documentId)) }, { Text("Export editable") }, leadingIcon = { Icon(Icons.Default.FileDownload, null) })
                    AssistChip({ vm.downloadArchive(book) }, { Text("ZIP archive") }, leadingIcon = { Icon(Icons.Default.Archive, null) })
                    AssistChip({ nav.go(Route.Import("LIBRARY")) }, { Text("Add pages") }, leadingIcon = { Icon(Icons.Default.FileUpload, null) })
                }
            }
            item { Text("Chapters", style = MaterialTheme.typography.titleMedium) }
            items(book.chapters.size) { i ->
                val c = book.chapters[i]
                ListItem(
                    headlineContent = { Text(c.title) },
                    supportingContent = { Text("Starts on page ${c.startPage}") },
                    modifier = Modifier.padding(start = ((c.level - 1).coerceAtLeast(0) * 16).dp).clickable { selectedChapter = i },
                )
            }
            val d = doc
            if (d == null) item { LoadingState("Loading pages…") }
            else {
                val chapterRange = if (selectedChapter >= 0) {
                    val start = book.chapters[selectedChapter].startPage
                    val end = book.chapters.getOrNull(selectedChapter + 1)?.startPage?.minus(1) ?: Int.MAX_VALUE
                    start..end
                } else null
                item { Text(if (chapterRange != null) "Chapter: ${book.chapters[selectedChapter].title}" else "All pages", style = MaterialTheme.typography.titleMedium) }
                items(d.pages.filter { chapterRange == null || it.pageNumber in chapterRange }) { p ->
                    SectionCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Page ${p.pageNumber}", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                            IconButton(onClick = { nav.go(Route.DocumentPreview(d.id, p.pageNumber)) }) { Icon(Icons.Default.Search, "Open page") }
                        }
                        SelectionContainer { Text(p.rawText.take(1200) + if (p.rawText.length > 1200) "…" else "", style = MaterialTheme.typography.bodyMedium) }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}
