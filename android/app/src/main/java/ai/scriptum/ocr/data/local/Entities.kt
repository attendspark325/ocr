package ai.scriptum.ocr.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Server documents cached for offline viewing (full JSON payload kept for the editor/preview). */
@Entity(tableName = "documents", indices = [Index("updatedAt")])
data class CachedDocumentEntity(
    @PrimaryKey val id: String,
    val fileName: String,
    val status: String,
    val progress: Int,
    val mode: String,
    val ocrProfile: String,
    val primaryLanguage: String,
    val averageConfidence: Double,
    val totalPages: Int,
    val createdAt: String,
    val updatedAt: String,
    val error: String?,
    val json: String,
    /** True when the user edited text offline and the edit still has to be pushed to the server. */
    val pendingTextSync: Boolean = false,
)

enum class UploadKind { SINGLE, PAGES, BATCH, EXAM_SHEET }
enum class UploadState { QUEUED, UPLOADING, PROCESSING, DONE, FAILED, CANCELLED }

/** Offline/background upload queue processed by WorkManager. */
@Entity(tableName = "upload_queue", indices = [Index("state")])
data class PendingUploadEntity(
    @PrimaryKey val localId: String,
    val title: String,
    val kind: UploadKind,
    /** Absolute paths of app-private copies of the files, newline separated. */
    val filePaths: String,
    val mimeTypes: String,
    val ocrProfile: String,
    val mode: String,
    val examId: String? = null,
    /** Comma-separated expected languages, passed to the server as hints. */
    val languageHints: String = "",
    val state: UploadState = UploadState.QUEUED,
    val remoteJobIds: String? = null,
    val attempts: Int = 0,
    val lastError: String? = null,
    val progress: Int = 0,
    val stageMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val paths: List<String> get() = filePaths.split('\n').filter { it.isNotBlank() }
    val mimes: List<String> get() = mimeTypes.split('\n').filter { it.isNotBlank() }
    val jobIds: List<String> get() = remoteJobIds?.split('\n')?.filter { it.isNotBlank() } ?: emptyList()
}

enum class DownloadState { DOWNLOADING, COMPLETED, FAILED }

@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey val id: String,
    val fileName: String,
    val format: String,
    val mimeType: String,
    val remoteUrl: String,
    val localPath: String?,
    val sizeBytes: Long,
    val sourceDocumentId: String?,
    val state: DownloadState,
    val error: String? = null,
    val validationNotes: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

/** Text recognised fully on-device with ML Kit (no server involved). */
@Entity(tableName = "local_ocr")
data class LocalOcrEntity(
    @PrimaryKey val id: String,
    val title: String,
    val text: String,
    val languageTag: String,
    val script: String,
    val imagePath: String?,
    val createdAt: Long = System.currentTimeMillis(),
)
