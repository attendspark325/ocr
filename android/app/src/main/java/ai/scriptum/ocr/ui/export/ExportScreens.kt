package ai.scriptum.ocr.ui.export

import ai.scriptum.ocr.core.files.FileStore
import ai.scriptum.ocr.data.local.DownloadEntity
import ai.scriptum.ocr.data.local.DownloadState
import ai.scriptum.ocr.data.remote.dto.ExportSettings
import ai.scriptum.ocr.data.remote.dto.Margins
import ai.scriptum.ocr.data.remote.dto.OcrDocument
import ai.scriptum.ocr.data.repo.DocumentRepository
import ai.scriptum.ocr.data.repo.ExportRepository
import ai.scriptum.ocr.ui.components.AppTopBar
import ai.scriptum.ocr.ui.components.ErrorState
import ai.scriptum.ocr.ui.components.LoadingState
import ai.scriptum.ocr.ui.components.SectionCard
import ai.scriptum.ocr.ui.components.StatusPill
import ai.scriptum.ocr.ui.components.formatBytes
import ai.scriptum.ocr.ui.navigation.LocalExpandedLayout
import ai.scriptum.ocr.ui.navigation.Nav
import ai.scriptum.ocr.ui.navigation.Route
import ai.scriptum.ocr.ui.theme.MonoStyle
import ai.scriptum.ocr.ui.theme.SuccessGreen
import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

private val FORMATS = listOf("PDF", "DOCX", "XLSX", "PPTX", "CSV", "TXT")
private val PAGE_SIZES = mapOf("A4" to (210f to 297f), "A3" to (297f to 420f), "A5" to (148f to 210f), "Letter" to (215.9f to 279.4f), "Legal" to (215.9f to 355.6f))
private val FONTS = listOf("Noto Sans", "Noto Serif", "Times New Roman", "Arial", "Calibri", "JetBrains Mono")
private val COLORS = listOf("#0f172a", "#1d4ed8", "#065f46", "#7c2d12", "#6b21a8", "#374151")

@HiltViewModel
class ExportStudioViewModel @Inject constructor(
    private val documents: DocumentRepository,
    private val exports: ExportRepository,
) : ViewModel() {
    private val _settings = MutableStateFlow(ExportSettings())
    val settings = _settings.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private var docFlow: StateFlow<OcrDocument?>? = null

    fun doc(id: String) = docFlow ?: documents.observeDocument(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
        .also { docFlow = it; viewModelScope.launch { documents.fetch(id) } }

    fun update(f: (ExportSettings) -> ExportSettings) = _settings.update(f)

    /** Real backend export: the server builds and validates the file, then we stream it to storage. */
    fun export(doc: OcrDocument, onQueued: (String) -> Unit) = viewModelScope.launch {
        _busy.value = true
        _error.value = null
        exports.createExport(doc.id, _settings.value)
            .onSuccess { job ->
                val id = exports.enqueueDownload(job.downloadUrl, job.fileName, job.format, doc.id, job.validationNotes, id = job.id)
                onQueued(id)
            }
            .onFailure { _error.value = it.message }
        _busy.value = false
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExportStudioScreen(nav: Nav, docId: String, vm: ExportStudioViewModel = hiltViewModel()) {
    val docFlow = remember(docId) { vm.doc(docId) }
    val doc by docFlow.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val expanded = LocalExpandedLayout.current

    Scaffold(
        topBar = { AppTopBar("Export Studio", onBack = { nav.back() }, subtitle = doc?.fileName) },
        bottomBar = {
            Column(Modifier.navigationBarsPadding().padding(16.dp)) {
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Button(onClick = { doc?.let { d -> vm.export(d) { nav.replace(Route.ExportPreview(it)) } } }, enabled = doc?.isCompleted == true && !busy, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Icon(Icons.Default.Download, null)
                    Spacer(Modifier.width(8.dp)); Text(if (busy) "Generating on server…" else "Generate ${s.format}")
                }
            }
        },
    ) { padding ->
        val d = doc
        if (d == null) { LoadingState(modifier = Modifier.padding(padding)); return@Scaffold }
        val sample = d.pages.firstOrNull()?.rawText?.take(1500).orEmpty().ifBlank { "No recognised text yet." }
        if (expanded) {
            Row(Modifier.padding(padding).fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant).padding(24.dp), contentAlignment = Alignment.Center) { LivePreview(s, sample, d) }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) { SettingsPanel(s, vm) }
            }
        } else {
            Column(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
                Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(20.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.widthIn(max = 280.dp)) { LivePreview(s, sample, d) }
                }
                Column(Modifier.padding(16.dp)) { SettingsPanel(s, vm) }
            }
        }
    }
}

private fun parseColor(hex: String, fallback: Color) = runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)

/** Live WYSIWYG preview of page geometry, typography, header/footer, numbering and watermark. */
@Composable
private fun LivePreview(s: ExportSettings, sample: String, doc: OcrDocument) {
    val (w0, h0) = if (s.pageSize == "Custom") s.customWidthMm.toFloat() to s.customHeightMm.toFloat() else PAGE_SIZES[s.pageSize] ?: (210f to 297f)
    val (w, h) = if (s.orientation == "landscape") maxOf(w0, h0) to minOf(w0, h0) else minOf(w0, h0) to maxOf(w0, h0)
    val tabular = s.format in setOf("XLSX", "CSV")
    val family = when (s.fontFamily) { "Noto Serif", "Times New Roman" -> FontFamily.Serif; "JetBrains Mono" -> FontFamily.Monospace; else -> FontFamily.SansSerif }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(w / h).background(parseColor(s.backgroundColor, Color.White)).border(1.dp, Color(0x22000000))) {
        val pxPerMm = maxWidth.value / w
        val scaleText = pxPerMm * 0.3528f // 1pt = 0.3528mm
        Column(Modifier.fillMaxSize().padding(start = (s.marginsMm.left * pxPerMm).dp, end = (s.marginsMm.right * pxPerMm).dp, top = (s.marginsMm.top * pxPerMm).dp, bottom = (s.marginsMm.bottom * pxPerMm).dp)) {
            if (s.includeHeadersFooters && s.headerText.isNotBlank()) Text(s.headerText, fontSize = (8 * scaleText).sp, color = Color(0xFF64748B), maxLines = 1)
            Text(doc.bookMetadata?.title ?: doc.fileName.substringBeforeLast('.'), fontSize = ((s.fontSizePt + 4) * scaleText).sp, fontWeight = FontWeight.Bold, color = parseColor(s.headingColor, Color.Blue), fontFamily = family, maxLines = 2)
            Spacer(Modifier.height((s.paragraphSpacingPt * scaleText).dp))
            if (tabular) {
                val table = doc.pages.flatMap { it.tables }.firstOrNull()
                val rows = table?.let { listOf(it.headers) + it.rows.take(6) } ?: sample.lines().filter { it.isNotBlank() }.take(8).map { listOf(it) }
                rows.forEachIndexed { i, r ->
                    Row { r.take(4).forEach { c -> Text(c, Modifier.weight(1f).border(0.5.dp, Color(0x33000000)).background(if (i == 0 && table != null) parseColor(s.tableHeaderColor, Color.LightGray) else Color.Transparent).padding(2.dp), fontSize = (s.fontSizePt * scaleText * 0.9f).sp, maxLines = 1) } }
                }
            } else {
                Text(
                    sample,
                    modifier = Modifier.weight(1f),
                    fontSize = (s.fontSizePt * scaleText).sp,
                    lineHeight = (s.fontSizePt * s.lineHeight * scaleText).sp,
                    fontWeight = if (s.fontWeight == "bold") FontWeight.Bold else FontWeight.Normal,
                    color = parseColor(s.textColor, Color.Black),
                    fontFamily = family,
                    textAlign = when (s.textAlign) { "center" -> TextAlign.Center; "justify" -> TextAlign.Justify; else -> TextAlign.Start },
                    overflow = androidx.compose.ui.text.style.TextOverflow.Clip,
                )
            }
            Spacer(Modifier.weight(0.01f))
            Row(Modifier.fillMaxWidth()) {
                if (s.includeHeadersFooters && s.footerText.isNotBlank()) Text(s.footerText, fontSize = (8 * scaleText).sp, color = Color(0xFF64748B), modifier = Modifier.weight(1f), maxLines = 1)
                else Spacer(Modifier.weight(1f))
                if (s.showPageNumbers) Text("Page 1 of ${doc.totalPages}", fontSize = (8 * scaleText).sp, color = Color(0xFF64748B))
            }
        }
        if (s.watermarkText.isNotBlank()) {
            Text(s.watermarkText, Modifier.align(Alignment.Center).rotate(-35f), fontSize = (48 * scaleText).sp, color = Color(0x22000000), fontWeight = FontWeight.Bold)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsPanel(s: ExportSettings, vm: ExportStudioViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SectionCard(title = "Format") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FORMATS.forEach { f -> FilterChip(s.format == f, { vm.update { it.copy(format = f) } }, label = { Text(f) }) } }
            if (s.format == "PDF") Text("PDF uses standard fonts; for Telugu, Hindi and other non-Latin scripts choose DOCX for full glyph support.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        }
        SectionCard(title = "Page") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { (PAGE_SIZES.keys + "Custom").forEach { p -> FilterChip(s.pageSize == p, { vm.update { it.copy(pageSize = p) } }, label = { Text(p) }) } }
            if (s.pageSize == "Custom") Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(s.customWidthMm.toInt().toString(), { v -> v.toDoubleOrNull()?.let { n -> vm.update { it.copy(customWidthMm = n) } } }, label = { Text("Width mm") }, modifier = Modifier.weight(1f), singleLine = true)
                OutlinedTextField(s.customHeightMm.toInt().toString(), { v -> v.toDoubleOrNull()?.let { n -> vm.update { it.copy(customHeightMm = n) } } }, label = { Text("Height mm") }, modifier = Modifier.weight(1f), singleLine = true)
            }
            Spacer(Modifier.height(8.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(s.orientation == "portrait", { vm.update { it.copy(orientation = "portrait") } }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Portrait") }
                SegmentedButton(s.orientation == "landscape", { vm.update { it.copy(orientation = "landscape") } }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Landscape") }
            }
            LabeledSlider("Margins", "${s.marginsMm.top.toInt()} mm", s.marginsMm.top.toFloat(), 0f..40f) { v -> vm.update { it.copy(marginsMm = Margins(v.toDouble(), v * 0.9, v.toDouble(), v * 0.9)) } }
        }
        SectionCard(title = "Typography") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FONTS.forEach { f -> FilterChip(s.fontFamily == f, { vm.update { it.copy(fontFamily = f) } }, label = { Text(f) }) } }
            LabeledSlider("Font size", "${s.fontSizePt.toInt()} pt", s.fontSizePt.toFloat(), 8f..24f) { v -> vm.update { it.copy(fontSizePt = v.toInt().toDouble()) } }
            LabeledSlider("Line height", "%.1f".format(s.lineHeight), s.lineHeight.toFloat(), 1f..2.5f) { v -> vm.update { it.copy(lineHeight = (v * 10).toInt() / 10.0) } }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(s.fontWeight == "normal", { vm.update { it.copy(fontWeight = "normal") } }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Regular") }
                SegmentedButton(s.fontWeight == "bold", { vm.update { it.copy(fontWeight = "bold") } }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Bold") }
            }
            Spacer(Modifier.height(8.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("left" to "Left", "center" to "Center", "justify" to "Justify").forEachIndexed { i, (id, l) ->
                    SegmentedButton(s.textAlign == id, { vm.update { it.copy(textAlign = id) } }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(l) }
                }
            }
            Text("Text color", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
                COLORS.forEach { c ->
                    Box(Modifier.size(32.dp).clip(CircleShape).background(parseColor(c, Color.Black)).border(if (s.textColor == c) 3.dp else 0.dp, MaterialTheme.colorScheme.primary, CircleShape)
                        .then(Modifier.padding(0.dp)), contentAlignment = Alignment.Center) {
                        androidx.compose.material3.RadioButton(selected = s.textColor == c, onClick = { vm.update { it.copy(textColor = c) } }, modifier = Modifier.size(32.dp))
                    }
                }
            }
        }
        SectionCard(title = "Header, footer & watermark") {
            ToggleRow("Headers & footers", s.includeHeadersFooters) { v -> vm.update { it.copy(includeHeadersFooters = v) } }
            OutlinedTextField(s.headerText, { v -> vm.update { it.copy(headerText = v.take(200)) } }, label = { Text("Header") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(s.footerText, { v -> vm.update { it.copy(footerText = v.take(200)) } }, label = { Text("Footer") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            ToggleRow("Page numbers", s.showPageNumbers) { v -> vm.update { it.copy(showPageNumbers = v) } }
            OutlinedTextField(s.watermarkText, { v -> vm.update { it.copy(watermarkText = v.take(60)) } }, label = { Text("Watermark") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        }
        SectionCard(title = "Content & quality") {
            ToggleRow("Include tables", s.includeTables) { v -> vm.update { it.copy(includeTables = v) } }
            ToggleRow("Include equations", s.includeEquations) { v -> vm.update { it.copy(includeEquations = v) } }
            ToggleRow("Include metadata", s.includeMetadata) { v -> vm.update { it.copy(includeMetadata = v) } }
            if (s.format == "PDF") {
                Text("Image quality / compression", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf("none" to "Best", "standard" to "Balanced", "high" to "Smallest").forEachIndexed { i, (id, l) ->
                        SegmentedButton(s.pdfCompression == id, { vm.update { it.copy(pdfCompression = id) } }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(l) }
                    }
                }
            }
            if (s.format == "DOCX") ToggleRow("Table of contents", s.docxIncludeToc) { v -> vm.update { it.copy(docxIncludeToc = v) } }
            if (s.format == "XLSX") { ToggleRow("Freeze header row", s.xlsxFreezeHeader) { v -> vm.update { it.copy(xlsxFreezeHeader = v) } }; ToggleRow("Auto filter", s.xlsxAutoFilter) { v -> vm.update { it.copy(xlsxAutoFilter = v) } } }
            if (s.format == "PPTX") ToggleRow("Chapter slides", s.pptxChapterSlides) { v -> vm.update { it.copy(pptxChapterSlides = v) } }
            if (s.format == "CSV") Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("," to "Comma", ";" to "Semicolon", "\t" to "Tab").forEach { (d, l) -> FilterChip(s.csvDelimiter == d, { vm.update { it.copy(csvDelimiter = d) } }, label = { Text(l) }) }
            }
        }
    }
}

@Composable
private fun LabeledSlider(label: String, value: String, current: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column(Modifier.padding(top = 8.dp)) {
        Row { Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f)); Text(value, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
        Slider(current, onChange, valueRange = range)
    }
}

@Composable
private fun ToggleRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f)); Switch(value, onChange)
    }
}

// ---------------------------------------------------------------- Export preview & downloads

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val exports: ExportRepository,
    val files: FileStore,
) : ViewModel() {
    val all = exports.downloads().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    fun item(id: String) = exports.download(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    fun retry(id: String) = viewModelScope.launch { exports.retry(id) }
    fun delete(id: String) = viewModelScope.launch { exports.delete(id) }
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()
    fun saveToDownloads(d: DownloadEntity) = viewModelScope.launch {
        val f = d.localPath?.let(::File) ?: return@launch
        val uri = files.saveToPublicDownloads(f, d.mimeType, d.fileName)
        _message.value = if (uri != null) "Saved to Downloads/Scriptum" else "On this Android version use Share to save the file."
    }
    fun clearMessage() { _message.value = null }
}

@Composable
fun ExportPreviewScreen(nav: Nav, downloadId: String, vm: DownloadsViewModel = hiltViewModel()) {
    val flow = remember(downloadId) { vm.item(downloadId) }
    val d by flow.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); vm.clearMessage() } }
    val context = LocalContext.current
    val item = d
    Scaffold(
        topBar = {
            AppTopBar("Export preview", onBack = { nav.back() }, subtitle = item?.fileName) {
                if (item?.state == DownloadState.COMPLETED && item.localPath != null) {
                    IconButton(onClick = { context.startActivity(vm.files.shareIntent(File(item.localPath), item.mimeType)) }) { Icon(Icons.Default.Share, "Share file") }
                    IconButton(onClick = { vm.saveToDownloads(item) }) { Icon(Icons.Default.SaveAlt, "Save to Downloads") }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        when {
            item == null -> LoadingState(modifier = Modifier.padding(padding))
            item.state == DownloadState.DOWNLOADING -> LoadingState(item.error ?: "Downloading generated ${item.format}…", Modifier.padding(padding))
            item.state == DownloadState.FAILED -> ErrorState(item.error ?: "Download failed", { vm.retry(item.id) }, Modifier.padding(padding))
            else -> Column(Modifier.padding(padding).fillMaxSize().padding(16.dp)) {
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(item.fileName, style = MaterialTheme.typography.titleMedium)
                            Text("${item.format} · ${formatBytes(item.sizeBytes)}", style = MaterialTheme.typography.bodySmall)
                        }
                        StatusPill("Verified", SuccessGreen)
                    }
                    item.validationNotes?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp)) }
                }
                Spacer(Modifier.height(12.dp))
                Box(Modifier.weight(1f).fillMaxWidth()) { FileContentPreview(item) }
                Spacer(Modifier.height(12.dp))
                Button(onClick = {
                    try { context.startActivity(vm.files.viewIntent(File(item.localPath!!), item.mimeType)) }
                    catch (_: ActivityNotFoundException) { vm.saveToDownloads(item) }
                }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.OpenInNew, null); Spacer(Modifier.width(8.dp)); Text("Open with another app") }
            }
        }
    }
}

@Composable
private fun FileContentPreview(d: DownloadEntity) {
    val file = d.localPath?.let(::File) ?: return
    when (d.format.uppercase()) {
        "PDF" -> {
            val pages = produceState<List<Bitmap>?>(null, file) { value = withContext(Dispatchers.IO) { renderPdf(file, 6) } }.value
            if (pages == null) LoadingState("Rendering PDF…")
            else LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(pages) { b -> Image(b.asImageBitmap(), "PDF page", Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant)) }
            }
        }
        "TXT", "CSV", "HTML", "JSON" -> {
            val text = produceState<String?>(null, file) { value = withContext(Dispatchers.IO) { file.bufferedReader().use { r -> CharArray(20000).let { buf -> val n = r.read(buf); if (n > 0) String(buf, 0, n) else "" } } } }.value
            SectionCard(Modifier.fillMaxSize()) {
                Text(text ?: "…", style = MonoStyle, modifier = Modifier.verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()))
            }
        }
        else -> SectionCard {
            Text("${d.format} files open in Word, Excel, PowerPoint, Google Docs/Sheets/Slides or WPS. Use “Open with another app” or share the file.", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Renders the first [max] pages with the platform PdfRenderer (memory-bounded width). */
private fun renderPdf(file: File, max: Int): List<Bitmap> {
    val out = mutableListOf<Bitmap>()
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
        PdfRenderer(pfd).use { r ->
            for (i in 0 until minOf(max, r.pageCount)) {
                r.openPage(i).use { page ->
                    val width = 1080
                    val height = (width.toFloat() / page.width * page.height).toInt()
                    val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(android.graphics.Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    out += bmp
                }
            }
        }
    }
    return out
}

@Composable
fun DownloadsScreen(nav: Nav, vm: DownloadsViewModel = hiltViewModel()) {
    val items by vm.all.collectAsStateWithLifecycle()
    val context = LocalContext.current
    Scaffold(topBar = { AppTopBar("Download manager", onBack = { nav.back() }, subtitle = "${items.size} file(s) · stored privately on this device") }) { padding ->
        if (items.isEmpty()) {
            ai.scriptum.ocr.ui.components.EmptyState("No downloads", "Exports, marksheets and library archives you download appear here.", Icons.Default.Download, modifier = Modifier.padding(padding))
            return@Scaffold
        }
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items, key = { it.id }) { d ->
                Card(onClick = { if (d.state == DownloadState.COMPLETED) nav.go(Route.ExportPreview(d.id)) }) {
                    ListItem(
                        headlineContent = { Text(d.fileName) },
                        supportingContent = {
                            Text(when (d.state) {
                                DownloadState.DOWNLOADING -> d.error ?: "Downloading…"
                                DownloadState.FAILED -> d.error ?: "Failed"
                                DownloadState.COMPLETED -> "${d.format} · ${formatBytes(d.sizeBytes)} · ${ai.scriptum.ocr.ui.components.prettyMillis(d.createdAt)}"
                            })
                        },
                        leadingContent = { if (d.state == DownloadState.DOWNLOADING) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) else StatusPill(d.format, MaterialTheme.colorScheme.primary) },
                        trailingContent = {
                            Row {
                                if (d.state == DownloadState.FAILED) IconButton(onClick = { vm.retry(d.id) }) { Icon(Icons.Default.Refresh, "Retry download") }
                                if (d.state == DownloadState.COMPLETED && d.localPath != null) IconButton(onClick = { context.startActivity(vm.files.shareIntent(File(d.localPath), d.mimeType)) }) { Icon(Icons.Default.Share, "Share") }
                                IconButton(onClick = { vm.delete(d.id) }) { Icon(Icons.Default.Delete, "Delete") }
                            }
                        },
                    )
                }
            }
        }
    }
}
