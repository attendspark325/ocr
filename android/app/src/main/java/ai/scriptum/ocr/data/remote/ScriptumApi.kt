package ai.scriptum.ocr.data.remote

import ai.scriptum.ocr.data.remote.dto.AnswerSheetResponse
import ai.scriptum.ocr.data.remote.dto.ApproveRequest
import ai.scriptum.ocr.data.remote.dto.AuthResponse
import ai.scriptum.ocr.data.remote.dto.BatchResponse
import ai.scriptum.ocr.data.remote.dto.BookResponse
import ai.scriptum.ocr.data.remote.dto.BooksResponse
import ai.scriptum.ocr.data.remote.dto.CreateBookRequest
import ai.scriptum.ocr.data.remote.dto.DocumentResponse
import ai.scriptum.ocr.data.remote.dto.DocumentsResponse
import ai.scriptum.ocr.data.remote.dto.EngineStatus
import ai.scriptum.ocr.data.remote.dto.EngineUpdate
import ai.scriptum.ocr.data.remote.dto.Exam
import ai.scriptum.ocr.data.remote.dto.ExamResponse
import ai.scriptum.ocr.data.remote.dto.ExamsResponse
import ai.scriptum.ocr.data.remote.dto.ExportCreateRequest
import ai.scriptum.ocr.data.remote.dto.ExportCreateResponse
import ai.scriptum.ocr.data.remote.dto.ExportsResponse
import ai.scriptum.ocr.data.remote.dto.ExtractResponse
import ai.scriptum.ocr.data.remote.dto.HealthResponse
import ai.scriptum.ocr.data.remote.dto.JobResponse
import ai.scriptum.ocr.data.remote.dto.LanguageDetectResponse
import ai.scriptum.ocr.data.remote.dto.LiveOcrResponse
import ai.scriptum.ocr.data.remote.dto.LoginRequest
import ai.scriptum.ocr.data.remote.dto.MeResponse
import ai.scriptum.ocr.data.remote.dto.OrganizationResponse
import ai.scriptum.ocr.data.remote.dto.OrganizationUpdate
import ai.scriptum.ocr.data.remote.dto.OverviewResponse
import ai.scriptum.ocr.data.remote.dto.RegisterRequest
import ai.scriptum.ocr.data.remote.dto.SearchResponse
import ai.scriptum.ocr.data.remote.dto.UpdatePageRequest
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.PartMap
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming
import retrofit2.http.Url

/** Scriptum REST API (server.ts, /api/v1). */
interface ScriptumApi {
    @GET("api/v1/health") suspend fun health(): HealthResponse

    // Auth
    @POST("api/v1/auth/login") suspend fun login(@Body body: LoginRequest): AuthResponse
    @POST("api/v1/auth/register") suspend fun register(@Body body: RegisterRequest): AuthResponse
    @POST("api/v1/auth/guest") suspend fun guest(): AuthResponse
    @POST("api/v1/auth/guest/upgrade") suspend fun upgradeGuest(@Body body: RegisterRequest): AuthResponse
    @GET("api/v1/auth/me") suspend fun me(): MeResponse
    @POST("api/v1/auth/logout") suspend fun logout(): ResponseBody

    // Overview / org
    @GET("api/v1/overview") suspend fun overview(): OverviewResponse
    @PATCH("api/v1/organization") suspend fun updateOrganization(@Body body: OrganizationUpdate): OrganizationResponse

    // OCR
    @Multipart
    @POST("api/v1/ocr/extract")
    suspend fun extractSingle(
        @Part file: MultipartBody.Part,
        @PartMap fields: Map<String, @JvmSuppressWildcards RequestBody>,
    ): ExtractResponse

    @Multipart
    @POST("api/v1/ocr/extract")
    suspend fun extractPages(
        @Part pages: List<MultipartBody.Part>,
        @PartMap fields: Map<String, @JvmSuppressWildcards RequestBody>,
    ): ExtractResponse

    @Multipart
    @POST("api/v1/ocr/batch")
    suspend fun batch(
        @Part files: List<MultipartBody.Part>,
        @PartMap fields: Map<String, @JvmSuppressWildcards RequestBody>,
    ): BatchResponse

    /** Reads one camera frame. Nothing is stored and no pages are charged. */
    @Multipart
    @POST("api/v1/ocr/live")
    suspend fun live(
        @Part frame: MultipartBody.Part,
        @PartMap fields: Map<String, @JvmSuppressWildcards RequestBody>,
    ): LiveOcrResponse

    // OCR engine management
    @GET("api/v1/ocr/engine") suspend fun engine(): EngineStatus
    @PATCH("api/v1/ocr/engine") suspend fun updateEngine(@Body body: EngineUpdate): EngineStatus
    @POST("api/v1/ocr/engine/prepare") suspend fun prepareEngine(): EngineStatus

    @Multipart
    @POST("api/v1/ocr/detect-language")
    suspend fun detectLanguage(@Part file: MultipartBody.Part): LanguageDetectResponse

    @Multipart
    @POST("api/v1/ocr/detect-language")
    suspend fun detectLanguageText(@PartMap fields: Map<String, @JvmSuppressWildcards RequestBody>): LanguageDetectResponse

    @GET("api/v1/documents") suspend fun documents(): DocumentsResponse
    @GET("api/v1/jobs/{id}") suspend fun job(@Path("id") id: String): JobResponse
    @GET("api/v1/results/{id}") suspend fun result(@Path("id") id: String): DocumentResponse
    @POST("api/v1/jobs/{id}/cancel") suspend fun cancel(@Path("id") id: String): ResponseBody
    @DELETE("api/v1/documents/{id}") suspend fun deleteDocument(@Path("id") id: String): ResponseBody

    @PATCH("api/v1/documents/{id}/pages/{page}")
    suspend fun updatePage(@Path("id") id: String, @Path("page") page: Int, @Body body: UpdatePageRequest): DocumentResponse

    // Library
    @GET("api/v1/library/books") suspend fun books(): BooksResponse
    @POST("api/v1/library/books/from-document/{docId}")
    suspend fun createBook(@Path("docId") docId: String, @Body body: CreateBookRequest): BookResponse
    @GET("api/v1/library/search")
    suspend fun searchLibrary(@Query("q") q: String, @Query("language") language: String? = null): SearchResponse

    // Exams
    @GET("api/v1/exams") suspend fun exams(): ExamsResponse
    @POST("api/v1/exams") suspend fun createExam(@Body exam: Exam): ExamResponse

    @Multipart
    @POST("api/v1/exams/evaluate")
    suspend fun evaluateSheet(
        @Part file: MultipartBody.Part,
        @PartMap fields: Map<String, @JvmSuppressWildcards RequestBody>,
    ): AnswerSheetResponse

    @POST("api/v1/exams/approve") suspend fun approve(@Body body: ApproveRequest): AnswerSheetResponse

    // Export
    @POST("api/v1/export/create") suspend fun createExport(@Body body: ExportCreateRequest): ExportCreateResponse
    @GET("api/v1/exports") suspend fun exports(): ExportsResponse

    /** Streams any server file (export, marksheet, archive) without buffering it in memory. */
    @Streaming @GET suspend fun download(@Url url: String): ResponseBody
}
