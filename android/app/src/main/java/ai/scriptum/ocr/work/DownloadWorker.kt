package ai.scriptum.ocr.work

import ai.scriptum.ocr.core.files.FileStore
import ai.scriptum.ocr.core.network.toApiException
import ai.scriptum.ocr.data.local.DownloadDao
import ai.scriptum.ocr.data.local.DownloadState
import ai.scriptum.ocr.data.remote.ScriptumApi
import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Streams a server file to app storage (no full in-memory buffering) and verifies it is non-empty. */
@HiltWorker
class DownloadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val api: ScriptumApi,
    private val dao: DownloadDao,
    private val files: FileStore,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_ID) ?: return Result.failure()
        val item = dao.get(id) ?: return Result.failure()
        val target = File(files.exportsDir, "${id.take(8)}_${item.fileName}")
        val tmp = File(target.path + ".part")
        return try {
            withContext(Dispatchers.IO) {
                api.download(item.remoteUrl).use { body ->
                    body.byteStream().use { input -> tmp.outputStream().use { input.copyTo(it, 64 * 1024) } }
                }
                check(tmp.length() > 0) { "Downloaded file is empty" }
                if (target.exists()) target.delete()
                check(tmp.renameTo(target)) { "Could not save file" }
            }
            dao.upsert(item.copy(localPath = target.absolutePath, sizeBytes = target.length(), state = DownloadState.COMPLETED, error = null))
            Result.success()
        } catch (e: CancellationException) {
            tmp.delete(); throw e
        } catch (e: Throwable) {
            tmp.delete()
            val err = e.toApiException()
            if (err.isNetwork && runAttemptCount < 4) {
                dao.upsert(item.copy(error = "${err.message} — retrying"))
                Result.retry()
            } else {
                dao.upsert(item.copy(state = DownloadState.FAILED, error = err.message))
                Result.failure()
            }
        }
    }

    companion object { const val KEY_ID = "download_id" }
}
