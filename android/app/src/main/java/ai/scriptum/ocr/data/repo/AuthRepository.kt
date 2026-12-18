package ai.scriptum.ocr.data.repo

import ai.scriptum.ocr.core.files.FileStore
import ai.scriptum.ocr.core.network.apiCall
import ai.scriptum.ocr.core.security.SecureStore
import ai.scriptum.ocr.data.local.AppDatabase
import ai.scriptum.ocr.data.remote.ScriptumApi
import ai.scriptum.ocr.data.remote.dto.GuestUsage
import ai.scriptum.ocr.data.remote.dto.HealthResponse
import ai.scriptum.ocr.data.remote.dto.LoginRequest
import ai.scriptum.ocr.data.remote.dto.PublicUser
import ai.scriptum.ocr.data.remote.dto.RegisterRequest
import android.content.Context
import androidx.work.WorkManager
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuthRepository @Inject constructor(
    private val api: ScriptumApi,
    private val secureStore: SecureStore,
    private val firebaseAuth: FirebaseAuth,
    private val guestPresence: GuestPresenceRepository,
    private val db: AppDatabase,
    private val files: FileStore,
    private val workManager: WorkManager,
    @ApplicationContext private val context: Context,
) {
    val session: StateFlow<SecureStore.Session?> = secureStore.session

    private val _guestUsage = MutableStateFlow<GuestUsage?>(null)
    /** Page allowance of the current guest session; null for full accounts. */
    val guestUsage: StateFlow<GuestUsage?> = _guestUsage.asStateFlow()

    val isGuest: Boolean get() = session.value?.user?.isGuest == true

    suspend fun login(email: String, password: String): Result<PublicUser> = apiCall {
        val res = api.login(LoginRequest(email.trim(), password))
        secureStore.saveSession(res.token, res.user)
        _guestUsage.value = null
        res.user
    }

    suspend fun register(name: String, email: String, password: String): Result<PublicUser> = apiCall {
        val res = api.register(RegisterRequest(name.trim(), email.trim(), password))
        secureStore.saveSession(res.token, res.user)
        _guestUsage.value = null
        res.user
    }

    /**
     * Starts a guest session: an anonymous Firebase identity for realtime presence, plus a real
     * server-side guest account (private documents, small page allowance, no email needed).
     */
    suspend fun guestLogin(): Result<PublicUser> = apiCall {
        val firebaseUid = anonymousFirebaseUid()
        val res = api.guest()
        secureStore.saveSession(res.token, res.user)
        _guestUsage.value = res.guest
        guestPresence.start(firebaseUid)
        res.user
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

    /** Converts the guest into a full account. Everything scanned as a guest is kept. */
    suspend fun upgradeGuest(name: String, email: String, password: String): Result<PublicUser> = apiCall {
        val res = api.upgradeGuest(RegisterRequest(name.trim(), email.trim(), password))
        secureStore.saveSession(res.token, res.user)
        _guestUsage.value = null
        clearGuestPresence()
        res.user
    }

    /** Refreshes the cached user (role changes made by an admin take effect here). */
    suspend fun refreshMe(): Result<PublicUser> = apiCall {
        val me = api.me()
        secureStore.updateUser(me.user)
        _guestUsage.value = me.guest
        me.user
    }

    fun updateGuestUsage(usage: GuestUsage?) {
        if (isGuest) _guestUsage.value = usage
    }

    suspend fun health(): Result<HealthResponse> = apiCall { api.health() }

    suspend fun logout() {
        val wasGuest = isGuest
        // For a guest the server deletes the account and all of its documents.
        apiCall { api.logout() }
        secureStore.clearSession()
        _guestUsage.value = null
        clearGuestPresence()
        if (wasGuest) wipeLocalData()
    }

    fun clearGuestPresence() {
        guestPresence.stop()
        firebaseAuth.signOut()
    }

    /** Removes everything a guest left on this device: cached documents, queue, downloads and scans. */
    private suspend fun wipeLocalData() = withContext(Dispatchers.IO) {
        workManager.cancelAllWork()
        db.clearAllTables()
        listOf(files.scansDir, files.queueDir, files.exportsDir).forEach { dir -> dir.listFiles()?.forEach { it.deleteRecursively() } }
        File(context.filesDir, "library_books.json").delete()
    }
}
