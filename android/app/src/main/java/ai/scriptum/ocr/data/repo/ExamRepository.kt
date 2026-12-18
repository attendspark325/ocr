package ai.scriptum.ocr.data.repo

import ai.scriptum.ocr.core.network.apiCall
import ai.scriptum.ocr.data.remote.ScriptumApi
import ai.scriptum.ocr.data.remote.dto.AnswerSheet
import ai.scriptum.ocr.data.remote.dto.ApproveRequest
import ai.scriptum.ocr.data.remote.dto.Exam
import ai.scriptum.ocr.data.remote.dto.ExamsResponse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Examination workspace. Marks are only ever finalised by the server's approve endpoint, which
 * requires an authenticated teacher/admin account; the app never computes "final" marks itself.
 */
@Singleton
class ExamRepository @Inject constructor(private val api: ScriptumApi) {
    private val _state = MutableStateFlow(ExamsResponse(emptyList(), emptyList()))
    val state: StateFlow<ExamsResponse> = _state.asStateFlow()

    suspend fun refresh(): Result<ExamsResponse> = apiCall { api.exams().also { _state.value = it } }

    suspend fun createExam(exam: Exam): Result<Exam> = apiCall {
        api.createExam(exam).exam.also { created -> _state.update { it.copy(exams = listOf(created) + it.exams) } }
    }

    /** Synchronous evaluation; used by the upload worker (so it is queued & retried offline). */
    suspend fun evaluateSheetNow(examId: String, file: File, mime: String): AnswerSheet {
        val part = MultipartBody.Part.createFormData("file", file.name.substringAfter('_'), file.asRequestBody(mime.toMediaTypeOrNull()))
        val sheet = api.evaluateSheet(part, mapOf("examId" to examId.toRequestBody("text/plain".toMediaTypeOrNull()))).answerSheet
        upsertSheet(sheet)
        return sheet
    }

    private fun upsertSheet(sheet: AnswerSheet) = _state.update { s ->
        val others = s.answerSheets.filterNot { it.id == sheet.id }
        s.copy(answerSheets = listOf(sheet) + others)
    }

    private suspend fun approve(req: ApproveRequest): Result<AnswerSheet> =
        apiCall { api.approve(req).answerSheet.also(::upsertSheet) }

    suspend fun updateQuestion(sheetId: String, questionId: String, marks: Double?, comment: String?, answer: String?) =
        approve(ApproveRequest(sheetId, "UPDATE_QUESTION", questionId = questionId, teacherMarks = marks, teacherComment = comment, extractedAnswer = answer))

    suspend fun verifyIdentity(sheetId: String, name: String, roll: String, admission: String?) =
        approve(ApproveRequest(sheetId, "UPDATE_IDENTITY", studentName = name, rollNumber = roll, admissionNumber = admission))

    suspend fun approveSheet(sheetId: String) = approve(ApproveRequest(sheetId, "APPROVE_SHEET"))

    suspend fun reopenSheet(sheetId: String, reason: String) = approve(ApproveRequest(sheetId, "REOPEN_SHEET", teacherComment = reason))

    fun marksheetUrl(examId: String, approvedOnly: Boolean) = "api/v1/exams/$examId/marksheet.csv?approvedOnly=$approvedOnly"
}
