package ai.scriptum.ocr.ui.auth

import ai.scriptum.ocr.data.prefs.SettingsRepository
import ai.scriptum.ocr.data.repo.AuthRepository
import ai.scriptum.ocr.ui.navigation.Nav
import ai.scriptum.ocr.ui.navigation.Route
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AuthUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val serverStatus: String? = null,
    val testingServer: Boolean = false,
)

@HiltViewModel
class AuthViewModel @Inject constructor(
    private val auth: AuthRepository,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(AuthUiState())
    val state = _state.asStateFlow()
    val baseUrl get() = settings.settings.value.apiBaseUrl

    fun login(email: String, password: String, onSuccess: () -> Unit) {
        if (!email.contains('@')) { _state.update { it.copy(error = "Enter a valid email address.") }; return }
        if (password.isEmpty()) { _state.update { it.copy(error = "Enter your password.") }; return }
        launchAuth(suspend { auth.login(email, password) }, onSuccess)
    }

    fun register(name: String, email: String, password: String, confirm: String, onSuccess: () -> Unit) {
        val err = when {
            name.isBlank() -> "Enter your name."
            !email.contains('@') -> "Enter a valid email address."
            password.length < 8 -> "Password must be at least 8 characters."
            password != confirm -> "Passwords don't match."
            else -> null
        }
        if (err != null) { _state.update { it.copy(error = err) }; return }
        launchAuth(suspend { auth.register(name, email, password) }, onSuccess)
    }

    fun continueAsGuest(onSuccess: () -> Unit) = launchAuth(suspend { auth.guestLogin() }, onSuccess)

    fun upgrade(name: String, email: String, password: String, confirm: String, onSuccess: () -> Unit) {
        val err = when {
            name.isBlank() -> "Enter your name."
            !email.contains('@') -> "Enter a valid email address."
            password.length < 8 -> "Password must be at least 8 characters."
            password != confirm -> "Passwords don't match."
            else -> null
        }
        if (err != null) { _state.update { it.copy(error = err) }; return }
        launchAuth(suspend { auth.upgradeGuest(name, email, password) }, onSuccess)
    }

    private fun launchAuth(block: suspend () -> Result<*>, onSuccess: () -> Unit) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            block().onSuccess { _state.update { s -> s.copy(loading = false) }; onSuccess() }
                .onFailure { e -> _state.update { it.copy(loading = false, error = e.message) } }
        }
    }

    fun saveServer(url: String) = viewModelScope.launch {
        settings.setBaseUrl(url)
        testServer()
    }

    fun testServer() = viewModelScope.launch {
        _state.update { it.copy(testingServer = true, serverStatus = null) }
        val res = auth.health()
        _state.update {
            it.copy(
                testingServer = false,
                serverStatus = res.fold(
                    { h -> if (h.ocrReady || h.geminiConfigured) "Connected ✓ OCR engine ready" else "Connected ✓ but the server's OCR engine is not ready" },
                    { e -> "Not reachable: ${e.message}" },
                ),
            )
        }
    }

    fun clearError() = _state.update { it.copy(error = null) }
}

@Composable
private fun AuthScaffold(title: String, subtitle: String, content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding().imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier.widthIn(max = 460.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(24.dp))
            Box(
                Modifier.size(76.dp).clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Default.DocumentScanner, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(40.dp)) }
            Spacer(Modifier.height(20.dp))
            Text(title, style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(6.dp))
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(28.dp))
            content()
        }
    }
}

@Composable
private fun PasswordField(value: String, onChange: (String) -> Unit, label: String, imeAction: ImeAction, onDone: () -> Unit = {}) {
    var visible by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = imeAction),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility, if (visible) "Hide password" else "Show password")
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ServerSection(vm: AuthViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(false) }
    var url by rememberSaveable { mutableStateOf(vm.baseUrl) }
    TextButton(onClick = { open = !open }) {
        Icon(Icons.Default.Dns, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Server: ${vm.baseUrl}")
    }
    AnimatedVisibility(open) {
        Column(Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = url, onValueChange = { url = it }, label = { Text("OCR server URL") }, singleLine = true,
                supportingText = { Text("Your Scriptum backend, e.g. https://ocr.yourschool.in/") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { vm.saveServer(url) }) { Text("Save & test") }
                if (state.testingServer) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
            state.serverStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
        }
    }
}

@Composable
fun LoginScreen(nav: Nav, vm: AuthViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val submit = { vm.login(email, password) { nav.replaceAll(Route.Dashboard) } }
    AuthScaffold("Welcome back", "Sign in to your Scriptum workspace") {
        OutlinedTextField(
            value = email, onValueChange = { email = it; vm.clearError() }, label = { Text("Email") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next), modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        PasswordField(password, { password = it; vm.clearError() }, "Password", ImeAction.Done) { submit() }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) }
        Spacer(Modifier.height(20.dp))
        Button(onClick = { submit() }, enabled = !state.loading, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            if (state.loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary) else Text("Sign in")
        }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = { nav.go(Route.Register) }) { Text("New here? Create an account") }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = { vm.continueAsGuest { nav.replaceAll(Route.Dashboard) } },
            enabled = !state.loading,
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) {
            if (state.loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Text("Continue as guest")
        }
        Text(
            "Try scanning and OCR without an account. Guest documents are private, limited to a few pages, " +
                "and deleted when you sign out or after 7 days. Library and exams need an account.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
        Spacer(Modifier.height(16.dp))
        ServerSection(vm)
    }
}

@Composable
fun RegisterScreen(nav: Nav, vm: AuthViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val submit = { vm.register(name, email, password, confirm) { nav.replaceAll(Route.Dashboard) } }
    AuthScaffold("Create account", "The first account on a new server becomes its admin") {
        OutlinedTextField(name, { name = it; vm.clearError() }, label = { Text("Full name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(email, { email = it; vm.clearError() }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next))
        Spacer(Modifier.height(12.dp))
        PasswordField(password, { password = it; vm.clearError() }, "Password (min 8 characters)", ImeAction.Next)
        Spacer(Modifier.height(12.dp))
        PasswordField(confirm, { confirm = it; vm.clearError() }, "Confirm password", ImeAction.Done) { submit() }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) }
        Spacer(Modifier.height(20.dp))
        Button(onClick = { submit() }, enabled = !state.loading, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            if (state.loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary) else Text("Create account")
        }
        TextButton(onClick = { nav.back() }) { Text("Already have an account? Sign in") }
        Spacer(Modifier.height(8.dp))
        ServerSection(vm)
    }
}

/** Lets a guest create a full account. Documents scanned as a guest move to the new account. */
@Composable
fun UpgradeAccountScreen(nav: Nav, vm: AuthViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val submit = { vm.upgrade(name, email, password, confirm) { nav.replaceAll(Route.Dashboard) } }
    AuthScaffold("Save your work", "Create a free account. Everything you scanned as a guest is kept.") {
        OutlinedTextField(name, { name = it; vm.clearError() }, label = { Text("Full name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(email, { email = it; vm.clearError() }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next))
        Spacer(Modifier.height(12.dp))
        PasswordField(password, { password = it; vm.clearError() }, "Password (min 8 characters)", ImeAction.Next)
        Spacer(Modifier.height(12.dp))
        PasswordField(confirm, { confirm = it; vm.clearError() }, "Confirm password", ImeAction.Done) { submit() }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) }
        Spacer(Modifier.height(20.dp))
        Button(onClick = { submit() }, enabled = !state.loading, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            if (state.loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary) else Text("Create account")
        }
        TextButton(onClick = { nav.back() }) { Text("Not now") }
    }
}
