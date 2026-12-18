package ai.scriptum.ocr.core.security

import ai.scriptum.ocr.data.remote.dto.PublicUser
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Stores the session token, the signed-in user and the database passphrase.
 * Every value is encrypted with [KeystoreCipher] before it reaches disk; nothing is hardcoded.
 */
@Singleton
class SecureStore @Inject constructor(
    @ApplicationContext context: Context,
    private val cipher: KeystoreCipher,
    private val json: Json,
) {
    private val prefs = context.getSharedPreferences("scriptum_secure", Context.MODE_PRIVATE)

    private val _session = MutableStateFlow(loadSession())
    val session: StateFlow<Session?> = _session.asStateFlow()

    data class Session(val token: String, val user: PublicUser)

    private fun loadSession(): Session? {
        val token = prefs.getString(KEY_TOKEN, null)?.let(cipher::decryptString) ?: return null
        val user = prefs.getString(KEY_USER, null)?.let(cipher::decryptString)
            ?.let { runCatching { json.decodeFromString(PublicUser.serializer(), it) }.getOrNull() } ?: return null
        return Session(token, user)
    }

    val token: String? get() = _session.value?.token

    fun saveSession(token: String, user: PublicUser) {
        prefs.edit()
            .putString(KEY_TOKEN, cipher.encryptString(token))
            .putString(KEY_USER, cipher.encryptString(json.encodeToString(PublicUser.serializer(), user)))
            .apply()
        _session.value = Session(token, user)
    }

    fun updateUser(user: PublicUser) {
        val t = token ?: return
        saveSession(t, user)
    }

    fun clearSession() {
        prefs.edit().remove(KEY_TOKEN).remove(KEY_USER).apply()
        _session.value = null
    }

    /** 32 random bytes generated once per install, used as the SQLCipher key. */
    @Synchronized
    fun databasePassphrase(): ByteArray {
        prefs.getString(KEY_DB, null)?.let(cipher::decrypt)?.let { return it }
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        prefs.edit().putString(KEY_DB, cipher.encrypt(bytes)).commit()
        return bytes
    }

    private companion object {
        const val KEY_TOKEN = "t"
        const val KEY_USER = "u"
        const val KEY_DB = "d"
    }
}
