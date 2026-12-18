package ai.scriptum.ocr.data.repo

import ai.scriptum.ocr.core.network.apiCall
import ai.scriptum.ocr.data.remote.ScriptumApi
import ai.scriptum.ocr.data.remote.dto.CreateBookRequest
import ai.scriptum.ocr.data.remote.dto.LibraryBook
import ai.scriptum.ocr.data.remote.dto.SearchResponse
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Library books, cached to disk so the catalogue is browsable offline. Book text lives in the document cache. */
@Singleton
class LibraryRepository @Inject constructor(
    private val api: ScriptumApi,
    private val json: Json,
    @ApplicationContext context: Context,
) {
    private val cacheFile = File(context.filesDir, "library_books.json")
    private val _books = MutableStateFlow(loadCache())
    val books: StateFlow<List<LibraryBook>> = _books.asStateFlow()

    private fun loadCache(): List<LibraryBook> = runCatching {
        json.decodeFromString(ListSerializer(LibraryBook.serializer()), cacheFile.readText())
    }.getOrDefault(emptyList())

    suspend fun refresh(): Result<List<LibraryBook>> = apiCall {
        val books = api.books().books
        _books.value = books
        withContext(Dispatchers.IO) { cacheFile.writeText(json.encodeToString(ListSerializer(LibraryBook.serializer()), books)) }
        books
    }

    suspend fun search(q: String, language: String?): Result<SearchResponse> =
        apiCall { api.searchLibrary(q, language?.takeIf { it.isNotBlank() }) }

    suspend fun createFromDocument(docId: String, req: CreateBookRequest): Result<LibraryBook> = apiCall {
        api.createBook(docId, req).book.also { refresh() }
    }

    fun archiveUrl(bookId: String) = "api/v1/library/books/$bookId/archive.zip"
}
