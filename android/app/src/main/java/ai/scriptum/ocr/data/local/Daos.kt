package ai.scriptum.ocr.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface DocumentDao {
    @Query("SELECT * FROM documents ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<CachedDocumentEntity>>

    @Query("SELECT * FROM documents WHERE id = :id")
    fun observe(id: String): Flow<CachedDocumentEntity?>

    @Query("SELECT * FROM documents WHERE id = :id")
    suspend fun get(id: String): CachedDocumentEntity?

    @Query("SELECT * FROM documents WHERE pendingTextSync = 1")
    suspend fun pendingTextSync(): List<CachedDocumentEntity>

    @Upsert suspend fun upsert(doc: CachedDocumentEntity)
    @Upsert suspend fun upsertAll(docs: List<CachedDocumentEntity>)

    @Query("DELETE FROM documents WHERE id = :id") suspend fun delete(id: String)
    @Query("DELETE FROM documents WHERE id NOT IN (:keep) AND pendingTextSync = 0") suspend fun deleteNotIn(keep: List<String>)
}

@Dao
interface UploadDao {
    @Query("SELECT * FROM upload_queue ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<PendingUploadEntity>>

    @Query("SELECT * FROM upload_queue WHERE localId = :id")
    fun observe(id: String): Flow<PendingUploadEntity?>

    @Query("SELECT * FROM upload_queue WHERE localId = :id")
    suspend fun get(id: String): PendingUploadEntity?

    @Query("SELECT * FROM upload_queue WHERE state IN ('QUEUED','UPLOADING','FAILED')")
    suspend fun retryable(): List<PendingUploadEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(item: PendingUploadEntity)
    @Upsert suspend fun update(item: PendingUploadEntity)
    @Query("DELETE FROM upload_queue WHERE localId = :id") suspend fun delete(id: String)
    @Query("DELETE FROM upload_queue WHERE state = 'DONE'") suspend fun clearDone()
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAt DESC") fun observeAll(): Flow<List<DownloadEntity>>
    @Query("SELECT * FROM downloads WHERE id = :id") fun observe(id: String): Flow<DownloadEntity?>
    @Query("SELECT * FROM downloads WHERE id = :id") suspend fun get(id: String): DownloadEntity?
    @Upsert suspend fun upsert(item: DownloadEntity)
    @Query("DELETE FROM downloads WHERE id = :id") suspend fun delete(id: String)
}

@Dao
interface LocalOcrDao {
    @Query("SELECT * FROM local_ocr ORDER BY createdAt DESC") fun observeAll(): Flow<List<LocalOcrEntity>>
    @Query("SELECT * FROM local_ocr WHERE id = :id") fun observe(id: String): Flow<LocalOcrEntity?>
    @Upsert suspend fun upsert(item: LocalOcrEntity)
    @Query("DELETE FROM local_ocr WHERE id = :id") suspend fun delete(id: String)
}
