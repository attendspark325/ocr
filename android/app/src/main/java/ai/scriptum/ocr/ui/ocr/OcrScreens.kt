package ai.scriptum.ocr.ui.ocr

import ai.scriptum.ocr.core.files.FileStore
import ai.scriptum.ocr.core.network.ConnectivityObserver
import ai.scriptum.ocr.data.local.LocalOcrDao
import ai.scriptum.ocr.data.local.LocalOcrEntity
import ai.scriptum.ocr.data.local.PendingUploadEntity
import ai.scriptum.ocr.data.local.UploadKind
import ai.scriptum.ocr.data.local.UploadState
import ai.scriptum.ocr.data.prefs.SettingsRepository
import ai.scriptum.ocr.data.remote.dto.JobEvent
import ai.scriptum.ocr.data.remote.dto.LanguageSummary
import ai.scriptum.ocr.data.repo.DocumentRepository
import ai.scriptum.ocr.data.repo.ExamRepository
import ai.scriptum.ocr.data.repo.UploadRepository
import ai.scriptum.ocr.ondevice.OnDeviceOcr
import ai.scriptum.ocr.scanner.ImageProcessor
import ai.scriptum.ocr.scanner.ScanPurpose
import ai.scriptum.ocr.scanner.ScanSession
import ai.scriptum.ocr.ui.components.AppTopBar
import ai.scriptum.ocr.ui.components.ErrorState
import ai.scriptum.ocr.ui.components.LoadingState
import ai.scriptum.ocr.ui.components.SectionCard
import ai.scriptum.ocr.ui.components.StatusPill
import ai.scriptum.ocr.ui.components.stageColor
import ai.scriptum.ocr.ui.navigation.Nav
import ai.scriptum.ocr.ui.navigation.Route
import ai.scriptum.ocr.ui.theme.MonoStyle
import ai.scriptum.ocr.ui.theme.SuccessGreen
import android.content.ClipData
import android.content.Intent
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.OfflineBolt
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

val OCR_PROFILES = listOf(
    "auto" to "Auto",
    "printed" to "Printed",
    "handwriting" to "Handwriting",
    "mixed" to "Mixed",
    "table" to "Tables",
    "book" to "Book",
    "exam" to "Exam",
)

/** Languages the backend model handles; the on-device column marks what ML Kit can read offline. */
data class LanguageOption(val name: String, val script: String, val offline: Boolean)

val LANGUAGES = listOf(
    LanguageOption("English", "Latin", true),
    LanguageOption("Hindi", "Devanagari", true),
    LanguageOption("Marathi", "Devanagari", true),
    LanguageOption("Sanskrit", "Devanagari", true),
    LanguageOption("Nepali", "Devanagari", true),
    LanguageOption("Telugu", "Telugu", false),
    LanguageOption("Tamil", "Tamil", false),
    LanguageOption("Kannada", "Kannada", false),
    LanguageOption("Malayalam", "Malayalam", false),
    LanguageOption("Bengali", "Bengali", false),
    LanguageOption("Gujarati", "Gujarati", false),
    LanguageOption("Punjabi", "Gurmukhi", false),
    LanguageOption("Odia", "Odia", false),
    LanguageOption("Urdu", "Arabic", false),
    LanguageOption("Arabic", "Arabic", false),
    LanguageOption("French", "Latin", true),
    LanguageOption("German", "Latin", true),
    LanguageOption("Spanish", "Latin", true),
    LanguageOption("Portuguese", "Latin", true),
    LanguageOption("Russian", "Cyrillic", false),
    LanguageOption("Chinese", "Han", false),
    LanguageOption("Japanese", "Japanese", false),
    LanguageOption("Korean", "Hangul", false),
)

// ---------------------------------------------------------------- OCR setup

@HiltViewModel
class OcrSetupViewModel @Inject constructor(
    val draft: OcrDraft,
    private val uploads: UploadRepository,
    private val exams: ExamRepository,
    private val settings: SettingsRepository,
    private val onDevice: OnDeviceOcr,
    private val processor: ImageProcessor,
    private val localOcr: LocalOcrDao,
    private val session: ScanSession,
    connectivity: ConnectivityObserver,
) : ViewModel() {
    val online = connectivity.isOnline
    val examState = exams.state
    val defaultProfile get() = when (draft.purpose) {
        ScanPurpose.HANDWRITING -> "handwriting"
        ScanPurpose.LIBRARY -> "book"
        ScanPurpose.EXAM -> "exam"
        ScanPurpose.GENERAL -> settings.settings.value.defaultProfile
    }
    val defaultMode get() = when (draft.purpose) {
        ScanPurpose.LIBRARY -> "library"
        ScanPurpose.EXAM -> "school"
        else -> settings.settings.value.defaultMode
    }
    private val _busy = MutableStateFlow<String?>(null)
    val busy = _busy.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    init { if (draft.purpose == ScanPurpose.EXAM) viewModelScope.launch { exams.refresh() } }

    fun submit(title: String, profile: String, mode: String, separate: Boolean, examId: String?, onQueued: (String) -> Unit) = viewModelScope.launch {
        val items = draft.items
        if (items.isEmpty()) { _error.value = "Nothing to process."; return@launch }
        val name = title.ifBlank { items.first().displayName.substringBeforeLast('.') }
        val files = items.map { it.file to it.mime }
        val ids = mutableListOf<String>()
        if (draft.purpose == ScanPurpose.EXAM) {
            if (examId == null) { _error.value = "Choose the examination first."; return@launch }
            // Each file is one student's answer sheet. Scanner pages are combined unless the teacher chose otherwise.
            if (draft.fromScanner && !separate && items.size > 1) {
                _error.value = "Combining scanned pages into one sheet: building PDF…"
                val pdf = ai.scriptum.ocr.scanner.PdfBuilder().build(items.map { it.file }, java.io.File(items.first().file.parentFile, "${UUID.randomUUID()}_sheet.pdf"))
                ids += uploads.enqueue(name, UploadKind.EXAM_SHEET, listOf(pdf to "application/pdf"), profile, mode, examId)
            } else {
                items.forEachIndexed { i, it -> ids += uploads.enqueue("$name · sheet ${i + 1}", UploadKind.EXAM_SHEET, listOf(it.file to it.mime), profile, mode, examId) }
            }
        } else {
            val kind = when {
                items.size == 1 -> UploadKind.SINGLE
                draft.fromScanner && !separate -> UploadKind.PAGES
                separate || draft.batch -> UploadKind.BATCH
                items.all { it.mime.startsWith("image/") } -> UploadKind.PAGES
                else -> UploadKind.BATCH
            }
            ids += uploads.enqueue(name, kind, files, profile, mode, languageHints = draft.selectedLanguages)
        }
        if (draft.fromScanner) session.detach()
        draft.clear()
        _error.value = null
        onQueued(ids.first())
    }

    /** Runs ML Kit on-device on the first image: genuinely offline, Latin & Devanagari only. */
    fun runOffline(title: String, onDone: (String) -> Unit) = viewModelScope.launch {
        val img = draft.items.firstOrNull { it.mime.startsWith("image/") } ?: run { _error.value = "On-device OCR needs an image."; return@launch }
        _busy.value = "Recognizing on device…"
        runCatching {
            val bmp = processor.load(img.file.absolutePath, 2000)
            val texts = mutableListOf<String>()
            var script = "Latin"; var tag = "und"
            val res = onDevice.recognize(bmp)
            texts += res.text; script = res.script; tag = res.languageTag
            bmp.recycle()
            val id = UUID.randomUUID().toString()
            localOcr.upsert(LocalOcrEntity(id, title.ifBlank { img.displayName }, texts.joinToString("\n\n"), tag, script, img.file.absolutePath))
            id
        }.onSuccess { _busy.value = null; onDone(it) }.onFailure { _busy.value = null; _error.value = "On-device OCR failed: ${it.message}" }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun OcrSetupScreen(nav: Nav, vm: OcrSetupViewModel = hiltViewModel()) {
    val draft = vm.draft
    val online by vm.online.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val exams by vm.examState.collectAsStateWithLifecycle()
    var title by rememberSaveable { mutableStateOf(draft.title) }
    var profile by rememberSaveable { mutableStateOf(vm.defaultProfile) }
    var mode by rememberSaveable { mutableStateOf(vm.defaultMode) }
    var separate by rememberSaveable { mutableStateOf(draft.batch) }
    var examId by rememberSaveable { mutableStateOf(draft.examId) }
    val isExam = draft.purpose == ScanPurpose.EXAM

    if (draft.items.isEmpty()) {
        Scaffold(topBar = { AppTopBar("Recognize text", onBack = { nav.back() }) }) { p ->
            Column(Modifier.padding(p)) { ErrorState("No files selected. Scan or upload something first.", onRetry = { nav.back() }) }
        }
        return
    }

    Scaffold(
        topBar = { AppTopBar(if (isExam) "Evaluate answer sheets" else "Recognize text", onBack = { nav.back() }, subtitle = "${draft.items.size} file(s) ready") },
        bottomBar = {
            Column(Modifier.navigationBarsPadding().padding(16.dp)) {
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 8.dp)) }
                Button(
                    onClick = { vm.submit(title, profile, mode, separate, examId) { nav.replace(Route.Processing(it)) } },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    Icon(if (online) Icons.Default.CloudUpload else Icons.Default.CloudOff, null); Spacer(Modifier.width(8.dp))
                    Text(if (online) (if (isExam) "Evaluate with AI" else "Recognize with AI (online)") else "Queue — uploads when online")
                }
                if (!isExam && draft.items.any { it.mime.startsWith("image/") }) {
                    TextButton(onClick = { vm.runOffline(title) { nav.replace(Route.OnDeviceResult(it)) } }, enabled = busy == null, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.OfflineBolt, null); Spacer(Modifier.width(6.dp)); Text(busy ?: "Quick on-device OCR (offline, Latin & Devanagari)")
                    }
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(title, { title = it }, label = { Text(if (isExam) "Batch label (optional)" else "Document title") }, singleLine = true, modifier = Modifier.fillMaxWidth())

            if (isExam) {
                SectionCard(title = "Examination") {
                    var open by remember { mutableStateOf(false) }
                    val selected = exams.exams.firstOrNull { it.id == examId }
                    ExposedDropdownMenuBox(open, { open = it }) {
                        OutlinedTextField(
                            value = selected?.let { "${it.examName} · ${it.subject} · ${it.className}" } ?: "Select exam",
                            onValueChange = {}, readOnly = true,
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
                            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
                        )
                        ExposedDropdownMenu(open, { open = false }) {
                            exams.exams.forEach { e -> DropdownMenuItem(text = { Text("${e.examName} · ${e.subject}") }, onClick = { examId = e.id; open = false }) }
                        }
                    }
                    if (exams.exams.isEmpty()) Text("No exams found. Create one in the Exams tab first.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    if (draft.items.size > 1) {
                        Spacer(Modifier.height(12.dp))
                        Text("These ${draft.items.size} files are…", style = MaterialTheme.typography.labelLarge)
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            SegmentedButton(!separate, { separate = false }, SegmentedButtonDefaults.itemShape(0, 2), enabled = draft.fromScanner) { Text("One student") }
                            SegmentedButton(separate, { separate = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("One per student") }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Marks are provisional until an authorized teacher approves them.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                SectionCard(title = "Recognition profile") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OCR_PROFILES.forEach { (id, label) -> FilterChip(profile == id, { profile = id }, label = { Text(label) }) }
                    }
                    Text(profileHint(profile), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                }
                SectionCard(title = "Workspace") {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf("general" to "General", "library" to "Library", "school" to "School").forEachIndexed { i, (id, label) ->
                            SegmentedButton(mode == id, { mode = id }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(label) }
                        }
                    }
                    if (mode == "library") Text("Library mode extracts book metadata and chapters and adds the result to your library.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                }
                if (draft.items.size > 1) {
                    SectionCard(title = "Multiple files") {
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            SegmentedButton(!separate, { separate = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("One document") }
                            SegmentedButton(separate, { separate = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Separate (batch)") }
                        }
                    }
                }
            }

            SectionCard(title = "Languages") {
                ListItem(
                    headlineContent = { Text(if (draft.selectedLanguages.isEmpty()) "Auto-detect" else draft.selectedLanguages.joinToString()) },
                    supportingContent = { Text(draft.detectedLanguage?.let { "Detected: $it" } ?: "The server detects scripts automatically; hints improve accuracy.") },
                    leadingContent = { Icon(Icons.Default.Translate, null) },
                    trailingContent = { TextButton(onClick = { nav.go(Route.Languages) }) { Text("Change") } },
                )
            }

            SectionCard(title = "What runs where") {
                Text(
                    "Online (Scriptum server): printed & handwritten text in all listed languages, tables, equations, layout, book metadata, answer evaluation.\n" +
                        "Offline (this phone): edge detection, crop, enhancement, PDF creation, and quick text recognition for Latin and Devanagari scripts.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

private fun profileHint(p: String) = when (p) {
    "printed" -> "Optimised for typed or printed pages."
    "handwriting" -> "Optimised for handwritten notes; uncertain words are flagged with alternatives."
    "mixed" -> "Pages with both print and handwriting."
    "table" -> "Extracts tables into rows and columns (exportable to Excel/CSV)."
    "book" -> "Book pages: chapters, headings and bibliographic metadata."
    "exam" -> "Answer-sheet transcription."
    else -> "Automatically picks the best strategy per page."
}

// ---------------------------------------------------------------- Languages

@HiltViewModel
class LanguageViewModel @Inject constructor(
    val draft: OcrDraft,
    private val settings: SettingsRepository,
    private val onDevice: OnDeviceOcr,
    private val processor: ImageProcessor,
    private val documents: DocumentRepository,
) : ViewModel() {
    private val _selected = MutableStateFlow(draft.selectedLanguages.ifEmpty { settings.settings.value.preferredLanguages })
    val selected = _selected.asStateFlow()
    private val _detecting = MutableStateFlow(false)
    val detecting = _detecting.asStateFlow()
    private val _detected = MutableStateFlow<List<LanguageSummary>>(emptyList())
    val detected = _detected.asStateFlow()
    private val _note = MutableStateFlow<String?>(null)
    val note = _note.asStateFlow()

    fun toggle(name: String) { _selected.value = _selected.value.let { if (name in it) it - name else it + name } }

    fun save() = viewModelScope.launch {
        draft.selectedLanguages = _selected.value
        settings.setPreferredLanguages(_selected.value)
    }

    /** Tries server detection (all scripts) and falls back to on-device ML Kit language ID. */
    fun detect(online: Boolean) = viewModelScope.launch {
        val img = draft.items.firstOrNull() ?: run { _note.value = "Nothing to analyse."; return@launch }
        _detecting.value = true
        _note.value = null
        if (online) {
            documents.detectLanguage(img.file, img.mime).onSuccess { r ->
                _detected.value = r.languages
                draft.detectedLanguage = r.primaryLanguage
                _detecting.value = false
                return@launch
            }.onFailure { _note.value = "Server detection unavailable (${it.message}). Using on-device detection." }
        }
        if (img.mime.startsWith("image/")) {
            runCatching {
                val bmp = processor.load(img.file.absolutePath, 1600)
                val r = onDevice.recognize(bmp)
                bmp.recycle()
                val name = java.util.Locale.forLanguageTag(r.languageTag).displayLanguage.ifBlank { r.languageTag }
                _detected.value = listOf(LanguageSummary(name, r.script, 100.0, r.languageConfidence.toDouble()))
                draft.detectedLanguage = "$name (on-device)"
            }.onFailure { _note.value = "Detection failed: ${it.message}" }
        } else if (!online) _note.value = "Offline detection only works on images."
        _detecting.value = false
    }
}

@Composable
fun LanguageScreen(nav: Nav, vm: LanguageViewModel = hiltViewModel(), connectivity: LanguageConnectivity = hiltViewModel()) {
    val selected by vm.selected.collectAsStateWithLifecycle()
    val detecting by vm.detecting.collectAsStateWithLifecycle()
    val detected by vm.detected.collectAsStateWithLifecycle()
    val note by vm.note.collectAsStateWithLifecycle()
    val online by connectivity.online.collectAsStateWithLifecycle()
    Scaffold(topBar = {
        AppTopBar("Languages", onBack = { vm.save(); nav.back() }) { TextButton(onClick = { vm.save(); nav.back() }) { Text("Done") } }
    }) { padding ->
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                SectionCard(Modifier.padding(16.dp), title = "Detect from document") {
                    Button(onClick = { vm.detect(online) }, enabled = !detecting && vm.draft.items.isNotEmpty()) {
                        if (detecting) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Default.Translate, null)
                        Spacer(Modifier.width(8.dp)); Text(if (online) "Detect languages" else "Detect on device")
                    }
                    note?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
                    detected.forEach { l ->
                        Text("${l.language} · ${l.script} · ${l.percentage.toInt()}% (confidence ${(l.confidence * 100).toInt()}%)", modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
            item { Text("Expected languages", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 16.dp)) }
            items(LANGUAGES) { l ->
                ListItem(
                    headlineContent = { Text(l.name) },
                    supportingContent = { Text("${l.script} script · " + if (l.offline) "online + offline" else "online only") },
                    leadingContent = { Checkbox(l.name in selected, { vm.toggle(l.name) }) },
                    trailingContent = { if (l.offline) StatusPill("Offline", SuccessGreen) },
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }
}

@HiltViewModel
class LanguageConnectivity @Inject constructor(c: ConnectivityObserver) : ViewModel() { val online = c.isOnline }

// ---------------------------------------------------------------- Processing (real backend status)

@HiltViewModel
class ProcessingViewModel @Inject constructor(
    private val uploads: UploadRepository,
    private val documents: DocumentRepository,
) : ViewModel() {
    private val _events = MutableStateFlow<List<JobEvent>>(emptyList())
    val events = _events.asStateFlow()
    private var streamJob: Job? = null
    private var streamingFor: String? = null

    fun item(localId: String) = uploads.observe(localId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** Subscribes to the backend's Server-Sent Events for live stage updates. */
    fun follow(jobId: String) {
        if (streamingFor == jobId) return
        streamingFor = jobId
        streamJob?.cancel()
        streamJob = viewModelScope.launch {
            runCatching {
                documents.jobEvents(jobId).collect { ev -> _events.value = (_events.value + ev).distinctBy { Triple(it.stage, it.message, it.page?.pageNumber) } }
            }
        }
    }

    fun cancel(item: PendingUploadEntity) = viewModelScope.launch {
        item.jobIds.forEach { documents.cancel(it) }
        uploads.cancel(item.localId)
    }

    fun retry(localId: String) = viewModelScope.launch { uploads.retry(localId) }
}

private val STAGES = listOf(
    "UPLOADED" to "Uploaded",
    "VALIDATING" to "Validating",
    "PREPROCESSING" to "Preprocessing",
    "TEXT_RECOGNITION" to "Recognizing text",
    "DOCUMENT_UNDERSTANDING" to "Understanding layout",
    "COMPLETED" to "Completed",
)

@Composable
fun ProcessingScreen(nav: Nav, localId: String, vm: ProcessingViewModel = hiltViewModel()) {
    val flow = remember(localId) { vm.item(localId) }
    val item by flow.collectAsStateWithLifecycle()
    val events by vm.events.collectAsStateWithLifecycle()
    val current = item
    LaunchedEffect(current?.jobIds) { current?.jobIds?.singleOrNull()?.let { if (current.kind != UploadKind.EXAM_SHEET) vm.follow(it) } }

    Scaffold(topBar = { AppTopBar("Processing", onBack = { nav.back() }, subtitle = current?.title) }) { padding ->
        if (current == null) { LoadingState(modifier = Modifier.padding(padding)); return@Scaffold }
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(current.stageMessage ?: current.state.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    StatusPill(current.state.name, stageColor(current.state.name))
                }
                Spacer(Modifier.height(12.dp))
                when (current.state) {
                    UploadState.QUEUED -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(current.lastError ?: "Waiting for a network connection…", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                    }
                    UploadState.UPLOADING, UploadState.PROCESSING -> LinearProgressIndicator(progress = { current.progress / 100f }, modifier = Modifier.fillMaxWidth())
                    UploadState.FAILED -> Text(current.lastError ?: "Failed", color = MaterialTheme.colorScheme.error)
                    else -> Unit
                }
                Text("Status comes directly from the OCR server; nothing here is simulated.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }

            if (current.kind != UploadKind.EXAM_SHEET && current.jobIds.size <= 1) {
                SectionCard(title = "Pipeline") {
                    val reached = events.map { it.stage }.toSet() + when (current.state) { UploadState.DONE -> setOf("COMPLETED"); else -> emptySet() }
                    STAGES.forEach { (id, label) ->
                        val done = id in reached || (id == "TEXT_RECOGNITION" && "TEXT_DETECTION" in reached)
                        Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (done) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, null, tint = if (done) SuccessGreen else MaterialTheme.colorScheme.outline)
                            Spacer(Modifier.width(10.dp)); Text(label)
                        }
                    }
                    events.lastOrNull()?.let { Text(it.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp)) }
                    events.lastOrNull { it.error != null }?.let { Row { Icon(Icons.Default.Error, null, tint = MaterialTheme.colorScheme.error); Text(it.error!!, color = MaterialTheme.colorScheme.error) } }
                }
            }

            // Text appears page by page, before the whole document is finished.
            events.mapNotNull { it.page }.forEach { page ->
                SectionCard(title = if (page.totalPages > 1) "Page ${page.pageNumber} of ${page.totalPages}" else "Recognized text") {
                    Text(page.text.ifBlank { "No text found on this page." }, style = MaterialTheme.typography.bodyMedium, maxLines = 12, overflow = TextOverflow.Ellipsis)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                when (current.state) {
                    UploadState.DONE -> {
                        val ids = current.jobIds
                        when {
                            current.kind == UploadKind.EXAM_SHEET && ids.isNotEmpty() -> Button(onClick = { nav.replace(Route.SheetReview(ids.first())) }) { Text("Review marks") }
                            ids.size == 1 -> Button(onClick = { nav.replace(Route.DocumentDetail(ids.first())) }) { Text("Open document") }
                            else -> Button(onClick = { nav.replace(Route.History) }) { Text("View ${ids.size} documents") }
                        }
                    }
                    UploadState.FAILED -> {
                        Button(onClick = { vm.retry(current.localId) }) { Text("Retry") }
                        current.jobIds.singleOrNull()?.let { OutlinedButton(onClick = { nav.go(Route.DocumentDetail(it)) }) { Text("Details") } }
                    }
                    UploadState.CANCELLED -> OutlinedButton(onClick = { vm.retry(current.localId) }) { Text("Restart") }
                    else -> OutlinedButton(onClick = { vm.cancel(current) }) { Text("Cancel") }
                }
                TextButton(onClick = { nav.replaceAll(Route.Dashboard) }) { Text("Continue in background") }
            }
        }
    }
}

// ---------------------------------------------------------------- On-device result

@HiltViewModel
class OnDeviceResultViewModel @Inject constructor(
    private val dao: LocalOcrDao,
    private val files: FileStore,
    private val draft: OcrDraft,
) : ViewModel() {
    fun item(id: String) = dao.observe(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    fun delete(id: String) = viewModelScope.launch { dao.delete(id) }
    fun sendToServer(e: LocalOcrEntity, onReady: () -> Unit) {
        val path = e.imagePath ?: return
        val f = java.io.File(path)
        if (!f.exists()) return
        draft.set(listOf(OcrDraft.Item(f, "image/jpeg", f.name)), ScanPurpose.GENERAL, fromScanner = false, title = e.title)
        onReady()
    }
    fun shareText(e: LocalOcrEntity): Intent = Intent.createChooser(
        Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, e.text); putExtra(Intent.EXTRA_SUBJECT, e.title) }, "Share text",
    )
}

@Composable
fun OnDeviceResultScreen(nav: Nav, id: String, vm: OnDeviceResultViewModel = hiltViewModel()) {
    val flow = remember(id) { vm.item(id) }
    val item by flow.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val e = item
    Scaffold(topBar = {
        AppTopBar("On-device result", onBack = { nav.back() }, subtitle = e?.let { "${it.script} · ${java.util.Locale.forLanguageTag(it.languageTag).displayLanguage.ifBlank { "unknown language" }} · offline" }) {
            if (e != null) {
                IconButton(onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(e.title, e.text))) } }) { Icon(Icons.Default.ContentCopy, "Copy text") }
                IconButton(onClick = { context.startActivity(vm.shareText(e)) }) { Icon(Icons.Default.Share, "Share text") }
            }
        }
    }) { padding ->
        if (e == null) { LoadingState(modifier = Modifier.padding(padding)); return@Scaffold }
        Column(Modifier.padding(padding).fillMaxSize().padding(16.dp)) {
            SectionCard(Modifier.weight(1f)) {
                if (e.text.isBlank()) Text("No text was found on device. Try the online engine — it also reads handwriting and more scripts.")
                else SelectionContainer { Text(e.text, style = MonoStyle, modifier = Modifier.verticalScroll(rememberScrollState())) }
            }
            Spacer(Modifier.height(12.dp))
            Text("Recognised fully on this phone with ML Kit (Latin/Devanagari). For handwriting, tables, equations and other scripts use the online engine.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Button(onClick = { vm.sendToServer(e) { nav.replace(Route.OcrSetup) } }, enabled = e.imagePath != null, modifier = Modifier.fillMaxWidth()) { Text("Run full AI OCR on server") }
        }
    }
}
