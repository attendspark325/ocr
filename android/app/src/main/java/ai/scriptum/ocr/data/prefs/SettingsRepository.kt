package ai.scriptum.ocr.data.prefs

import ai.scriptum.ocr.BuildConfig
import ai.scriptum.ocr.ondevice.LiveScript
import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore by preferencesDataStore(name = "settings")

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class AppSettings(
    val apiBaseUrl: String = BuildConfig.DEFAULT_API_BASE_URL,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val onboardingDone: Boolean = false,
    val wifiOnlyUploads: Boolean = false,
    val defaultProfile: String = "auto",
    val defaultMode: String = "general",
    val preferredLanguages: Set<String> = emptySet(),
    val autoCapture: Boolean = true,
    val keepOriginals: Boolean = true,
    val liveScript: LiveScript? = null,
)

@Singleton
class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    appScope: CoroutineScope,
) {
    private object Keys {
        val baseUrl = stringPreferencesKey("api_base_url")
        val theme = stringPreferencesKey("theme_mode")
        val onboarding = booleanPreferencesKey("onboarding_done")
        val wifiOnly = booleanPreferencesKey("wifi_only")
        val profile = stringPreferencesKey("default_profile")
        val mode = stringPreferencesKey("default_mode")
        val languages = stringPreferencesKey("preferred_languages")
        val autoCapture = booleanPreferencesKey("auto_capture")
        val keepOriginals = booleanPreferencesKey("keep_originals")
        val liveScript = stringPreferencesKey("live_script")
    }

    private fun Preferences.toSettings() = AppSettings(
        apiBaseUrl = this[Keys.baseUrl] ?: BuildConfig.DEFAULT_API_BASE_URL,
        themeMode = this[Keys.theme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
        onboardingDone = this[Keys.onboarding] ?: false,
        wifiOnlyUploads = this[Keys.wifiOnly] ?: false,
        defaultProfile = this[Keys.profile] ?: "auto",
        defaultMode = this[Keys.mode] ?: "general",
        preferredLanguages = this[Keys.languages]?.split('|')?.filter { it.isNotBlank() }?.toSet() ?: emptySet(),
        autoCapture = this[Keys.autoCapture] ?: true,
        keepOriginals = this[Keys.keepOriginals] ?: true,
        liveScript = LiveScript.entries.find { it.name == this[Keys.liveScript] },
    )

    /** Read once synchronously at startup so the HTTP stack has a base URL before first request. */
    private val initial: AppSettings = runBlocking { context.dataStore.data.first().toSettings() }

    val settings: StateFlow<AppSettings> = context.dataStore.data
        .map { it.toSettings() }
        .stateIn(appScope, SharingStarted.Eagerly, initial)

    suspend fun setBaseUrl(url: String) = context.dataStore.edit { it[Keys.baseUrl] = normalizeBaseUrl(url) }
    suspend fun setTheme(mode: ThemeMode) = context.dataStore.edit { it[Keys.theme] = mode.name }
    suspend fun setOnboardingDone() = context.dataStore.edit { it[Keys.onboarding] = true }
    suspend fun setWifiOnly(v: Boolean) = context.dataStore.edit { it[Keys.wifiOnly] = v }
    suspend fun setDefaultProfile(v: String) = context.dataStore.edit { it[Keys.profile] = v }
    suspend fun setDefaultMode(v: String) = context.dataStore.edit { it[Keys.mode] = v }
    suspend fun setPreferredLanguages(v: Set<String>) = context.dataStore.edit { it[Keys.languages] = v.joinToString("|") }
    suspend fun setAutoCapture(v: Boolean) = context.dataStore.edit { it[Keys.autoCapture] = v }
    suspend fun setKeepOriginals(v: Boolean) = context.dataStore.edit { it[Keys.keepOriginals] = v }
    suspend fun setLiveScript(v: LiveScript) = context.dataStore.edit { it[Keys.liveScript] = v.name }

    companion object {
        fun normalizeBaseUrl(raw: String): String {
            var u = raw.trim()
            if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://$u"
            if (!u.endsWith("/")) u += "/"
            return u
        }
    }
}
