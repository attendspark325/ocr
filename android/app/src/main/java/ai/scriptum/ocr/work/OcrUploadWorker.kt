package ai.scriptum.ocr.work

import ai.scriptum.ocr.R
import ai.scriptum.ocr.core.crash.CrashReporter
import ai.scriptum.ocr.core.network.ApiException
import ai.scriptum.ocr.core.network.toApiException
import ai.scriptum.ocr.data.local.PendingUploadEntity
import ai.scriptum.ocr.data.local.UploadDao
import ai.scriptum.ocr.data.local.UploadKind
import ai.scriptum.ocr.data.local.UploadState
import ai.scriptum.ocr.data.remote.ScriptumApi
import ai.scriptum.ocr.data.remote.dto.OcrDocument
import ai.scriptum.ocr.data.repo.DocumentRepository
import ai.scriptum.ocr.data.repo.ExamRepository
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File

/**
 * Uploads a queued OCR request, then follows the real backend job until it finishes and caches
 * the result locally. Network failures are retried with backoff; validation errors fail fast.
 */
@HiltWorker
class OcrUploadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val api: ScriptumApi,
    private val dao: UploadDao,
    private val documents: DocumentRepository,
    private val exams: ExamRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val localId = inputData.getString(KEY_LOCAL_ID) ?: return Result.failure()
        var item = dao.get(localId) ?: return Result.failure()
        if (item.state == UploadState.DONE || item.state == UploadState.CANCELLED) return Result.success()

        runCatching { setForeground(foregroundInfo(item.title, 0)) }

        try {
            if (item.jobIds.isEmpty()) {
                val missing = item.paths.filterNot { File(it).exists() }
                if (missing.isNotEmpty()) return fail(item, "Local file was removed before upload.")
                item = save(item.copy(state = UploadState.UPLOADING, attempts = item.attempts + 1, progress = 2, stageMessage = "Uploading…"))
                item = upload(item)
            }
            if (item.kind != UploadKind.EXAM_SHEET) followJobs(item)
            item = dao.get(localId) ?: return Result.success()
            if (item.state == UploadState.FAILED) return Result.failure()
            if (item.state == UploadState.PROCESSING || item.state == UploadState.UPLOADING) {
                save(item.copy(state = UploadState.DONE, progress = 100, stageMessage = "Completed", lastError = null))
            }
            // Originals are no longer needed once the server holds them.
            item.paths.forEach { File(it).delete() }
            return Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val api = e.toApiException()
            val retryable = api.isNetwork || (api.code != null && api.code >= 500) || api.code == 429
            val current = dao.get(localId) ?: return Result.failure()
            return if (retryable && runAttemptCount < MAX_ATTEMPTS) {
                save(current.copy(state = UploadState.QUEUED, lastError = "${api.message} — will retry automatically"))
                Result.retry()
            } else {
                if (api !is ApiException) CrashReporter.record(e, "OcrUploadWorker")
                fail(current, api.message ?: "Upload failed")
            }
        }
    }

    private suspend fun upload(item: PendingUploadEntity): PendingUploadEntity {
        val files = item.paths.map(::File)
        val mimes = item.mimes
        fun part(name: String, i: Int) = MultipartBody.Part.createFormData(
            name,
            files[i].name.substringAfter('_'),
            files[i].asRequestBody((mimes.getOrNull(i) ?: "application/octet-stream").toMediaTypeOrNull()),
        )
        val fields = mutableMapOf<String, RequestBody>(
            "ocrProfile" to item.ocrProfile.toPlain(),
            "mode" to item.mode.toPlain(),
            "async" to "true".toPlain(),
            "title" to item.title.toPlain(),
        )
        if (item.languageHints.isNotBlank()) fields["languageHints"] = item.languageHints.toPlain()
        return when (item.kind) {
            UploadKind.SINGLE -> {
                val res = api.extractSingle(part("file", 0), fields)
                res.document?.let { documents.cache(it) }
                save(item.copy(state = UploadState.PROCESSING, remoteJobIds = res.jobId, progress = 8, stageMessage = "Queued on server"))
            }
            UploadKind.PAGES -> {
                val res = api.extractPages(files.indices.map { part("pages", it) }, fields)
                res.document?.let { documents.cache(it) }
                save(item.copy(state = UploadState.PROCESSING, remoteJobIds = res.jobId, progress = 8, stageMessage = "Queued on server"))
            }
            UploadKind.BATCH -> {
                val res = api.batch(files.indices.map { part("files", it) }, fields)
                res.jobs.forEach { documents.cache(it) }
                save(item.copy(state = UploadState.PROCESSING, remoteJobIds = res.jobs.joinToString("\n") { it.id }, progress = 8, stageMessage = "${res.jobs.size} jobs queued"))
            }
            UploadKind.EXAM_SHEET -> {
                val examId = requireNotNull(item.examId) { "Exam not set" }
                save(item.copy(stageMessage = "Evaluating answer sheet with AI…", progress = 30))
                val sheet = exams.evaluateSheetNow(examId, files[0], mimes.getOrElse(0) { "image/jpeg" })
                save(item.copy(state = UploadState.DONE, remoteJobIds = sheet.id, progress = 100, stageMessage = "Provisional marks ready for teacher review"))
            }
        }
    }

    /** Polls the actual backend job status until every job reaches a terminal stage. */
    private suspend fun followJobs(start: PendingUploadEntity) {
        var item = start
        val deadline = System.currentTimeMillis() + 20 * 60 * 1000
        val remaining = item.jobIds.toMutableSet()
        val failures = mutableListOf<String>()
        while (remaining.isNotEmpty()) {
            if (System.currentTimeMillis() > deadline) throw ApiException("Server is still processing. Check History later.", isNetwork = true)
            var progressSum = 0
            for (jobId in item.jobIds) {
                if (jobId !in remaining) { progressSum += 100; continue }
                val job = api.job(jobId).job
                progressSum += job.progress
                if (job.isTerminal) {
                    remaining.remove(jobId)
                    if (job.status == "COMPLETED") documents.fetch(jobId) else {
                        documents.cache(job)
                        failures += "${job.fileName}: ${job.error ?: job.status}"
                    }
                }
                if (item.jobIds.size == 1) {
                    item = save(item.copy(progress = job.progress, stageMessage = stageLabel(job)))
                }
            }
            if (item.jobIds.size > 1) {
                val done = item.jobIds.size - remaining.size
                item = save(item.copy(progress = progressSum / item.jobIds.size, stageMessage = "$done of ${item.jobIds.size} files processed"))
            }
            runCatching { setForeground(foregroundInfo(item.title, item.progress)) }
            if (remaining.isNotEmpty()) delay(POLL_MS)
        }
        if (failures.isNotEmpty()) {
            // Backend reported a real failure (e.g. unreadable file, model error). Not retried automatically.
            save(item.copy(state = UploadState.FAILED, lastError = failures.joinToString("\n"), stageMessage = "Failed"))
        }
    }

    private fun stageLabel(job: OcrDocument) = when (job.status) {
        "UPLOADED" -> "Uploaded"
        "VALIDATING" -> "Validating file"
        "PREPROCESSING" -> "Preprocessing"
        "LANGUAGE_DETECTION" -> "Detecting language"
        "TEXT_DETECTION", "TEXT_RECOGNITION" -> "Recognizing text"
        "DOCUMENT_UNDERSTANDING" -> "Understanding layout"
        "COMPLETED" -> "Completed"
        "FAILED" -> "Failed: ${job.error ?: ""}"
        "CANCELLED" -> "Cancelled"
        else -> job.status
    }

    private suspend fun save(item: PendingUploadEntity): PendingUploadEntity {
        val updated = item.copy(updatedAt = System.currentTimeMillis())
        dao.update(updated)
        return updated
    }

    private suspend fun fail(item: PendingUploadEntity, message: String): Result {
        save(item.copy(state = UploadState.FAILED, lastError = message, stageMessage = "Failed"))
        return Result.failure()
    }

    private fun String.toPlain() = toRequestBody("text/plain".toMediaTypeOrNull())

    private fun foregroundInfo(title: String, progress: Int): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, applicationContext.getString(R.string.notification_channel_uploads), NotificationManager.IMPORTANCE_LOW),
            )
        }
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Processing “$title”")
            .setProgress(100, progress, progress == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(id.hashCode(), n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(id.hashCode(), n)
    }

    companion object {
        const val KEY_LOCAL_ID = "local_id"
        const val TAG = "ocr_upload"
        private const val CHANNEL = "uploads"
        private const val POLL_MS = 2500L
        private const val MAX_ATTEMPTS = 6
    }
}
