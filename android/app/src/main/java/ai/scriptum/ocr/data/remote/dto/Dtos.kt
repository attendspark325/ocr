package ai.scriptum.ocr.data.remote.dto

import kotlinx.serialization.Serializable

// DTOs mirror src/types/platform.ts on the Scriptum backend. Unknown fields are ignored so the
// app keeps working when the server adds fields.

@Serializable
data class PublicUser(
    val id: String,
    val email: String,
    val name: String,
    val role: String,
    val createdAt: String = "",
) {
    val isTeacher: Boolean get() = role == "teacher" || role == "admin"
    val isGuest: Boolean get() = role == "guest"
    val isAdmin: Boolean get() = role == "admin"
}

@Serializable data class LoginRequest(val email: String, val password: String)
@Serializable data class RegisterRequest(val name: String, val email: String, val password: String)
/** Guest-mode allowance reported by the server. */
@Serializable data class GuestUsage(val pageLimit: Int = 0, val pagesUsed: Int = 0, val pagesRemaining: Int = 0, val expiresAt: String? = null)
@Serializable data class AuthResponse(val token: String, val expiresAt: String, val user: PublicUser, val guest: GuestUsage? = null)
@Serializable data class MeResponse(val user: PublicUser, val guest: GuestUsage? = null)
@Serializable data class HealthResponse(val status: String, val geminiConfigured: Boolean = false, val ocrReady: Boolean = false, val timestamp: String = "")
@Serializable data class ErrorBody(val error: String? = null)

@Serializable
data class BBox(val x: Double = 0.0, val y: Double = 0.0, val width: Double = 0.0, val height: Double = 0.0)

@Serializable
data class TextRegion(
    val id: String,
    val type: String = "paragraph",
    val text: String = "",
    val language: String = "",
    val script: String = "",
    val isHandwritten: Boolean = false,
    val confidence: Double = 0.0,
    val readingOrder: Int = 0,
    val bbox: BBox = BBox(),
    val alternatives: List<String> = emptyList(),
    val uncertainSpans: List<String> = emptyList(),
)

@Serializable
data class ExtractedTable(
    val id: String,
    val title: String? = null,
    val headers: List<String> = emptyList(),
    val rows: List<List<String>> = emptyList(),
    val confidence: Double = 0.0,
    val pageNumber: Int = 1,
)

@Serializable
data class ExtractedEquation(
    val id: String,
    val rawText: String = "",
    val latex: String = "",
    val description: String = "",
    val pageNumber: Int = 1,
)

@Serializable
data class LanguageSummary(
    val language: String,
    val script: String = "",
    val percentage: Double = 0.0,
    val confidence: Double = 0.0,
)

@Serializable
data class CharCandidate(val char: String, val confidence: Double = 0.0)

@Serializable
data class CharacterAlternative(
    val original: String,
    val candidates: List<CharCandidate> = emptyList(),
    val reason: String = "",
    val contextSnippet: String = "",
)

@Serializable
data class Chapter(val title: String, val startPage: Int = 1, val level: Int = 1)

@Serializable
data class BookMetadata(
    val title: String? = null,
    val author: String? = null,
    val publisher: String? = null,
    val edition: String? = null,
    val publicationYear: String? = null,
    val isbn: String? = null,
    val chapters: List<Chapter> = emptyList(),
    val hasBibliography: Boolean = false,
    val hasIndex: Boolean = false,
    val reconstructionQualityNote: String? = null,
)

@Serializable
data class DocumentPage(
    val pageNumber: Int,
    val imageUrl: String? = null,
    val mimeType: String = "",
    val qualityScore: Double = 0.0,
    val rawText: String = "",
    val markdownText: String = "",
    val languages: List<LanguageSummary> = emptyList(),
    val handwritingDetected: Boolean = false,
    val averageConfidence: Double = 0.0,
    val regions: List<TextRegion> = emptyList(),
    val tables: List<ExtractedTable> = emptyList(),
    val equations: List<ExtractedEquation> = emptyList(),
    val characterDisambiguations: List<CharacterAlternative> = emptyList(),
)

@Serializable
data class OcrDocument(
    val id: String,
    val fileName: String,
    val fileSize: Long = 0,
    val mimeType: String = "",
    val sourceFormat: String = "",
    val mode: String = "general",
    val ocrProfile: String = "auto",
    val createdAt: String = "",
    val updatedAt: String = "",
    val status: String = "UPLOADED",
    val progress: Int = 0,
    val error: String? = null,
    val totalPages: Int = 0,
    val primaryLanguage: String = "",
    val scriptsDetected: List<String> = emptyList(),
    val averageConfidence: Double = 0.0,
    val handwritingPercentage: Double = 0.0,
    val pages: List<DocumentPage> = emptyList(),
    val bookMetadata: BookMetadata? = null,
    val summary: String? = null,
) {
    val isTerminal: Boolean get() = status in TERMINAL_STAGES
    val isCompleted: Boolean get() = status == "COMPLETED"

    companion object {
        val TERMINAL_STAGES = setOf("COMPLETED", "FAILED", "CANCELLED")
    }
}

@Serializable data class DocumentsResponse(val documents: List<OcrDocument>)
@Serializable data class DocumentResponse(val document: OcrDocument)
@Serializable data class JobResponse(val job: OcrDocument)
@Serializable data class ExtractResponse(val jobId: String, val document: OcrDocument? = null)
@Serializable data class BatchResponse(val jobs: List<OcrDocument>)
@Serializable data class UpdatePageRequest(val rawText: String)

@Serializable
data class JobEvent(
    val jobId: String,
    val documentId: String = "",
    val stage: String,
    val progress: Int = 0,
    val message: String = "",
    val timestamp: String = "",
    val error: String? = null,
    val page: JobPage? = null,
)

/** One finished page, sent while the rest of the document is still being read. */
@Serializable data class JobPage(val pageNumber: Int, val totalPages: Int = 1, val text: String = "", val confidence: Double = 0.0)

@Serializable data class LiveOcrLine(val text: String, val confidence: Double = 0.0, val bbox: BBox = BBox())
@Serializable data class LiveOcrResponse(val lines: List<LiveOcrLine> = emptyList(), val elapsedMs: Int = 0)

@Serializable data class EngineSettings(val mode: String = "auto", val quality: String = "balanced", val liveEnabled: Boolean = true)
/** Only the fields that are set are changed. */
@Serializable data class EngineUpdate(val mode: String? = null, val quality: String? = null, val liveEnabled: Boolean? = null)
@Serializable data class EngineDownload(val receivedBytes: Long = 0, val totalBytes: Long = 0)
@Serializable data class EngineModels(val totalBytes: Long = 0, val missingBytes: Long = 0, val download: EngineDownload? = null)
@Serializable data class LocalEngineStatus(val state: String = "", val error: String? = null, val models: EngineModels = EngineModels())
@Serializable data class CloudEngineStatus(val configured: Boolean = false, val state: String = "", val lastError: String? = null)
@Serializable data class EngineTimings(val succeeded: Int = 0, val failed: Int = 0, val medianMs: Int? = null)
@Serializable data class EngineMetrics(
    val cloud: EngineTimings = EngineTimings(),
    val local: EngineTimings = EngineTimings(),
    val live: EngineTimings = EngineTimings(),
    val fallbacks: Int = 0,
)

@Serializable
data class EngineStatus(
    val settings: EngineSettings = EngineSettings(),
    val activeEngine: String = "",
    val ready: Boolean = false,
    val cloud: CloudEngineStatus = CloudEngineStatus(),
    val local: LocalEngineStatus = LocalEngineStatus(),
    val metrics: EngineMetrics = EngineMetrics(),
)

@Serializable
data class LanguageDetectResponse(
    val primaryLanguage: String = "",
    val languages: List<LanguageSummary> = emptyList(),
    val isMultilingual: Boolean = false,
)

// Library
@Serializable
data class LibraryBook(
    val id: String,
    val documentId: String,
    val title: String,
    val author: String = "",
    val publisher: String = "",
    val edition: String = "",
    val publicationYear: String = "",
    val isbn: String = "",
    val language: String = "",
    val totalPages: Int = 0,
    val chapters: List<Chapter> = emptyList(),
    val createdAt: String = "",
    val qualityIndicator: String = "",
)

@Serializable data class BooksResponse(val books: List<LibraryBook>)
@Serializable data class BookResponse(val book: LibraryBook)

@Serializable
data class CreateBookRequest(
    val title: String? = null,
    val author: String? = null,
    val publisher: String? = null,
    val edition: String? = null,
    val publicationYear: String? = null,
    val isbn: String? = null,
)

@Serializable
data class SearchMatch(
    val bookId: String,
    val documentId: String,
    val bookTitle: String,
    val author: String = "",
    val language: String = "",
    val pageNumber: Int = 1,
    val snippet: String = "",
    val imageUrl: String? = null,
)

@Serializable data class SearchResponse(val query: String = "", val total: Int = 0, val matches: List<SearchMatch> = emptyList())

// Exams
@Serializable
data class ExamQuestion(
    val id: String = "",
    val questionNumber: String = "",
    val prompt: String = "",
    val referenceAnswer: String = "",
    val keyConcepts: List<String> = emptyList(),
    val markingScheme: String = "",
    val maxMarks: Double = 0.0,
    val partialCreditAllowed: Boolean = true,
    val negativeMarks: Double = 0.0,
    val section: String = "",
)

@Serializable
data class Exam(
    val id: String = "",
    val academicYear: String = "",
    val examName: String,
    val className: String = "",
    val section: String = "",
    val subject: String,
    val totalMaxMarks: Double = 0.0,
    val passingMarks: Double = 0.0,
    val createdAt: String = "",
    val questions: List<ExamQuestion> = emptyList(),
)

@Serializable
data class QuestionEvaluation(
    val questionId: String,
    val questionNumber: String = "",
    val extractedAnswer: String = "",
    val crossedOutDetected: Boolean = false,
    val recognitionConfidence: Double = 0.0,
    val aiSuggestedMarks: Double = 0.0,
    val maxMarks: Double = 0.0,
    val conceptCoveragePercent: Double = 0.0,
    val logicalStepsValid: Boolean = false,
    val mathematicalAccuracy: String = "",
    val missingContent: List<String> = emptyList(),
    val incorrectContent: List<String> = emptyList(),
    val aiExplanation: String = "",
    val teacherMarks: Double? = null,
    val teacherComment: String = "",
    val status: String = "PENDING_REVIEW",
) {
    val effectiveMarks: Double get() = teacherMarks ?: aiSuggestedMarks
}

@Serializable
data class AuditEntry(
    val id: String,
    val timestamp: String = "",
    val actor: String = "",
    val action: String = "",
    val questionNumber: String? = null,
    val previousValue: String? = null,
    val newValue: String? = null,
    val note: String? = null,
)

@Serializable
data class AnswerSheet(
    val id: String,
    val examId: String,
    val pageImages: List<String> = emptyList(),
    val studentName: String = "",
    val rollNumber: String = "",
    val admissionNumber: String = "",
    val className: String = "",
    val section: String = "",
    val subject: String = "",
    val identificationConfidence: Double = 0.0,
    val needsIdVerification: Boolean = true,
    val evaluations: List<QuestionEvaluation> = emptyList(),
    val provisionalTotal: Double = 0.0,
    val finalTotal: Double? = null,
    val maxTotal: Double = 0.0,
    val percentage: Double = 0.0,
    val grade: String = "",
    val passStatus: String = "PENDING_APPROVAL",
    val approvalStatus: String = "PROVISIONAL",
    val approvedBy: String? = null,
    val approvedAt: String? = null,
    val auditTrail: List<AuditEntry> = emptyList(),
    val createdAt: String = "",
) {
    val isApproved: Boolean get() = approvalStatus == "TEACHER_APPROVED"
}

@Serializable data class ExamsResponse(val exams: List<Exam>, val answerSheets: List<AnswerSheet> = emptyList())
@Serializable data class ExamResponse(val exam: Exam)
@Serializable data class AnswerSheetResponse(val answerSheet: AnswerSheet)

@Serializable
data class ApproveRequest(
    val sheetId: String,
    val action: String,
    val questionId: String? = null,
    val teacherMarks: Double? = null,
    val teacherComment: String? = null,
    val extractedAnswer: String? = null,
    val studentName: String? = null,
    val rollNumber: String? = null,
    val admissionNumber: String? = null,
)

// Export
@Serializable
data class Margins(val top: Double = 20.0, val right: Double = 18.0, val bottom: Double = 20.0, val left: Double = 18.0)

@Serializable
data class ExportSettings(
    val format: String = "PDF",
    val presetName: String = "Mobile",
    val pageSize: String = "A4",
    val customWidthMm: Double = 210.0,
    val customHeightMm: Double = 297.0,
    val orientation: String = "portrait",
    val columns: Int = 1,
    val marginsMm: Margins = Margins(),
    val fontFamily: String = "Noto Sans",
    val fontSizePt: Double = 11.0,
    val lineHeight: Double = 1.5,
    val letterSpacingPx: Double = 0.0,
    val paragraphSpacingPt: Double = 8.0,
    val textAlign: String = "left",
    val textColor: String = "#0f172a",
    val headingColor: String = "#1d4ed8",
    val tableHeaderColor: String = "#e2e8f0",
    val backgroundColor: String = "#ffffff",
    val borderColor: String = "#cbd5e1",
    val headerText: String = "",
    val footerText: String = "",
    val showPageNumbers: Boolean = true,
    val watermarkText: String = "",
    val showTableBorders: Boolean = true,
    val includeTables: Boolean = true,
    val includeEquations: Boolean = true,
    val includeHeadersFooters: Boolean = true,
    val includeMetadata: Boolean = true,
    val pdfSearchableLayer: Boolean = true,
    val pdfCompression: String = "standard",
    val docxIncludeToc: Boolean = false,
    val xlsxFreezeHeader: Boolean = true,
    val xlsxAutoFilter: Boolean = true,
    val pptxChapterSlides: Boolean = true,
    val csvDelimiter: String = ",",
    /** Mobile-only hint; the server ignores it. Used for "bold body" preview & DOCX weight in future. */
    val fontWeight: String = "normal",
)

@Serializable data class ExportCreateRequest(val documentId: String, val settings: ExportSettings)

@Serializable
data class ExportJob(
    val id: String,
    val documentId: String,
    val fileName: String,
    val format: String,
    val status: String = "",
    val fileSizeBytes: Long = 0,
    val pageCount: Int = 0,
    val validatedIntegrity: Boolean = false,
    val validationNotes: String = "",
    val createdAt: String = "",
    val downloadUrl: String = "",
)

@Serializable data class ExportCreateResponse(val exportJob: ExportJob)
@Serializable data class ExportsResponse(val exports: List<ExportJob>)

// Overview & billing
@Serializable
data class LanguageDistribution(val language: String, val pages: Int = 0, val percentage: Int = 0)

@Serializable
data class Overview(
    val totalDocuments: Int = 0,
    val totalPages: Int = 0,
    val completedJobs: Int = 0,
    val failedJobs: Int = 0,
    val activeQueueCount: Int = 0,
    val averageConfidence: Double = 0.0,
    val totalBooksDigitized: Int = 0,
    val totalAnswerSheets: Int = 0,
    val approvedResultsCount: Int = 0,
    val totalExports: Int = 0,
    val storageUsedBytes: Long = 0,
    val quotaLimitPages: Int = 0,
    val languageDistribution: List<LanguageDistribution> = emptyList(),
)

@Serializable
data class Organization(
    val id: String,
    val name: String,
    val workspaceMode: String = "general",
    val planId: String = "",
    val billingCycle: String = "monthly",
    val pageQuota: Int = 0,
    val pagesUsed: Int = 0,
)

@Serializable
data class SubscriptionPlan(
    val id: String,
    val category: String,
    val name: String,
    val monthlyPriceInr: Int? = null,
    val annualPriceInr: Int? = null,
    val pageQuota: Int = 0,
    val features: List<String> = emptyList(),
)

@Serializable
data class OverviewResponse(val overview: Overview, val organization: Organization, val plans: List<SubscriptionPlan> = emptyList(), val guest: GuestUsage? = null)

@Serializable
data class OrganizationUpdate(
    val workspaceMode: String? = null,
    val name: String? = null,
    val planId: String? = null,
    val billingCycle: String? = null,
)

@Serializable data class OrganizationResponse(val organization: Organization)
