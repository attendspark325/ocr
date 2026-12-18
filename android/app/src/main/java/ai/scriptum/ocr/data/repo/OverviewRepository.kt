package ai.scriptum.ocr.data.repo

import ai.scriptum.ocr.core.network.apiCall
import ai.scriptum.ocr.data.remote.ScriptumApi
import ai.scriptum.ocr.data.remote.dto.OrganizationUpdate
import ai.scriptum.ocr.data.remote.dto.OverviewResponse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class OverviewRepository @Inject constructor(private val api: ScriptumApi, private val auth: AuthRepository) {
    private val _overview = MutableStateFlow<OverviewResponse?>(null)
    val overview: StateFlow<OverviewResponse?> = _overview.asStateFlow()

    suspend fun refresh(): Result<OverviewResponse> = apiCall { api.overview().also { _overview.value = it; auth.updateGuestUsage(it.guest) } }

    suspend fun update(update: OrganizationUpdate) = apiCall {
        api.updateOrganization(update).organization.also { refresh() }
    }
}
