package ai.scriptum.ocr.ui.scanner

import ai.scriptum.ocr.core.crash.CrashReporter
import ai.scriptum.ocr.core.files.FileStore
import ai.scriptum.ocr.data.prefs.SettingsRepository
import ai.scriptum.ocr.ondevice.LiveScript
import ai.scriptum.ocr.ondevice.LiveTextReader
import ai.scriptum.ocr.ondevice.LiveTextState
import ai.scriptum.ocr.scanner.DocumentDetector
import ai.scriptum.ocr.scanner.ImageProcessor
import ai.scriptum.ocr.scanner.Quad
import ai.scriptum.ocr.scanner.ScanPage
import ai.scriptum.ocr.scanner.ScanPurpose
import ai.scriptum.ocr.scanner.ScanSession
import ai.scriptum.ocr.ui.navigation.Nav
import ai.scriptum.ocr.ui.navigation.Route
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import javax.inject.Inject

data class CameraUiState(
    val liveQuad: Quad? = null,
    /** Size of the analysed frame after rotation; used to map quad points onto the preview. */
    val frameW: Int = 0,
    val frameH: Int = 0,
    val stableProgress: Float = 0f,
    val capturing: Boolean = false,
    val autoCapture: Boolean = true,
    val flashMode: Int = ImageCapture.FLASH_MODE_OFF,
    val torch: Boolean = false,
    val message: String? = null,
)

@HiltViewModel
class CameraViewModel @Inject constructor(
    val session: ScanSession,
    private val detector: DocumentDetector,
    private val processor: ImageProcessor,
    private val files: FileStore,
    private val liveText: LiveTextReader,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val _ui = MutableStateFlow(CameraUiState(autoCapture = settings.settings.value.autoCapture))
    val ui = _ui.asStateFlow()
    val pages = session.pages
    val live = liveText.state

    init { settings.settings.value.liveScript?.let(liveText::setScript) }

    private val history = ArrayDeque<Pair<Long, Quad>>()
    private var lastAutoQuad: Quad? = null
    private var analysisBusy = false

    fun begin(purpose: ScanPurpose, examId: String?) {
        // Continue an unfinished scan of the same purpose; otherwise start fresh.
        if (session.pages.value.isEmpty() || session.purpose != purpose || session.examId != examId) session.start(purpose, examId)
    }

    /** Called on the analysis executor for every frame (KEEP_ONLY_LATEST drops frames while busy). */
    fun analyze(image: ImageProxy, requestCapture: () -> Unit) {
        if (analysisBusy) { image.close(); return }
        analysisBusy = true
        try {
            val plane = image.planes[0]
            val gray = detector.grayFromYPlane(plane.buffer, image.width, image.height, plane.rowStride)
            val raw = detector.detect(gray)
            gray.release()
            val rot = image.imageInfo.rotationDegrees
            val quad = raw?.rotated(rot)
            val (fw, fh) = if (rot % 180 == 0) image.width to image.height else image.height to image.width
            val now = System.currentTimeMillis()
            if (quad != null) history.addLast(now to quad) else history.clear()
            while (history.isNotEmpty() && now - history.first().first > STABLE_MS) history.removeFirst()
            val span = if (history.size > 1) now - history.first().first else 0L
            val stable = quad != null && history.size > 3 && history.all { it.second.maxDistanceTo(quad) < STABLE_EPS }
            val progress = if (stable) (span.toFloat() / STABLE_MS).coerceIn(0f, 1f) else 0f
            val movedSinceLast = lastAutoQuad == null || quad == null || lastAutoQuad!!.maxDistanceTo(quad) > 0.12f
            if (quad == null) lastAutoQuad = null
            _ui.update { it.copy(liveQuad = quad, frameW = fw, frameH = fh, stableProgress = progress) }
            val s = _ui.value
            // Auto-capture would interrupt someone who is reading live text.
            if (s.autoCapture && !live.value.enabled && !s.capturing && progress >= 0.98f && movedSinceLast && quad != null) {
                lastAutoQuad = quad
                history.clear()
                requestCapture()
            }
            if (liveText.wantsFrame() && !s.capturing) liveText.submit(viewModelScope, image.toBitmap(), rot)
        } catch (t: Throwable) {
            CrashReporter.record(t, "frame analysis")
        } finally {
            analysisBusy = false
            image.close()
        }
    }

    fun newCaptureFile(): File = files.newScanFile()

    fun onCaptureStarted() = _ui.update { it.copy(capturing = true) }

    fun onCaptured(file: File) = viewModelScope.launch {
        try {
            val (quad, sharp) = withContext(Dispatchers.Default) {
                val bmp = processor.load(file.absolutePath, 1400)
                val q = detector.detect(bmp) ?: Quad.inset(0.02f)
                val s = detector.sharpness(bmp)
                bmp.recycle()
                q to s
            }
            session.add(ScanPage(originalPath = file.absolutePath, quad = quad, sharpness = sharp))
            _ui.update { it.copy(capturing = false, message = if (sharp < BLUR_THRESHOLD) "Page looks blurry. Hold steady or retake from review." else null) }
        } catch (t: Throwable) {
            _ui.update { it.copy(capturing = false, message = "Couldn't process photo: ${t.message}") }
        }
    }

    fun onCaptureFailed(msg: String) = _ui.update { it.copy(capturing = false, message = msg) }
    fun toggleAuto() = _ui.update { it.copy(autoCapture = !it.autoCapture) }
    fun cycleFlash() = _ui.update {
        it.copy(flashMode = when (it.flashMode) {
            ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
            ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
            else -> ImageCapture.FLASH_MODE_OFF
        })
    }
    fun toggleLiveText() = liveText.setEnabled(!live.value.enabled)
    fun togglePauseLiveText() = liveText.togglePause()
    fun setLiveScript(script: LiveScript) {
        liveText.setScript(script)
        viewModelScope.launch { settings.setLiveScript(script) }
    }
    fun toggleTorch() = _ui.update { it.copy(torch = !it.torch) }
    fun dismissMessage() = _ui.update { it.copy(message = null) }

    private companion object {
        const val STABLE_MS = 1300L
        const val STABLE_EPS = 0.025f
        const val BLUR_THRESHOLD = 60.0
    }
}

@Composable
fun CameraScannerScreen(nav: Nav, purpose: String, examId: String?, vm: CameraViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val scanPurpose = runCatching { ScanPurpose.valueOf(purpose) }.getOrDefault(ScanPurpose.GENERAL)
    LaunchedEffect(purpose, examId) { vm.begin(scanPurpose, examId) }

    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var askedOnce by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it; askedOnce = true }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }

    if (!granted) {
        Column(Modifier.fillMaxSize().background(Color.Black).padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Camera access is needed to scan documents.", color = Color.White, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(16.dp))
            Button(onClick = {
                if (askedOnce) context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                else launcher.launch(Manifest.permission.CAMERA)
            }) { Text(if (askedOnce) "Open app settings" else "Allow camera") }
            Spacer(Modifier.height(8.dp))
            Button(onClick = { nav.replace(Route.Import(purpose, examId)) }) { Text("Pick from gallery instead") }
        }
        return
    }
    CameraContent(nav, vm, purpose, examId)
}

@Composable
private fun CameraContent(nav: Nav, vm: CameraViewModel, purpose: String, examId: String?) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val ui by vm.ui.collectAsStateWithLifecycle()
    val pages by vm.pages.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var camera by remember { mutableStateOf<Camera?>(null) }

    val capture: () -> Unit = capture@{
        val ic = imageCapture ?: return@capture
        if (vm.ui.value.capturing) return@capture
        vm.onCaptureStarted()
        val file = vm.newCaptureFile()
        ic.takePicture(
            ImageCapture.OutputFileOptions.Builder(file).build(),
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) { vm.onCaptured(file) }
                override fun onError(exception: ImageCaptureException) { vm.onCaptureFailed("Capture failed: ${exception.message}") }
            },
        )
    }

    DisposableEffect(lifecycleOwner) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            val provider = providerFuture.get()
            val selector = ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build()
            val preview = Preview.Builder().setResolutionSelector(selector).build().also { it.surfaceProvider = previewView.surfaceProvider }
            val ic = ImageCapture.Builder()
                .setResolutionSelector(selector)
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setFlashMode(vm.ui.value.flashMode)
                .build()
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    // The default 640x480 is enough to find a page but too coarse to read its text.
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO))
                        .setResolutionStrategy(ResolutionStrategy(Size(1280, 960), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                        .build(),
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                .build()
            analysis.setAnalyzer(analysisExecutor) { img -> vm.analyze(img) { ContextCompat.getMainExecutor(context).execute { capture() } } }
            runCatching {
                provider.unbindAll()
                camera = provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, ic, analysis)
                imageCapture = ic
            }.onFailure { vm.onCaptureFailed("Camera unavailable: ${it.message}") }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            runCatching { providerFuture.get().unbindAll() }
            analysisExecutor.shutdown()
        }
    }

    LaunchedEffect(ui.flashMode, imageCapture) { imageCapture?.flashMode = ui.flashMode }
    LaunchedEffect(ui.torch, camera) { camera?.cameraControl?.enableTorch(ui.torch) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView({ previewView }, Modifier.fillMaxSize())
        if (live.enabled) LiveTextOverlay(live, ui.frameW, ui.frameH) else QuadOverlay(ui)

        // Top controls
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { nav.back() }) { Icon(Icons.Default.Close, "Close scanner", tint = Color.White) }
            Spacer(Modifier.weight(1f))
            FilterChip(selected = live.enabled, onClick = vm::toggleLiveText, label = { Text("Live text") })
            Spacer(Modifier.width(8.dp))
            if (!live.enabled) FilterChip(
                selected = ui.autoCapture, onClick = vm::toggleAuto,
                label = { Text(if (ui.autoCapture) "Auto capture" else "Manual") },
            )
            IconButton(onClick = vm::cycleFlash) {
                Icon(
                    when (ui.flashMode) { ImageCapture.FLASH_MODE_AUTO -> Icons.Default.FlashAuto; ImageCapture.FLASH_MODE_ON -> Icons.Default.FlashOn; else -> Icons.Default.FlashOff },
                    "Flash mode", tint = Color.White,
                )
            }
            IconButton(onClick = vm::toggleTorch) { Icon(Icons.Default.FlashlightOn, if (ui.torch) "Turn torch off" else "Turn torch on", tint = if (ui.torch) Color(0xFFFFD54F) else Color.White) }
        }

        if (live.enabled) LiveScriptPicker(live.script, vm::setLiveScript, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 60.dp))

        // Hint / message
        if (!live.enabled || ui.message != null) Column(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = if (live.enabled) 124.dp else 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val hint = when {
                ui.message != null -> ui.message!!
                ui.capturing -> "Capturing…"
                ui.liveQuad == null -> "Point at a document"
                ui.autoCapture -> "Hold steady…"
                else -> "Document detected — tap to capture"
            }
            Surface(color = Color.Black.copy(alpha = 0.55f), shape = RoundedCornerShape(50), modifier = Modifier.clickable { vm.dismissMessage() }) {
                Text(hint, color = Color.White, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            if (live.enabled) LiveTextPanel(live, onPause = vm::togglePauseLiveText)
            // Bottom controls
            Row(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.45f)).navigationBarsPadding().padding(20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                // Last page thumbnail / gallery
                Box(Modifier.size(56.dp)) {
                    val last = pages.lastOrNull()
                    if (last != null) {
                        val bmp = remember(last.originalPath) { runCatching { android.graphics.BitmapFactory.decodeFile(last.originalPath, android.graphics.BitmapFactory.Options().apply { inSampleSize = 16 }) }.getOrNull() }
                        BadgedBox(badge = { Badge { Text("${pages.size}") } }) {
                            if (bmp != null) Image(bmp.asImageBitmap(), "Captured pages", Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)).border(2.dp, Color.White, RoundedCornerShape(10.dp)).clickable { nav.go(Route.ScanReview) }, contentScale = ContentScale.Crop)
                        }
                    } else {
                        IconButton(onClick = { nav.replace(Route.Import(purpose, examId)) }, Modifier.size(56.dp)) { Icon(Icons.Default.PhotoLibrary, "Import from gallery", tint = Color.White) }
                    }
                }
                ShutterButton(progress = ui.stableProgress, busy = ui.capturing, onClick = capture)
                AnimatedVisibility(pages.isNotEmpty()) {
                    IconButton(
                        onClick = { nav.go(Route.ScanReview) },
                        modifier = Modifier.size(56.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                    ) { Icon(Icons.Default.Check, "Review ${pages.size} pages", tint = Color.White) }
                }
                if (pages.isEmpty()) Spacer(Modifier.width(56.dp))
            }
        }
    }
}

@Composable
private fun ShutterButton(progress: Float, busy: Boolean, onClick: () -> Unit) {
    val ring by animateFloatAsState(progress, label = "ring")
    Box(Modifier.size(80.dp).clickable(enabled = !busy, onClick = onClick), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(Color.White, style = Stroke(5.dp.toPx()))
            if (ring > 0f) drawArc(Color(0xFF00E5B0), -90f, 360f * ring, false, style = Stroke(5.dp.toPx()))
        }
        Box(Modifier.size(62.dp).clip(CircleShape).background(if (busy) Color.Gray else Color.White), contentAlignment = Alignment.Center) {
            if (busy) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
        }
    }
}

/** Draws the live detected document outline, mapped with the same centre-crop as PreviewView.FILL_CENTER. */
@Composable
private fun QuadOverlay(ui: CameraUiState) {
    val quad = ui.liveQuad ?: return
    if (ui.frameW == 0 || ui.frameH == 0) return
    val color = if (ui.stableProgress > 0.5f) Color(0xFF00E5B0) else Color(0xFF4D8BFF)
    Canvas(Modifier.fillMaxSize()) {
        val scale = maxOf(size.width / ui.frameW, size.height / ui.frameH)
        val dx = (size.width - ui.frameW * scale) / 2f
        val dy = (size.height - ui.frameH * scale) / 2f
        val pts = quad.points.map { Offset(it.x * ui.frameW * scale + dx, it.y * ui.frameH * scale + dy) }
        val path = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) }; close() }
        drawPath(path, color.copy(alpha = 0.22f))
        drawPath(path, color, style = Stroke(3.dp.toPx()))
        pts.forEach { drawCircle(color, 7.dp.toPx(), it) }
    }
}
