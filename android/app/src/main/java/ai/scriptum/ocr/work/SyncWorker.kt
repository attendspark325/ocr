package ai.scriptum.ocr.work

import ai.scriptum.ocr.core.security.SecureStore
import ai.scriptum.ocr.data.repo.DocumentRepository
import ai.scriptum.ocr.data.repo.LibraryRepository
import ai.scriptum.ocr.data.repo.UploadRepository
import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

/** Pushes offline edits, re-queues failed uploads and refreshes the offline cache (documents + library). */
@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val secureStore: SecureStore,
    private val documents: DocumentRepository,
    private val library: LibraryRepository,
    private val uploads: UploadRepository,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (secureStore.token == null) return Result.success()
        documents.syncPendingEdits()
        uploads.retryAllFailedNetworkOnly()
        val ok = documents.refresh().isSuccess and library.refresh().isSuccess
        return if (ok || runAttemptCount > 3) Result.success() else Result.retry()
    }

    companion object {
        private val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedulePeriodic(wm: WorkManager) {
            val req = PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS).setConstraints(constraints).build()
            wm.enqueueUniquePeriodicWork("sync_periodic", ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun syncNow(wm: WorkManager) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(constraints).build()
            wm.enqueueUniqueWork("sync_now", ExistingWorkPolicy.REPLACE, req)
        }
    }
}
