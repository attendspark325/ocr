package ai.scriptum.ocr.ui.navigation

import kotlinx.serialization.Serializable

sealed interface Route {
    @Serializable data object Onboarding : Route
    @Serializable data object Login : Route
    @Serializable data object Register : Route
    /** Guest -> full account, keeping the guest's documents. */
    @Serializable data object UpgradeAccount : Route

    // Top-level destinations
    @Serializable data object Dashboard : Route
    @Serializable data object Library : Route
    @Serializable data object Exams : Route
    @Serializable data object History : Route
    @Serializable data object Profile : Route

    // Capture & OCR
    @Serializable data class Camera(val purpose: String = "GENERAL", val examId: String? = null) : Route
    @Serializable data object ScanReview : Route
    @Serializable data class PageEdit(val pageId: String) : Route
    @Serializable data class Import(val purpose: String = "GENERAL", val examId: String? = null) : Route
    @Serializable data object OcrSetup : Route
    @Serializable data object Languages : Route
    @Serializable data class Processing(val localId: String) : Route
    @Serializable data class OnDeviceResult(val id: String) : Route

    // Documents
    @Serializable data class DocumentDetail(val docId: String) : Route
    @Serializable data class TextEditor(val docId: String, val page: Int) : Route
    @Serializable data class Handwriting(val docId: String) : Route
    @Serializable data class DocumentPreview(val docId: String, val page: Int = 1) : Route

    // Library
    @Serializable data class BookDetail(val bookId: String) : Route

    // Exams
    @Serializable data object CreateExam : Route
    @Serializable data class ExamDetail(val examId: String) : Route
    @Serializable data class SheetReview(val sheetId: String) : Route
    @Serializable data class MarksVerification(val examId: String) : Route

    // Export
    @Serializable data class ExportStudio(val docId: String) : Route
    @Serializable data class ExportPreview(val downloadId: String) : Route
    @Serializable data object Downloads : Route

    // Account
    @Serializable data object Subscription : Route
    @Serializable data object Settings : Route
}
