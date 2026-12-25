package ai.scriptum.ocr.ui.scanner

import ai.scriptum.ocr.ondevice.LiveScript
import ai.scriptum.ocr.ondevice.LiveTextState
import android.content.ClipData
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Highlights each line where it stands in the preview, with the same centre-crop as PreviewView.FILL_CENTER. */
@Composable
internal fun LiveTextOverlay(live: LiveTextState, frameW: Int, frameH: Int) {
    if (frameW == 0 || frameH == 0) return
    Canvas(Modifier.fillMaxSize()) {
        val scale = maxOf(size.width / frameW, size.height / frameH)
        val w = frameW * scale
        val h = frameH * scale
        val origin = Offset((size.width - w) / 2f, (size.height - h) / 2f)
        live.lines.forEach { line ->
            drawRoundRect(
                color = Color(0xFF4D8BFF).copy(alpha = 0.35f),
                topLeft = origin + Offset(line.left * w, line.top * h),
                size = Size((line.right - line.left) * w, (line.bottom - line.top) * h),
                cornerRadius = CornerRadius(4.dp.toPx()),
            )
        }
    }
}

@Composable
internal fun LiveScriptPicker(selected: LiveScript, onSelect: (LiveScript) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.45f)).horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LiveScript.entries.forEach { script ->
            FilterChip(selected = script == selected, onClick = { onSelect(script) }, label = { Text(script.label) })
        }
    }
}

@Composable
internal fun LiveTextPanel(live: LiveTextState, onPause: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val hasText = live.lines.isNotEmpty()
    Column(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.7f)).padding(start = 16.dp, end = 8.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (live.script.onDevice) "Read on this phone" else "Read by the server",
                color = Color.White.copy(alpha = 0.8f),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onPause) {
                Icon(if (live.paused) Icons.Default.PlayArrow else Icons.Default.Pause, if (live.paused) "Resume live text" else "Hold this text", tint = Color.White)
            }
            IconButton(onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Live text", live.text))) } }, enabled = hasText) {
                Icon(Icons.Default.ContentCopy, "Copy text", tint = Color.White.copy(alpha = if (hasText) 1f else 0.4f))
            }
            IconButton(
                onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, live.text)
                    context.startActivity(Intent.createChooser(send, "Share text"))
                },
                enabled = hasText,
            ) { Icon(Icons.Default.Share, "Share text", tint = Color.White.copy(alpha = if (hasText) 1f else 0.4f)) }
        }
        live.error?.let { Text(it, color = Color(0xFFFFB4AB), style = MaterialTheme.typography.bodySmall) }
        Text(
            if (hasText) live.text else "Point the camera at some text",
            color = Color.White,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState()),
        )
    }
}
