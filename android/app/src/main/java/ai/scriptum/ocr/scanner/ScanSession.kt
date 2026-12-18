package ai.scriptum.ocr.scanner

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class ScanPage(
    val id: String = UUID.randomUUID().toString(),
    val originalPath: String,
    val quad: Quad = Quad.FULL,
    val rotation: Int = 0,
    val filter: ScanFilter = ScanFilter.AUTO,
    val processedPath: String? = null,
    val sharpness: Double? = null,
)

/** Purpose decides where a finished scan goes (general OCR, a library book, or an exam answer sheet). */
enum class ScanPurpose { GENERAL, HANDWRITING, LIBRARY, EXAM }

/** The pages of the multi-page scan in progress, shared between the camera, review and edit screens. */
@Singleton
class ScanSession @Inject constructor() {
    private val _pages = MutableStateFlow<List<ScanPage>>(emptyList())
    val pages: StateFlow<List<ScanPage>> = _pages.asStateFlow()

    var purpose: ScanPurpose = ScanPurpose.GENERAL
    var examId: String? = null

    fun add(page: ScanPage) = _pages.update { it + page }
    fun replace(page: ScanPage) = _pages.update { list -> list.map { if (it.id == page.id) page else it } }
    fun get(id: String) = _pages.value.firstOrNull { it.id == id }

    fun remove(id: String) = _pages.update { list ->
        list.firstOrNull { it.id == id }?.let { p ->
            File(p.originalPath).delete(); p.processedPath?.let { File(it).delete() }
        }
        list.filterNot { it.id == id }
    }

    fun move(from: Int, to: Int) = _pages.update { list ->
        if (from !in list.indices || to !in list.indices) list
        else list.toMutableList().apply { add(to, removeAt(from)) }
    }

    fun start(purpose: ScanPurpose, examId: String? = null) {
        clear()
        this.purpose = purpose
        this.examId = examId
    }

    fun clear() {
        _pages.value.forEach { p -> File(p.originalPath).delete(); p.processedPath?.let { File(it).delete() } }
        _pages.value = emptyList()
    }

    /** Releases pages after they were copied into the upload queue, without deleting the queue copies. */
    fun detach() { _pages.value = emptyList() }
}
