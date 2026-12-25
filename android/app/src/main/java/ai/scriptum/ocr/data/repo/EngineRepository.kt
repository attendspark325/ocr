package ai.scriptum.ocr.data.repo

import ai.scriptum.ocr.core.network.apiCall
import ai.scriptum.ocr.data.remote.ScriptumApi
import ai.scriptum.ocr.data.remote.dto.EngineStatus
import ai.scriptum.ocr.data.remote.dto.EngineUpdate
import javax.inject.Inject
import javax.inject.Singleton

/** Status and settings of the server's OCR engines. Only admins can change them; the server enforces it. */
@Singleton
class EngineRepository @Inject constructor(private val api: ScriptumApi) {
    suspend fun status(): Result<EngineStatus> = apiCall { api.engine() }
    suspend fun update(update: EngineUpdate): Result<EngineStatus> = apiCall { api.updateEngine(update) }
    suspend fun prepare(): Result<EngineStatus> = apiCall { api.prepareEngine() }
}
