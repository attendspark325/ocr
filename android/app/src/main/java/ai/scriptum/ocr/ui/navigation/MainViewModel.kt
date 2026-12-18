package ai.scriptum.ocr.ui.navigation

import ai.scriptum.ocr.core.files.FileStore
import ai.scriptum.ocr.core.network.AuthEvents
import ai.scriptum.ocr.core.network.ConnectivityObserver
import ai.scriptum.ocr.data.prefs.SettingsRepository
import ai.scriptum.ocr.data.repo.AuthRepository
import ai.scriptum.ocr.scanner.ScanPurpose
import ai.scriptum.ocr.ui.ocr.OcrDraft
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class MainViewModel @Inject constructor(
    private val auth: AuthRepository,
    settingsRepo: SettingsRepository,
    connectivity: ConnectivityObserver,
    authEvents: AuthEvents,
    private val files: FileStore,
    private val draft: OcrDraft,
) : ViewModel() {
    val settings = settingsRepo.settings
    val isOnline = connectivity.isOnline
    val session = auth.session
    val guestUsage = auth.guestUsage

    private val _startRoute = MutableStateFlow<Route?>(null)
    val startRoute: StateFlow<Route?> = _startRoute.asStateFlow()

    private val _navEvents = Channel<Route>(Channel.BUFFERED)
    val navEvents = _navEvents.receiveAsFlow()

    init {
        val s = settings.value
        _startRoute.value = when {
            !s.onboardingDone -> Route.Onboarding
            auth.session.value == null -> Route.Login
            else -> Route.Dashboard
        }
        if (auth.session.value?.user?.role == "guest") viewModelScope.launch { auth.resumeGuestPresence() }
        // Also for guests: refreshes the guest page allowance shown in the banner.
        if (auth.session.value != null) viewModelScope.launch { auth.refreshMe() }
        viewModelScope.launch {
            authEvents.unauthorized.collect {
                auth.clearGuestPresence()
                _navEvents.send(Route.Login)
            }
        }
    }

    fun onSharedFile(uri: Uri) {
        viewModelScope.launch {
            runCatching { files.copyToQueue(uri) }.onSuccess { (file, mime) ->
                draft.set(listOf(OcrDraft.Item(file, mime, files.displayName(uri))), ScanPurpose.GENERAL, fromScanner = false)
                if (auth.session.value != null) _navEvents.send(Route.OcrSetup)
            }
        }
    }
}
