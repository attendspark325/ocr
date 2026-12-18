package ai.scriptum.ocr.data.repo

import ai.scriptum.ocr.data.local.PendingUploadEntity
import ai.scriptum.ocr.data.local.UploadDao
import ai.scriptum.ocr.data.local.UploadKind
import ai.scriptum.ocr.data.local.UploadState
import ai.scriptum.ocr.data.prefs.SettingsRepository
import ai.scriptum.ocr.work.OcrUploadWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.flow.Flow
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Offline-first upload queue. Every OCR request is persisted in Room first, then handed to
 * WorkManager, which waits for connectivity, retries with exponential backoff and survives reboots.
 */
@Singleton
class UploadRepository @Inject constructor(
    private val dao: UploadDao,
    private val workManager: WorkManager,
    private val settings: SettingsRepository,
) {
    fun observeQueue(): Flow<List<PendingUploadEntity>> = dao.observeAll()
    fun observe(localId: String): Flow<PendingUploadEntity?> = dao.observe(localId)

    suspend fun enqueue(
        title: String,
        kind: UploadKind,
        files: List<Pair<File, String>>,
        ocrProfile: String,
        mode: String,
        examId: String? = null,
        languageHints: Set<String> = emptySet(),
    ): String {
        require(files.isNotEmpty()) { "No files to upload" }
        val id = UUID.randomUUID().toString()
        dao.insert(
            PendingUploadEntity(
                localId = id,
                title = title,
                kind = kind,
                filePaths = files.joinToString("\n") { it.first.absolutePath },
                mimeTypes = files.joinToString("\n") { it.second },
                ocrProfile = ocrProfile,
                mode = mode,
                examId = examId,
                languageHints = languageHints.joinToString(","),
            ),
        )
        schedule(id)
        return id
    }

    fun schedule(localId: String) {
        val network = if (settings.settings.value.wifiOnlyUploads) NetworkType.UNMETERED else NetworkType.CONNECTED
        val request = OneTimeWorkRequestBuilder<OcrUploadWorker>()
            .setInputData(workDataOf(OcrUploadWorker.KEY_LOCAL_ID to localId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 20, TimeUnit.SECONDS)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .addTag(OcrUploadWorker.TAG)
            .build()
        workManager.enqueueUniqueWork("upload_$localId", ExistingWorkPolicy.KEEP, request)
    }

    suspend fun retry(localId: String) {
        val item = dao.get(localId) ?: return
        dao.update(item.copy(state = UploadState.QUEUED, lastError = null, updatedAt = System.currentTimeMillis()))
        workManager.cancelUniqueWork("upload_$localId")
        schedule(localId)
    }

    suspend fun retryAllFailed() {
        dao.retryable().filter { it.state == UploadState.FAILED }.forEach { retry(it.localId) }
    }

    /** Re-queues uploads that failed only because the network was unavailable. */
    suspend fun retryAllFailedNetworkOnly() {
        dao.retryable().filter { it.state == UploadState.QUEUED }.forEach { schedule(it.localId) }
    }

    suspend fun cancel(localId: String) {
        workManager.cancelUniqueWork("upload_$localId")
        dao.get(localId)?.let { dao.update(it.copy(state = UploadState.CANCELLED, updatedAt = System.currentTimeMillis())) }
    }

    suspend fun remove(localId: String) {
        workManager.cancelUniqueWork("upload_$localId")
        dao.get(localId)?.paths?.forEach { File(it).delete() }
        dao.delete(localId)
    }

    suspend fun clearCompleted() = dao.clearDone()
}
