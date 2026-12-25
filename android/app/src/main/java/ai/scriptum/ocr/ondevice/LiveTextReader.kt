package ai.scriptum.ocr.ondevice

import ai.scriptum.ocr.core.crash.CrashReporter
import ai.scriptum.ocr.core.network.ApiException
import ai.scriptum.ocr.core.network.apiCall
import ai.scriptum.ocr.data.remote.ScriptumApi
import android.graphics.Bitmap
import android.graphics.Matrix
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

/** Scripts for live reading. The phone reads the first two itself; the others are read by the server. */
enum class LiveScript(val label: String, val serverHint: String?) {
    LATIN("English / Latin", null),
    DEVANAGARI("Hindi / Marathi", null),
    TELUGU("Telugu", "Telugu"),
    TAMIL("Tamil", "Tamil"),
    ARABIC("Arabic / Urdu", "Arabic"),
    KOREAN("Korean", "Korean"),
    CYRILLIC("Russian", "Russian");

    val onDevice: Boolean get() = serverHint == null
}

data class LiveTextState(
    val enabled: Boolean = false,
    val paused: Boolean = false,
    val script: LiveScript = LiveScript.LATIN,
    val lines: List<LiveLine> = emptyList(),
    val error: String? = null,
) {
    val text: String get() = lines.joinToString("\n") { it.text }
}

/** Reads text from camera frames, one frame at a time. Frames that arrive while it is busy are skipped. */
class LiveTextReader @Inject constructor(private val onDevice: OnDeviceOcr, private val api: ScriptumApi) {
    private val _state = MutableStateFlow(LiveTextState())
    val state = _state.asStateFlow()

    private val busy = AtomicBoolean(false)
    private val tracker = LiveTextTracker()
    @Volatile private var nextFrameAt = 0L
    private var serverIntervalMs = SERVER_INTERVAL_MS

    /** True when a frame would be read now. Check first, because copying a frame is not free. */
    fun wantsFrame(): Boolean = _state.value.run { enabled && !paused } && !busy.get() && System.currentTimeMillis() >= nextFrameAt

    fun setEnabled(enabled: Boolean) = reset { it.copy(enabled = enabled, paused = false) }
    fun setScript(script: LiveScript) = reset { it.copy(script = script, paused = false) }
    fun togglePause() = _state.update { it.copy(paused = !it.paused) }

    private fun reset(change: (LiveTextState) -> LiveTextState) {
        nextFrameAt = 0
        _state.update { change(it).copy(lines = emptyList(), error = null) }
    }

    /** Takes ownership of [frame]. [rotation] is the clockwise turn that makes it upright. */
    fun submit(scope: CoroutineScope, frame: Bitmap, rotation: Int) {
        if (!busy.compareAndSet(false, true)) {
            frame.recycle()
            return
        }
        val script = _state.value.script
        scope.launch(Dispatchers.Default) {
            try {
                val lines = if (script.onDevice) onDevice.recognizeLines(frame, rotation, script == LiveScript.DEVANAGARI) else readOnServer(frame, rotation, script)
                show(script, lines)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                serverProblem(e)
            } catch (e: Exception) {
                CrashReporter.record(e, "live text")
                _state.update { it.copy(error = "Couldn't read this frame.") }
            } finally {
                frame.recycle()
                busy.set(false)
            }
        }
    }

    private var trackedScript: LiveScript? = null

    private fun show(script: LiveScript, lines: List<LiveLine>) {
        if (trackedScript != script) tracker.clear()
        trackedScript = script
        val steady = tracker.update(lines)
        // The user may have paused, switched off or changed script while this frame was being read.
        _state.update { if (it.enabled && !it.paused && it.script == script) it.copy(lines = steady, error = null) else it }
    }

    private suspend fun readOnServer(frame: Bitmap, rotation: Int, script: LiveScript): List<LiveLine> {
        val started = System.currentTimeMillis()
        val body = uprightJpeg(frame, rotation).toRequestBody("image/jpeg".toMediaType())
        val part = MultipartBody.Part.createFormData("frame", "frame.jpg", body)
        val fields = mapOf("languageHints" to script.serverHint.orEmpty().toRequestBody("text/plain".toMediaType()))
        val result = apiCall { api.live(part, fields) }.getOrThrow()
        nextFrameAt = started + serverIntervalMs
        return result.lines.map {
            LiveLine(
                text = it.text,
                confidence = it.confidence.toFloat(),
                left = (it.bbox.x / 100).toFloat(),
                top = (it.bbox.y / 100).toFloat(),
                right = ((it.bbox.x + it.bbox.width) / 100).toFloat(),
                bottom = ((it.bbox.y + it.bbox.height) / 100).toFloat(),
            )
        }
    }

    private fun serverProblem(e: ApiException) {
        when (e.code) {
            // The server is momentarily full; skipping a beat is enough.
            503 -> nextFrameAt = System.currentTimeMillis() + BUSY_RETRY_MS
            429 -> {
                serverIntervalMs = SLOW_SERVER_INTERVAL_MS
                nextFrameAt = System.currentTimeMillis() + LIMIT_RETRY_MS
            }
            else -> {
                nextFrameAt = System.currentTimeMillis() + ERROR_RETRY_MS
                val message = if (e.isNetwork) "This script is read by the server, which can't be reached." else e.message
                _state.update { it.copy(error = message) }
            }
        }
    }

    private fun uprightJpeg(frame: Bitmap, rotation: Int): ByteArray {
        val scale = minOf(1f, MAX_SIDE / maxOf(frame.width, frame.height))
        val matrix = Matrix().apply { postScale(scale, scale); postRotate(rotation.toFloat()) }
        val upright = Bitmap.createBitmap(frame, 0, 0, frame.width, frame.height, matrix, true)
        return ByteArrayOutputStream().use { out ->
            upright.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            if (upright !== frame) upright.recycle()
            out.toByteArray()
        }
    }

    private companion object {
        const val MAX_SIDE = 1280f
        const val JPEG_QUALITY = 80
        const val SERVER_INTERVAL_MS = 400L
        /** Stays under the server's lowest limit of 60 frames per minute. */
        const val SLOW_SERVER_INTERVAL_MS = 1100L
        const val BUSY_RETRY_MS = 500L
        const val LIMIT_RETRY_MS = 5000L
        const val ERROR_RETRY_MS = 3000L
    }
}
