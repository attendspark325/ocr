package ai.scriptum.ocr.data.repo

import ai.scriptum.ocr.core.network.apiCall
import ai.scriptum.ocr.core.security.SecureStore
import ai.scriptum.ocr.data.remote.ScriptumApi
import ai.scriptum.ocr.data.remote.dto.HealthResponse
import ai.scriptum.ocr.data.remote.dto.LoginRequest
import ai.scriptum.ocr.data.remote.dto.PublicUser
import ai.scriptum.ocr.data.remote.dto.RegisterRequest
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuthRepository @Inject constructor(
    private val api: ScriptumApi,
    private val secureStore: SecureStore,
) {
    val session: StateFlow<SecureStore.Session?> = secureStore.session

    suspend fun login(email: String, password: String): Result<PublicUser> = apiCall {
        val res = api.login(LoginRequest(email.trim(), password))
        secureStore.saveSession(res.token, res.user)
        res.user
    }

    suspend fun register(name: String, email: String, password: String): Result<PublicUser> = apiCall {
        val res = api.register(RegisterRequest(name.trim(), email.trim(), password))
        secureStore.saveSession(res.token, res.user)
        res.user
    }

    /** Refreshes the cached user (role changes made by an admin take effect here). */
    suspend fun refreshMe(): Result<PublicUser> = apiCall {
        api.me().user.also { secureStore.updateUser(it) }
    }

    suspend fun health(): Result<HealthResponse> = apiCall { api.health() }

    suspend fun logout() {
        apiCall { api.logout() }
        secureStore.clearSession()
    }
}
