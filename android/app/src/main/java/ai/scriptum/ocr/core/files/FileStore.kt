package ai.scriptum.ocr.core.files

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** App-private file storage plus secure sharing (FileProvider) and public Downloads export (MediaStore). */
@Singleton
class FileStore @Inject constructor(@ApplicationContext private val context: Context) {
    val scansDir: File get() = File(context.filesDir, "scans").apply { mkdirs() }
    val queueDir: File get() = File(context.filesDir, "queue").apply { mkdirs() }
    val exportsDir: File get() = File(context.filesDir, "exports").apply { mkdirs() }
    val shareDir: File get() = File(context.cacheDir, "share").apply { mkdirs() }

    fun newScanFile(ext: String = "jpg") = File(scansDir, "${UUID.randomUUID()}.$ext")

    fun displayName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.let { return it }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    }

    fun mimeType(uri: Uri): String =
        context.contentResolver.getType(uri)
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(displayName(uri).substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"

    fun size(uri: Uri): Long {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) return c.getLong(0)
        }
        return -1
    }

    /** Copies a picked/shared URI into the queue directory so uploads survive process death and permission expiry. */
    suspend fun copyToQueue(uri: Uri): Pair<File, String> = withContext(Dispatchers.IO) {
        val name = sanitize(displayName(uri))
        val dest = File(queueDir, "${UUID.randomUUID()}_$name")
        context.contentResolver.openInputStream(uri)?.use { input ->
            dest.outputStream().use { input.copyTo(it, 64 * 1024) }
        } ?: error("Cannot read $name")
        dest to mimeType(uri)
    }

    suspend fun copyFileToQueue(src: File): File = withContext(Dispatchers.IO) {
        File(queueDir, "${UUID.randomUUID()}_${src.name}").also { src.copyTo(it, overwrite = true) }
    }

    fun uriFor(file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    fun shareIntent(file: File, mime: String): Intent =
        Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uriFor(file))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.let { Intent.createChooser(it, "Share ${file.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

    fun viewIntent(file: File, mime: String): Intent =
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uriFor(file), mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    /** Saves a copy into the public Downloads collection (scoped storage, no storage permission needed on 29+). */
    suspend fun saveToPublicDownloads(file: File, mime: String, displayName: String): Uri? = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Scriptum")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return@withContext null
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } else {
            null // API 26-28: files stay app-private and are shared through FileProvider.
        }
    }

    fun cacheSizeBytes(): Long = listOf(scansDir, queueDir, shareDir, context.cacheDir).sumOf { dirSize(it) }

    fun clearScratch() {
        shareDir.listFiles()?.forEach { it.deleteRecursively() }
        context.cacheDir.listFiles()?.filter { it.name != "share" }?.forEach { it.deleteRecursively() }
    }

    private fun dirSize(f: File): Long = if (f.isFile) f.length() else f.listFiles()?.sumOf { dirSize(it) } ?: 0

    companion object {
        fun sanitize(name: String) = name.replace(Regex("[\\\\/:*?\"<>|\\n\\r]"), "_").take(120)

        fun mimeForFormat(format: String) = when (format.uppercase()) {
            "PDF" -> "application/pdf"
            "DOCX" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "XLSX" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "PPTX" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "CSV" -> "text/csv"
            "TXT" -> "text/plain"
            "HTML" -> "text/html"
            "JSON" -> "application/json"
            "ZIP" -> "application/zip"
            else -> "application/octet-stream"
        }
    }
}
