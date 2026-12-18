package ai.scriptum.ocr.ui.profile

import ai.scriptum.ocr.data.repo.AuthRepository
import ai.scriptum.ocr.data.repo.GuestPresenceRepository
import ai.scriptum.ocr.data.repo.OverviewRepository
import ai.scriptum.ocr.ui.components.AppTopBar
import ai.scriptum.ocr.ui.components.SectionCard
import ai.scriptum.ocr.ui.components.StatusPill
import ai.scriptum.ocr.ui.components.prettyDate
import ai.scriptum.ocr.ui.navigation.Nav
import ai.scriptum.ocr.ui.navigation.Route
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ProfileViewModel @Inject constructor(
    private val auth: AuthRepository,
    private val overview: OverviewRepository,
    presence: GuestPresenceRepository,
) : ViewModel() {
    val session = auth.session
    val org = overview.overview
    val presence = presence.status
    fun refresh() = viewModelScope.launch { auth.refreshMe(); if (org.value == null) overview.refresh() }
    fun logout(then: () -> Unit) = viewModelScope.launch { auth.logout(); then() }
}

@Composable
fun ProfileScreen(nav: Nav, vm: ProfileViewModel = hiltViewModel()) {
    val session by vm.session.collectAsStateWithLifecycle()
    val org by vm.org.collectAsStateWithLifecycle()
    val presence by vm.presence.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.refresh() }
    val user = session?.user
    Scaffold(topBar = { AppTopBar("Profile") }) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(88.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                Text(user?.name?.split(' ')?.mapNotNull { it.firstOrNull()?.uppercase() }?.take(2)?.joinToString("") ?: "?", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onPrimary)
            }
            Text(user?.name ?: "", style = MaterialTheme.typography.titleLarge)
            Text(user?.email ?: "", color = MaterialTheme.colorScheme.onSurfaceVariant)
            user?.let { StatusPill(it.role.replaceFirstChar { c -> c.uppercase() }, MaterialTheme.colorScheme.primary) }
            if (user?.role == "guest") {
                Text("Firebase realtime presence: $presence", style = MaterialTheme.typography.bodySmall)
            }
            SectionCard(Modifier.widthIn(max = 560.dp)) {
                Text("Workspace", style = MaterialTheme.typography.labelLarge)
                Text(org?.organization?.name ?: "—", style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(6.dp))
                Text(
                    when (user?.role) {
                        "admin" -> "Admin: manage plan, users and roles; can also act as a teacher."
                        "teacher" -> "Teacher: create exams, evaluate answer sheets and approve final marks."
                        "guest" -> "Guest: explore and test workspace features. Teacher and admin actions are unavailable."
                        else -> "Member: scan, OCR, library and export. Ask an admin for the Teacher role to approve marks."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                user?.createdAt?.takeIf { it.isNotBlank() }?.let { Text("Member since ${prettyDate(it)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth()) {
                ListItem(headlineContent = { Text("Subscription & usage") }, leadingContent = { Icon(Icons.Default.CreditCard, null) }, modifier = Modifier.clickableItem { nav.go(Route.Subscription) })
                ListItem(headlineContent = { Text("Downloads") }, leadingContent = { Icon(Icons.Default.Download, null) }, modifier = Modifier.clickableItem { nav.go(Route.Downloads) })
                ListItem(headlineContent = { Text("Settings") }, leadingContent = { Icon(Icons.Default.Settings, null) }, modifier = Modifier.clickableItem { nav.go(Route.Settings) })
                ListItem(headlineContent = { Text("Sign out", color = MaterialTheme.colorScheme.error) }, leadingContent = { Icon(Icons.AutoMirrored.Filled.Logout, null, tint = MaterialTheme.colorScheme.error) }, modifier = Modifier.clickableItem { confirm = true })
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Sign out?") },
        text = { Text("Queued uploads stay on this device and continue after you sign in again.") },
        confirmButton = { TextButton(onClick = { confirm = false; vm.logout { nav.replaceAll(Route.Login) } }) { Text("Sign out") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
    )
}

private fun Modifier.clickableItem(onClick: () -> Unit) = this.clickable(onClick = onClick)
