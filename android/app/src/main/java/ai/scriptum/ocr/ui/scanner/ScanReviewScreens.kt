package ai.scriptum.ocr.ui.scanner

import ai.scriptum.ocr.core.files.FileStore
import ai.scriptum.ocr.scanner.ImageProcessor
import ai.scriptum.ocr.scanner.PdfBuilder
import ai.scriptum.ocr.scanner.Quad
import ai.scriptum.ocr.scanner.ScanFilter
import ai.scriptum.ocr.scanner.ScanPage
import ai.scriptum.ocr.scanner.ScanSession
import ai.scriptum.ocr.ui.components.AppTopBar
import ai.scriptum.ocr.ui.components.EmptyState
import ai.scriptum.ocr.ui.navigation.Nav
import ai.scriptum.ocr.ui.navigation.Route
import ai.scriptum.ocr.ui.ocr.OcrDraft
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlin.math.hypot

@HiltViewModel
class ScanReviewViewModel @Inject constructor(
    val session: ScanSession,
    private val processor: ImageProcessor,
    private val pdf: PdfBuilder,
    private val files: FileStore,
    private val draft: OcrDraft,
) : ViewModel() {
    val pages = session.pages
    private val _busy = MutableStateFlow<String?>(null)
    val busy = _busy.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    fun delete(id: String) = session.remove(id)
    fun move(from: Int, to: Int) = session.move(from, to)

    /** Applies crop/perspective/rotation/filter to any page that hasn't been processed with its current settings. */
    private suspend fun processAll(): List<File> {
        val out = mutableListOf<File>()
        session.pages.value.forEachIndexed { i, p ->
            _busy.value = "Enhancing page ${i + 1} of ${session.pages.value.size}…"
            val target = p.processedPath?.let(::File)?.takeIf { it.exists() }
                ?: processor.process(p.originalPath, p.quad, p.rotation, p.filter, files.newScanFile()).also {
                    session.replace(p.copy(processedPath = it.absolutePath))
                }
            out += target
        }
        return out
    }

    fun createPdf(onReady: (File) -> Unit) = viewModelScope.launch {
        runCatching {
            val processed = processAll()
            _busy.value = "Building PDF…"
            val name = "Scan_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())}.pdf"
            pdf.build(processed, File(files.exportsDir, name))
        }.onSuccess { _busy.value = null; onReady(it) }
            .onFailure { _busy.value = null; _message.value = "PDF failed: ${it.message}" }
    }

    fun continueToOcr(onReady: () -> Unit) = viewModelScope.launch {
        runCatching {
            val processed = processAll()
            _busy.value = "Preparing upload…"
            val queued = processed.mapIndexed { i, f -> OcrDraft.Item(files.copyFileToQueue(f), "image/jpeg", "page_${i + 1}.jpg") }
            draft.set(queued, session.purpose, fromScanner = true, examId = session.examId)
        }.onSuccess { _busy.value = null; onReady() }
            .onFailure { _busy.value = null; _message.value = "Couldn't prepare pages: ${it.message}" }
    }

    fun shareIntent(file: File) = files.shareIntent(file, "application/pdf")
    fun clearMessage() { _message.value = null }
}

@Composable
private fun rememberThumb(path: String?, sample: Int = 8): Bitmap? = produceState<Bitmap?>(null, path) {
    value = path?.let {
        withContext(Dispatchers.IO) {
            runCatching { android.graphics.BitmapFactory.decodeFile(it, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) }.getOrNull()
        }
    }
}.value

@Composable
fun ScanReviewScreen(nav: Nav, vm: ScanReviewViewModel = hiltViewModel()) {
    val pages by vm.pages.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); vm.clearMessage() } }

    Scaffold(
        topBar = {
            AppTopBar("Review scan", onBack = { nav.back() }, subtitle = "${pages.size} page(s) · tap a page to crop, rotate or enhance") {
                IconButton(onClick = { vm.createPdf { context.startActivity(vm.shareIntent(it)) } }, enabled = pages.isNotEmpty() && busy == null) {
                    Icon(Icons.Default.PictureAsPdf, "Create and share PDF")
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { nav.back() }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.AddAPhoto, null); Spacer(Modifier.size(8.dp)); Text("Add page")
                }
                Button(onClick = { vm.continueToOcr { nav.go(Route.OcrSetup) } }, enabled = pages.isNotEmpty() && busy == null, modifier = Modifier.weight(1f)) {
                    Text("Recognize text"); Spacer(Modifier.size(8.dp)); Icon(Icons.AutoMirrored.Filled.ArrowForward, null)
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            if (pages.isEmpty()) {
                EmptyState("No pages", "Capture pages with the camera first.", Icons.Default.AddAPhoto, "Open camera", { nav.back() })
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(150.dp),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(pages, key = { _, p -> p.id }) { i, p -> PageTile(i, p, pages.size, vm, nav) }
                }
            }
            if (busy != null) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)), contentAlignment = Alignment.Center) {
                    Card { Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(24.dp)); Spacer(Modifier.size(12.dp)); Text(busy!!) } }
                }
            }
        }
    }
}

@Composable
private fun PageTile(index: Int, p: ScanPage, total: Int, vm: ScanReviewViewModel, nav: Nav) {
    val thumb = rememberThumb(p.processedPath ?: p.originalPath)
    Card(onClick = { nav.go(Route.PageEdit(p.id)) }) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.75f).background(MaterialTheme.colorScheme.surfaceVariant)) {
            if (thumb != null) Image(thumb.asImageBitmap(), "Page ${index + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Text("${index + 1}", Modifier.align(Alignment.TopStart).padding(6.dp).background(Color.Black.copy(alpha = 0.6f), MaterialTheme.shapes.small).padding(horizontal = 8.dp, vertical = 2.dp), color = Color.White)
            if ((p.sharpness ?: 999.0) < 60.0) Icon(Icons.Default.Warning, "Blurry page", tint = Color(0xFFFFB300), modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            IconButton(onClick = { vm.move(index, index - 1) }, enabled = index > 0) { Icon(Icons.Default.ChevronLeft, "Move earlier") }
            IconButton(onClick = { nav.go(Route.PageEdit(p.id)) }) { Icon(Icons.Default.Edit, "Edit page") }
            IconButton(onClick = { vm.delete(p.id); nav.back() }) { Icon(Icons.Default.Refresh, "Retake page") }
            IconButton(onClick = { vm.delete(p.id) }) { Icon(Icons.Default.Delete, "Delete page") }
            IconButton(onClick = { vm.move(index, index + 1) }, enabled = index < total - 1) { Icon(Icons.Default.ChevronRight, "Move later") }
        }
    }
}

// ---------------------------------------------------------------- Page edit (preprocessing)

@HiltViewModel
class PageEditViewModel @Inject constructor(
    private val session: ScanSession,
    private val processor: ImageProcessor,
    private val detector: ai.scriptum.ocr.scanner.DocumentDetector,
    private val files: FileStore,
) : ViewModel() {
    private val _source = MutableStateFlow<Bitmap?>(null)
    val source = _source.asStateFlow()
    private val _preview = MutableStateFlow<Bitmap?>(null)
    val preview = _preview.asStateFlow()
    private val _page = MutableStateFlow<ScanPage?>(null)
    val page = _page.asStateFlow()
    private val _saving = MutableStateFlow(false)
    val saving = _saving.asStateFlow()

    fun load(id: String) {
        if (_page.value?.id == id) return
        val p = session.get(id) ?: return
        _page.value = p
        viewModelScope.launch { _source.value = processor.load(p.originalPath, 1400); renderPreview() }
    }

    fun setQuad(q: Quad) { _page.value = _page.value?.copy(quad = q, processedPath = null) }
    fun autoDetect() { _source.value?.let { b -> detector.detect(b)?.let { setQuad(it); renderPreview() } } }
    fun resetCrop() { setQuad(Quad.FULL); renderPreview() }
    fun rotate(delta: Int) { _page.value = _page.value?.let { it.copy(rotation = (it.rotation + delta + 360) % 360, processedPath = null) }; renderPreview() }
    fun setFilter(f: ScanFilter) { _page.value = _page.value?.copy(filter = f, processedPath = null); renderPreview() }

    fun renderPreview() = viewModelScope.launch(Dispatchers.Default) {
        val src = _source.value ?: return@launch
        val p = _page.value ?: return@launch
        val small = Bitmap.createScaledBitmap(src, src.width / 2, src.height / 2, true)
        val warped = processor.warp(small, p.quad)
        val rotated = processor.rotate(warped, p.rotation)
        _preview.value = processor.applyFilter(rotated, p.filter)
    }

    fun save(onDone: () -> Unit) = viewModelScope.launch {
        val p = _page.value ?: return@launch
        _saving.value = true
        val out = processor.process(p.originalPath, p.quad, p.rotation, p.filter, files.newScanFile())
        p.processedPath?.let { File(it).delete() }
        session.replace(p.copy(processedPath = out.absolutePath))
        _saving.value = false
        onDone()
    }
}

@Composable
fun PageEditScreen(nav: Nav, pageId: String, vm: PageEditViewModel = hiltViewModel()) {
    LaunchedEffect(pageId) { vm.load(pageId) }
    val page by vm.page.collectAsStateWithLifecycle()
    val source by vm.source.collectAsStateWithLifecycle()
    val preview by vm.preview.collectAsStateWithLifecycle()
    val saving by vm.saving.collectAsStateWithLifecycle()
    var cropMode by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            AppTopBar("Edit page", onBack = { nav.back() }) {
                Button(onClick = { vm.save { nav.back() } }, enabled = !saving, modifier = Modifier.padding(end = 8.dp)) { Text(if (saving) "Saving…" else "Apply") }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth().background(Color(0xFF111318)), contentAlignment = Alignment.Center) {
                val p = page
                val src = source
                if (p == null || src == null) CircularProgressIndicator()
                else if (cropMode) CropEditor(src, p.quad) { vm.setQuad(it) }
                else preview?.let { Image(it.asImageBitmap(), "Processed preview", Modifier.fillMaxSize().padding(12.dp), contentScale = ContentScale.Fit) }
            }
            Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                FilterChip(cropMode, { cropMode = true }, label = { Text("Crop") }, leadingIcon = { Icon(Icons.Default.CropFree, null) })
                FilterChip(!cropMode, { cropMode = false; scope.launch { vm.renderPreview() } }, label = { Text("Preview") })
                IconButton(onClick = { vm.autoDetect() }) { Icon(Icons.Default.CenterFocusStrong, "Auto-detect edges") }
                IconButton(onClick = { vm.resetCrop() }) { Icon(Icons.Default.Refresh, "Reset crop") }
                IconButton(onClick = { vm.rotate(-90); cropMode = false }) { Icon(Icons.AutoMirrored.Filled.RotateLeft, "Rotate left") }
                IconButton(onClick = { vm.rotate(90); cropMode = false }) { Icon(Icons.AutoMirrored.Filled.RotateRight, "Rotate right") }
            }
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 12.dp).navigationBarsPadding()) {
                items(ScanFilter.entries) { f ->
                    FilterChip(page?.filter == f, { vm.setFilter(f); cropMode = false }, label = { Text(f.label) })
                }
            }
        }
    }
}

/** Shows the image with four draggable corner handles for manual crop / perspective adjustment. */
@Composable
private fun CropEditor(bitmap: Bitmap, quad: Quad, onChange: (Quad) -> Unit) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
        val ratio = bitmap.width.toFloat() / bitmap.height
        Box(Modifier.aspectRatio(ratio).fillMaxSize()) {
            Image(image, "Original photo", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            var current by remember(quad) { mutableStateOf(quad) }
            var active by remember { mutableStateOf(-1) }
            Canvas(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { pos ->
                            val pts = current.points.map { Offset(it.x * size.width, it.y * size.height) }
                            active = pts.indices.minBy { hypot(pts[it].x - pos.x, pts[it].y - pos.y) }
                                .takeIf { hypot(pts[it].x - pos.x, pts[it].y - pos.y) < 120f } ?: -1
                        },
                        onDragEnd = { if (active >= 0) onChange(current); active = -1 },
                        onDragCancel = { active = -1 },
                        onDrag = { change, drag ->
                            if (active < 0) return@detectDragGestures
                            change.consume()
                            val pts = current.points.toMutableList()
                            val p = pts[active]
                            pts[active] = Quad.Pt((p.x + drag.x / size.width).coerceIn(0f, 1f), (p.y + drag.y / size.height).coerceIn(0f, 1f))
                            current = Quad(pts)
                        },
                    )
                },
            ) {
                val pts = current.points.map { Offset(it.x * size.width, it.y * size.height) }
                val path = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) }; close() }
                drawPath(path, Color(0x334D8BFF))
                drawPath(path, Color(0xFF4D8BFF), style = Stroke(2.5.dp.toPx()))
                pts.forEachIndexed { i, o ->
                    drawCircle(Color.White, 13.dp.toPx(), o)
                    drawCircle(if (i == active) Color(0xFF00E5B0) else Color(0xFF1E5EFF), 9.dp.toPx(), o)
                }
            }
        }
    }
}
