package ai.scriptum.ocr.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters

class Converters {
    @TypeConverter fun kindToString(v: UploadKind) = v.name
    @TypeConverter fun stringToKind(v: String) = UploadKind.valueOf(v)
    @TypeConverter fun stateToString(v: UploadState) = v.name
    @TypeConverter fun stringToState(v: String) = UploadState.valueOf(v)
    @TypeConverter fun dlToString(v: DownloadState) = v.name
    @TypeConverter fun stringToDl(v: String) = DownloadState.valueOf(v)
}

@Database(
    entities = [CachedDocumentEntity::class, PendingUploadEntity::class, DownloadEntity::class, LocalOcrEntity::class],
    version = 1,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun documents(): DocumentDao
    abstract fun uploads(): UploadDao
    abstract fun downloads(): DownloadDao
    abstract fun localOcr(): LocalOcrDao
}
