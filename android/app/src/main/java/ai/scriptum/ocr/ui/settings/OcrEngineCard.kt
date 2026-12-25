package ai.scriptum.ocr.ui.settings

import ai.scriptum.ocr.data.remote.dto.EngineStatus
import ai.scriptum.ocr.data.remote.dto.EngineUpdate
import ai.scriptum.ocr.data.repo.AuthRepository
import ai.scriptum.ocr.data.repo.EngineRepository
import ai.scriptum.ocr.ui.components.SectionCard
import ai.scriptum.ocr.ui.components.formatBytes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class EngineUiState(val status: EngineStatus? = null, val error: String? = null)

@HiltViewModel
class OcrEngineViewModel @Inject constructor(private val engine: EngineRepository, auth: AuthRepository) : ViewModel() {
    val isAdmin = auth.session.value?.user?.isAdmin == true
    private val _ui = MutableStateFlow(EngineUiState())
    val ui = _ui.asStateFlow()

    private fun show(result: Result<EngineStatus>) = result.fold(
        { status -> _ui.value = EngineUiState(status) },
        { e -> _ui.update { it.copy(error = e.message) } },
    )

    suspend fun refresh() = show(engine.status())
    fun update(change: EngineUpdate) = viewModelScope.launch { show(engine.update(change)) }
    fun prepare() = viewModelScope.launch { show(engine.prepare()) }
}

private val MODES = listOf("auto" to "Automatic", "cloud" to "Cloud only", "local" to "Private (server only)")
private val QUALITIES = listOf("balanced" to "Balanced", "max" to "Most accurate")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OcrEngineCard(vm: OcrEngineViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val status = ui.status
    val downloading = status?.local?.models?.download != null
    LaunchedEffect(downloading) {
        vm.refresh()
        while (downloading) {
            delay(1500)
            vm.refresh()
        }
    }
    val small = MaterialTheme.typography.bodySmall
    SectionCard(title = "OCR engine") {
        ui.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = small) }
        if (status == null) {
            if (ui.error == null) Text("Checking the server…", style = small)
            return@SectionCard
        }
        Text("In use now: ${if (status.activeEngine == "cloud") "cloud engine" else "the server's own engine"}", style = MaterialTheme.typography.titleSmall)
        Text("Cloud: ${cloudLabel(status)}", style = small)
        Text("Server engine: ${localLabel(status)}", style = small)
        status.local.models.download?.let {
            LinearProgressIndicator(progress = { it.receivedBytes.toFloat() / it.totalBytes.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
        }
        status.metrics.run {
            local.medianMs?.let { Text("Typical page: ${it / 1000.0} s (${local.succeeded} read, ${local.failed} failed)", style = small) }
            live.medianMs?.let { Text("Typical live frame: $it ms", style = small) }
            if (fallbacks > 0) Text("Took over from the cloud $fallbacks time(s) since the server started", style = small)
        }
        if (!vm.isAdmin) return@SectionCard

        Text("Mode", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MODES.forEach { (id, label) -> FilterChip(status.settings.mode == id, { vm.update(EngineUpdate(mode = id)) }, label = { Text(label) }) }
        }
        Text("Server engine quality", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QUALITIES.forEach { (id, label) -> FilterChip(status.settings.quality == id, { vm.update(EngineUpdate(quality = id)) }, label = { Text(label) }) }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Live text from the server", Modifier.weight(1f))
            Switch(status.settings.liveEnabled, { vm.update(EngineUpdate(liveEnabled = it)) })
        }
        if (status.local.state != "ready" && !downloading) TextButton(onClick = { vm.prepare() }) { Text("Download models now") }
    }
}

private fun cloudLabel(status: EngineStatus) = when {
    !status.cloud.configured -> "not set up"
    status.cloud.state == "paused" -> "paused after errors"
    else -> "ready"
}

private fun localLabel(status: EngineStatus) = when (status.local.state) {
    "ready" -> "ready"
    "downloading" -> "downloading models"
    "not_downloaded" -> "${formatBytes(status.local.models.missingBytes)} of models still to download"
    else -> status.local.error ?: "not available"
}
