package ai.scriptum.ocr.ui.settings

import ai.scriptum.ocr.BuildConfig
import ai.scriptum.ocr.core.crash.CrashReporter
import ai.scriptum.ocr.core.files.FileStore
import ai.scriptum.ocr.data.prefs.SettingsRepository
import ai.scriptum.ocr.data.prefs.ThemeMode
import ai.scriptum.ocr.data.repo.AuthRepository
import ai.scriptum.ocr.ui.components.AppTopBar
import ai.scriptum.ocr.ui.components.SectionCard
import ai.scriptum.ocr.ui.components.formatBytes
import ai.scriptum.ocr.ui.navigation.Nav
import ai.scriptum.ocr.ui.ocr.OCR_PROFILES
import ai.scriptum.ocr.work.SyncWorker
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.work.WorkManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repo: SettingsRepository,
    private val auth: AuthRepository,
    val files: FileStore,
    private val workManager: WorkManager,
) : ViewModel() {
    val settings = repo.settings
    private val _status = MutableStateFlow<String?>(null)
    val status = _status.asStateFlow()
    private val _cache = MutableStateFlow(files.cacheSizeBytes())
    val cache = _cache.asStateFlow()
    private val _crashes = MutableStateFlow(CrashReporter.reports())
    val crashes = _crashes.asStateFlow()

    fun setUrl(u: String) = viewModelScope.launch {
        repo.setBaseUrl(u)
        _status.value = "Testing…"
        _status.value = auth.health().fold({ "Connected ✓ ${if (it.ocrReady || it.geminiConfigured) "OCR engine ready" else "(the server's OCR engine is not ready)"}" }, { "Not reachable: ${it.message}" })
    }
    fun theme(t: ThemeMode) = viewModelScope.launch { repo.setTheme(t) }
    fun wifiOnly(v: Boolean) = viewModelScope.launch { repo.setWifiOnly(v) }
    fun autoCapture(v: Boolean) = viewModelScope.launch { repo.setAutoCapture(v) }
    fun profile(v: String) = viewModelScope.launch { repo.setDefaultProfile(v) }
    fun mode(v: String) = viewModelScope.launch { repo.setDefaultMode(v) }
    fun syncNow() { SyncWorker.syncNow(workManager); _status.value = "Sync scheduled" }
    fun clearCache() { files.clearScratch(); _cache.value = files.cacheSizeBytes() }
    fun clearCrashes() { CrashReporter.clear(); _crashes.value = emptyList() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(nav: Nav, vm: SettingsViewModel = hiltViewModel()) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val cache by vm.cache.collectAsStateWithLifecycle()
    val crashes by vm.crashes.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var url by remember(s.apiBaseUrl) { mutableStateOf(s.apiBaseUrl) }

    Scaffold(topBar = { AppTopBar("Settings", onBack = { nav.back() }) }) { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 720.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SectionCard(title = "Server") {
                OutlinedTextField(url, { url = it }, label = { Text("OCR server URL") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { vm.setUrl(url) }) { Text("Save & test") }
                    TextButton(onClick = { vm.syncNow() }) { Text("Sync now") }
                }
                status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (!url.startsWith("https://") && !BuildConfig.FLAVOR.contains("dev")) Text("Production builds only allow HTTPS servers.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            SectionCard(title = "Appearance") {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    ThemeMode.entries.forEachIndexed { i, t ->
                        SegmentedButton(s.themeMode == t, { vm.theme(t) }, SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size)) { Text(t.name.lowercase().replaceFirstChar { it.uppercase() }) }
                    }
                }
            }
            SectionCard(title = "Scanning & OCR") {
                Toggle("Auto-capture when the page is steady", s.autoCapture, vm::autoCapture)
                Toggle("Upload only on Wi-Fi", s.wifiOnlyUploads, vm::wifiOnly)
                Text("Default profile", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OCR_PROFILES.forEach { (id, l) -> FilterChip(s.defaultProfile == id, { vm.profile(id) }, label = { Text(l) }) } }
                Text("Default workspace", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("general", "library", "school").forEach { m -> FilterChip(s.defaultMode == m, { vm.mode(m) }, label = { Text(m.replaceFirstChar { it.uppercase() }) }) } }
            }
            OcrEngineCard()
            SectionCard(title = "Offline capabilities") {
                Text("Available offline on this device:", style = MaterialTheme.typography.labelLarge)
                Text("• Camera scanning, live edge detection, auto-capture\n• Crop, perspective correction, rotation, enhancement filters\n• PDF creation from scans\n• Text recognition for Latin and Devanagari scripts, also live in the camera (ML Kit, bundled models)\n• Language identification of recognised text\n• Saved OCR history, library catalogue, downloads, text editing\n• Upload queue with automatic retry", style = MaterialTheme.typography.bodySmall)
                Text("Requires internet (Scriptum server):", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                Text("• Handwriting recognition\n• Telugu, Tamil, Arabic, Korean, Chinese, Japanese and Cyrillic (live in the camera except Chinese and Japanese)\n• Kannada, Malayalam, Bengali, Gujarati and other scripts (cloud engine only)\n• Tables, equations, layout and document understanding\n• Book metadata, library search, answer-sheet evaluation\n• Export to PDF/DOCX/XLSX/PPTX/CSV/TXT", style = MaterialTheme.typography.bodySmall)
            }
            SectionCard(title = "Storage & privacy") {
                Text("Local data is stored in an encrypted database (SQLCipher) with keys held in Android Keystore. The sign-in token is encrypted the same way and never backed up.", style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Working files: ${formatBytes(cache)}", Modifier.weight(1f))
                    OutlinedButton(onClick = { vm.clearCache() }) { Text("Clear cache") }
                }
            }
            SectionCard(title = "Diagnostics") {
                Text("${crashes.size} crash report(s) stored locally. Nothing is sent automatically.", style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(onClick = { crashes.firstOrNull()?.let { context.startActivity(vm.files.shareIntent(it, "text/plain")) } }, enabled = crashes.isNotEmpty()) { Text("Share latest") }
                    TextButton(onClick = { vm.clearCrashes() }, enabled = crashes.isNotEmpty()) { Text("Clear") }
                }
            }
            SectionCard(title = "About") {
                Text("Scriptum AI ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${BuildConfig.FLAVOR} ${BuildConfig.BUILD_TYPE}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun Toggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) { Text(label, Modifier.weight(1f)); Switch(value, onChange) }
}
