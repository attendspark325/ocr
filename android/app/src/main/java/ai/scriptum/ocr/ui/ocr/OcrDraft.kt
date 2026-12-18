package ai.scriptum.ocr.ui.ocr

import ai.scriptum.ocr.scanner.ScanPurpose
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Files waiting for OCR settings (from the scanner, the picker, or a share intent). */
@Singleton
class OcrDraft @Inject constructor() {
    data class Item(val file: File, val mime: String, val displayName: String)

    var items: List<Item> = emptyList()
    var purpose: ScanPurpose = ScanPurpose.GENERAL
    var examId: String? = null
    /** Scanner pages are combined into one multi-page document; picked files can be one doc or a batch. */
    var fromScanner: Boolean = false
    var title: String = ""
    var selectedLanguages: Set<String> = emptySet()
    var detectedLanguage: String? = null
    /** User chose "Batch upload": every picked file becomes its own OCR job. */
    var batch: Boolean = false

    fun set(items: List<Item>, purpose: ScanPurpose, fromScanner: Boolean, examId: String? = null, title: String = "") {
        this.items = items
        this.purpose = purpose
        this.fromScanner = fromScanner
        this.examId = examId
        this.title = title
        this.batch = false
        detectedLanguage = null
    }

    fun clear() { items = emptyList(); examId = null; title = ""; detectedLanguage = null }
}
