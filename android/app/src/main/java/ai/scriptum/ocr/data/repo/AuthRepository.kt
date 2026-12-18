package ai.scriptum.ocr.data.repo

import ai.scriptum.ocr.core.network.apiCall
import ai.scriptum.ocr.core.security.SecureStore
import ai.scriptum.ocr.data.remote.ScriptumApi
import ai.scriptum.ocr.data.remote.dto.HealthResponse
import ai.scriptum.ocr.data.remote.dto.LoginRequest
import ai.scriptum.ocr.data.remote.dto.PublicUser
import ai.scriptum.ocr.data.remote.dto.RegisterRequest
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuthRepository @Inject constructor(
    private val api: ScriptumApi,
    private val secureStore: SecureStore,
    private val firebaseAuth: FirebaseAuth,
    private val guestPresence: GuestPresenceRepository,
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

    suspend fun guestLogin(): Result<PublicUser> = apiCall {
        val firebaseUid = anonymousFirebaseUid()
        val response = api.guest()
        secureStore.saveSession(response.token, response.user)
        guestPresence.start(firebaseUid)
        response.user
    }

    suspend fun resumeGuestPresence(): Result<Unit> = apiCall {
        guestPresence.start(anonymousFirebaseUid())
    }.onFailure { guestPresence.reportFailure(it.message ?: "Firebase guest sign-in failed.") }

    private suspend fun anonymousFirebaseUid(): String {
        firebaseAuth.currentUser?.takeIf { it.isAnonymous }?.uid?.let { return it }
        firebaseAuth.signOut()
        return firebaseAuth.signInAnonymously().await().user?.uid
            ?: error("Firebase did not return an anonymous guest account.")
    }

    /** Refreshes the cached user (role changes made by an admin take effect here). */
    suspend fun refreshMe(): Result<PublicUser> = apiCall {
        api.me().user.also { secureStore.updateUser(it) }
    }

    suspend fun health(): Result<HealthResponse> = apiCall { api.health() }

    suspend fun logout() {
        apiCall { api.logout() }
        secureStore.clearSession()
        guestPresence.stop()
        firebaseAuth.signOut()
    }

    fun clearGuestPresence() {
        guestPresence.stop()
        firebaseAuth.signOut()
    }
}
