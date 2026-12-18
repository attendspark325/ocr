package ai.scriptum.ocr.data.repo

import ai.scriptum.ocr.core.files.FileStore
import ai.scriptum.ocr.core.network.apiCall
import ai.scriptum.ocr.data.local.DownloadDao
import ai.scriptum.ocr.data.local.DownloadEntity
import ai.scriptum.ocr.data.local.DownloadState
import ai.scriptum.ocr.data.remote.ScriptumApi
import ai.scriptum.ocr.data.remote.dto.ExportCreateRequest
import ai.scriptum.ocr.data.remote.dto.ExportJob
import ai.scriptum.ocr.data.remote.dto.ExportSettings
import ai.scriptum.ocr.work.DownloadWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.flow.Flow
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ExportRepository @Inject constructor(
    private val api: ScriptumApi,
    private val dao: DownloadDao,
    private val workManager: WorkManager,
) {
    fun downloads(): Flow<List<DownloadEntity>> = dao.observeAll()
    fun download(id: String): Flow<DownloadEntity?> = dao.observe(id)

    /** Generates the file on the backend (real export engine) and returns its validated record. */
    suspend fun createExport(documentId: String, settings: ExportSettings): Result<ExportJob> =
        apiCall { api.createExport(ExportCreateRequest(documentId, settings)).exportJob }

    suspend fun history(): Result<List<ExportJob>> = apiCall { api.exports().exports }

    /** Queues a background download into app storage; returns the download id. */
    suspend fun enqueueDownload(
        remoteUrl: String,
        fileName: String,
        format: String,
        sourceDocumentId: String?,
        validationNotes: String? = null,
        id: String = UUID.randomUUID().toString(),
    ): String {
        dao.upsert(
            DownloadEntity(
                id = id,
                fileName = FileStore.sanitize(fileName),
                format = format,
                mimeType = FileStore.mimeForFormat(format),
                remoteUrl = remoteUrl.trimStart('/'),
                localPath = null,
                sizeBytes = 0,
                sourceDocumentId = sourceDocumentId,
                state = DownloadState.DOWNLOADING,
                validationNotes = validationNotes,
            ),
        )
        val req = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf(DownloadWorker.KEY_ID to id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .build()
        workManager.enqueueUniqueWork("download_$id", ExistingWorkPolicy.REPLACE, req)
        return id
    }

    suspend fun retry(id: String) {
        val d = dao.get(id) ?: return
        enqueueDownload(d.remoteUrl, d.fileName, d.format, d.sourceDocumentId, d.validationNotes, id)
    }

    suspend fun delete(id: String) {
        dao.get(id)?.localPath?.let { File(it).delete() }
        dao.delete(id)
    }
}
