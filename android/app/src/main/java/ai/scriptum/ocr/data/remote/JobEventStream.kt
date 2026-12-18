package ai.scriptum.ocr.data.remote

import ai.scriptum.ocr.core.network.BaseUrlInterceptor
import ai.scriptum.ocr.data.remote.dto.JobEvent
import ai.scriptum.ocr.data.remote.dto.OcrDocument
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Live backend job progress over Server-Sent Events (GET /api/v1/jobs/{id}/stream). */
@Singleton
class JobEventStream @Inject constructor(
    client: OkHttpClient,
    private val json: Json,
) {
    // SSE must not time out between events; the server sends a heartbeat every 15 s.
    private val sseClient = client.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build()

    fun events(jobId: String): Flow<JobEvent> = callbackFlow {
        val request = Request.Builder()
            .url("${BaseUrlInterceptor.PLACEHOLDER_BASE}api/v1/jobs/$jobId/stream")
            .header("Accept", "text/event-stream")
            .build()
        val listener = object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                runCatching { json.decodeFromString(JobEvent.serializer(), data) }.onSuccess { ev ->
                    trySend(ev)
                    if (ev.stage in OcrDocument.TERMINAL_STAGES) channel.close()
                }
            }
            override fun onClosed(eventSource: EventSource) { channel.close() }
            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                channel.close(t ?: IllegalStateException("Progress stream failed (${response?.code})"))
            }
        }
        val source = EventSources.createFactory(sseClient).newEventSource(request, listener)
        awaitClose { source.cancel() }
    }
}
