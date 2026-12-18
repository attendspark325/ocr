package ai.scriptum.ocr.ui.importer

import ai.scriptum.ocr.core.files.FileStore
import ai.scriptum.ocr.scanner.ScanPurpose
import ai.scriptum.ocr.ui.components.AppTopBar
import ai.scriptum.ocr.ui.components.EmptyState
import ai.scriptum.ocr.ui.components.formatBytes
import ai.scriptum.ocr.ui.navigation.Nav
import ai.scriptum.ocr.ui.navigation.Route
import ai.scriptum.ocr.ui.ocr.OcrDraft
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PickedFile(val uri: Uri, val name: String, val mime: String, val size: Long) {
    val tooLarge get() = size > 30L * 1024 * 1024
}

@HiltViewModel
class ImportViewModel @Inject constructor(
    private val files: FileStore,
    private val draft: OcrDraft,
) : ViewModel() {
    private val _picked = MutableStateFlow<List<PickedFile>>(emptyList())
    val picked = _picked.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    fun add(uris: List<Uri>) {
        val existing = _picked.value.map { it.uri }.toSet()
        _picked.update { it + uris.filterNot { u -> u in existing }.map { u -> PickedFile(u, files.displayName(u), files.mimeType(u), files.size(u)) } }
    }

    fun remove(f: PickedFile) = _picked.update { it - f }

    fun proceed(purpose: String, examId: String?, onReady: () -> Unit) = viewModelScope.launch {
        val list = _picked.value.filterNot { it.tooLarge }
        if (list.isEmpty()) { _error.value = "Pick at least one file under 30 MB."; return@launch }
        _busy.value = true
        runCatching {
            // Copy into app storage so the upload survives restarts and revoked URI permissions.
            list.map { p -> val (f, mime) = files.copyToQueue(p.uri); OcrDraft.Item(f, mime, p.name) }
        }.onSuccess { items ->
            val sp = when (purpose) { "BATCH" -> ScanPurpose.GENERAL; else -> runCatching { ScanPurpose.valueOf(purpose) }.getOrDefault(ScanPurpose.GENERAL) }
            draft.set(items, sp, fromScanner = false, examId = examId)
            draft.batch = purpose == "BATCH" || (sp == ScanPurpose.EXAM && items.size > 1)
            _busy.value = false
            onReady()
        }.onFailure { _busy.value = false; _error.value = "Couldn't read file: ${it.message}" }
    }
}

private val DOC_MIME_TYPES = arrayOf(
    "application/pdf", "image/*", "text/plain", "text/csv",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "application/msword", "application/vnd.ms-excel",
)

@Composable
fun ImportScreen(nav: Nav, purpose: String, examId: String?, vm: ImportViewModel = hiltViewModel()) {
    val picked by vm.picked.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    // Android Photo Picker: no storage permission required.
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { vm.add(it) }
    val docPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.add(it) }
    val title = when (purpose) { "BATCH" -> "Batch upload"; "EXAM" -> "Upload answer sheets"; "LIBRARY" -> "Import book pages"; else -> "Upload files" }

    Scaffold(
        topBar = { AppTopBar(title, onBack = { nav.back() }, subtitle = "Images, PDF, Word, Excel, PowerPoint, TXT, CSV · max 30 MB each") },
        bottomBar = {
            Column(Modifier.navigationBarsPadding().padding(16.dp)) {
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Button(onClick = { vm.proceed(purpose, examId) { nav.replace(Route.OcrSetup) } }, enabled = picked.isNotEmpty() && !busy, modifier = Modifier.fillMaxWidth()) {
                    Text(if (busy) "Preparing…" else "Continue with ${picked.size} file(s)")
                }
            }
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.PhotoLibrary, null); Spacer(Modifier.size(8.dp)); Text("Gallery")
                    }
                    OutlinedButton(onClick = { docPicker.launch(DOC_MIME_TYPES) }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.FileUpload, null); Spacer(Modifier.size(8.dp)); Text("Files")
                    }
                }
            }
            if (picked.isEmpty()) {
                item { EmptyState("Nothing selected", "Choose photos from your gallery or documents from storage.", Icons.Default.FileUpload) }
            }
            items(picked, key = { it.uri.toString() }) { f ->
                ListItem(
                    headlineContent = { Text(f.name) },
                    supportingContent = {
                        Text(if (f.tooLarge) "Too large (${formatBytes(f.size)}) — server limit is 30 MB" else "${f.mime} · ${if (f.size >= 0) formatBytes(f.size) else "size unknown"}",
                            color = if (f.tooLarge) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    leadingContent = { Icon(if (f.tooLarge) Icons.Default.Warning else if (f.mime.startsWith("image/")) Icons.Default.Image else Icons.Default.Description, null) },
                    trailingContent = { IconButton(onClick = { vm.remove(f) }) { Icon(Icons.Default.Close, "Remove ${f.name}") } },
                )
            }
        }
    }
}
