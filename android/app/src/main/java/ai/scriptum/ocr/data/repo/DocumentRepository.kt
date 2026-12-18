package ai.scriptum.ocr.data.repo

import ai.scriptum.ocr.core.network.apiCall
import ai.scriptum.ocr.data.local.CachedDocumentEntity
import ai.scriptum.ocr.data.local.DocumentDao
import ai.scriptum.ocr.data.remote.JobEventStream
import ai.scriptum.ocr.data.remote.ScriptumApi
import ai.scriptum.ocr.data.remote.dto.DocumentPage
import ai.scriptum.ocr.data.remote.dto.JobEvent
import ai.scriptum.ocr.data.remote.dto.LanguageDetectResponse
import ai.scriptum.ocr.data.remote.dto.OcrDocument
import ai.scriptum.ocr.data.remote.dto.UpdatePageRequest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DocumentRepository @Inject constructor(
    private val api: ScriptumApi,
    private val dao: DocumentDao,
    private val json: Json,
    private val events: JobEventStream,
) {
    fun observeDocuments(): Flow<List<CachedDocumentEntity>> = dao.observeAll()

    fun observeDocument(id: String): Flow<OcrDocument?> = dao.observe(id).map { it?.let(::decode) }

    private fun decode(e: CachedDocumentEntity): OcrDocument? =
        runCatching { json.decodeFromString(OcrDocument.serializer(), e.json) }.getOrNull()

    suspend fun cache(doc: OcrDocument, pendingTextSync: Boolean = false) {
        dao.upsert(doc.toEntity(pendingTextSync))
    }

    private fun OcrDocument.toEntity(pending: Boolean) = CachedDocumentEntity(
        id = id,
        fileName = fileName,
        status = status,
        progress = progress,
        mode = mode,
        ocrProfile = ocrProfile,
        primaryLanguage = primaryLanguage,
        averageConfidence = averageConfidence,
        totalPages = totalPages,
        createdAt = createdAt,
        updatedAt = updatedAt,
        error = error,
        json = json.encodeToString(OcrDocument.serializer(), this),
        pendingTextSync = pending,
    )

    /** Pulls the server list into the cache. Local unsynced edits are never overwritten. */
    suspend fun refresh(): Result<Unit> = apiCall {
        val remote = api.documents().documents
        val pending = dao.pendingTextSync().map { it.id }.toSet()
        dao.upsertAll(remote.filter { it.id !in pending }.map { it.toEntity(false) })
        dao.deleteNotIn(remote.map { it.id })
    }

    suspend fun fetch(id: String): Result<OcrDocument> = apiCall {
        val doc = api.result(id).document
        val local = dao.get(id)
        if (local?.pendingTextSync != true) cache(doc)
        doc
    }

    suspend fun jobStatus(id: String): Result<OcrDocument> = apiCall { api.job(id).job }

    fun jobEvents(id: String): Flow<JobEvent> = events.events(id)

    suspend fun cancel(id: String): Result<Unit> = apiCall { api.cancel(id); Unit }

    suspend fun delete(id: String): Result<Unit> = apiCall {
        api.deleteDocument(id)
        dao.delete(id)
    }

    /**
     * Saves an edit locally first (works offline) and then pushes it. If the push fails because of
     * the network, the edit stays flagged and [SyncWorker] retries it.
     */
    suspend fun updatePageText(docId: String, pageNumber: Int, text: String): Result<OcrDocument> {
        val entity = dao.get(docId) ?: return Result.failure(IllegalStateException("Document not cached"))
        val doc = decode(entity) ?: return Result.failure(IllegalStateException("Corrupt cache"))
        val updated = doc.copy(
            pages = doc.pages.map { p: DocumentPage -> if (p.pageNumber == pageNumber) p.copy(rawText = text, markdownText = text) else p },
        )
        cache(updated, pendingTextSync = true)
        return pushPage(updated, pageNumber)
    }

    private suspend fun pushPage(doc: OcrDocument, pageNumber: Int): Result<OcrDocument> = apiCall {
        val text = doc.pages.first { it.pageNumber == pageNumber }.rawText
        val res = api.updatePage(doc.id, pageNumber, UpdatePageRequest(text)).document
        cache(res, pendingTextSync = false)
        res
    }

    /** Called by SyncWorker: pushes every locally edited page. */
    suspend fun syncPendingEdits(): Int {
        var synced = 0
        for (e in dao.pendingTextSync()) {
            val doc = decode(e) ?: continue
            var ok = true
            for (p in doc.pages) {
                if (pushPage(doc, p.pageNumber).isFailure) { ok = false; break }
            }
            if (ok) synced++
        }
        return synced
    }

    suspend fun detectLanguage(file: File, mime: String): Result<LanguageDetectResponse> = apiCall {
        val part = MultipartBody.Part.createFormData("file", file.name, file.asRequestBody(mime.toMediaTypeOrNull()))
        api.detectLanguage(part)
    }

    suspend fun detectLanguageForText(text: String): Result<LanguageDetectResponse> = apiCall {
        api.detectLanguageText(mapOf("text" to text.toRequestBody("text/plain".toMediaTypeOrNull())))
    }
}
