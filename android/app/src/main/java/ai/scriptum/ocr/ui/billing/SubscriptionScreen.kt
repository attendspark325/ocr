package ai.scriptum.ocr.ui.billing

import ai.scriptum.ocr.data.remote.dto.OrganizationUpdate
import ai.scriptum.ocr.data.remote.dto.SubscriptionPlan
import ai.scriptum.ocr.data.repo.AuthRepository
import ai.scriptum.ocr.data.repo.OverviewRepository
import ai.scriptum.ocr.ui.components.AppTopBar
import ai.scriptum.ocr.ui.components.ErrorState
import ai.scriptum.ocr.ui.components.LoadingState
import ai.scriptum.ocr.ui.components.SectionCard
import ai.scriptum.ocr.ui.components.StatusPill
import ai.scriptum.ocr.ui.navigation.Nav
import ai.scriptum.ocr.ui.theme.SuccessGreen
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class SubscriptionViewModel @Inject constructor(private val repo: OverviewRepository, auth: AuthRepository) : ViewModel() {
    val overview = repo.overview
    val session = auth.session
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    fun refresh() = viewModelScope.launch { repo.refresh().onFailure { _error.value = it.message } }
    fun change(update: OrganizationUpdate) = viewModelScope.launch { repo.update(update).onFailure { _error.value = it.message } }
}

private val inr = NumberFormat.getCurrencyInstance(Locale("en", "IN")).apply { maximumFractionDigits = 0 }

@Composable
fun SubscriptionScreen(nav: Nav, vm: SubscriptionViewModel = hiltViewModel()) {
    val o by vm.overview.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val session by vm.session.collectAsStateWithLifecycle()
    val isAdmin = session?.user?.isAdmin == true
    var confirm by remember { mutableStateOf<SubscriptionPlan?>(null) }
    LaunchedEffect(Unit) { vm.refresh() }
    Scaffold(topBar = { AppTopBar("Subscription & usage", onBack = { nav.back() }) }) { padding ->
        val data = o
        if (data == null) { if (error != null) ErrorState(error!!, { vm.refresh() }, Modifier.padding(padding)) else LoadingState(modifier = Modifier.padding(padding)); return@Scaffold }
        val org = data.organization
        val annual = org.billingCycle == "annual"
        LazyVerticalGrid(GridCells.Adaptive(300.dp), Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                SectionCard(title = "This month") {
                    Text("${org.pagesUsed} of ${org.pageQuota} pages used", style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(progress = { if (org.pageQuota > 0) org.pagesUsed.toFloat() / org.pageQuota else 0f }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Text("${data.overview.completedJobs} completed · ${data.overview.failedJobs} failed · ${data.overview.totalExports} exports · ${data.overview.approvedResultsCount} approved results", style = MaterialTheme.typography.bodySmall)
                    data.overview.languageDistribution.takeIf { it.isNotEmpty() }?.let { l -> Text("Languages: " + l.joinToString { "${it.language} ${it.percentage}%" }, style = MaterialTheme.typography.bodySmall) }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        SegmentedButton(!annual, { if (isAdmin) vm.change(OrganizationUpdate(billingCycle = "monthly")) }, SegmentedButtonDefaults.itemShape(0, 2), enabled = isAdmin) { Text("Monthly") }
                        SegmentedButton(annual, { if (isAdmin) vm.change(OrganizationUpdate(billingCycle = "annual")) }, SegmentedButtonDefaults.itemShape(1, 2), enabled = isAdmin) { Text("Annual") }
                    }
                    Text(
                        if (isAdmin) "Plan changes are applied by your Scriptum server. Payment is handled by your organisation's billing, not inside this app."
                        else "Only workspace admins can change the plan.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp),
                    )
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            }
            items(data.plans, key = { it.id }) { p ->
                val current = p.id == org.planId
                Card(
                    colors = CardDefaults.cardColors(containerColor = if (current) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface),
                    border = if (current) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row {
                            Column(Modifier.weight(1f)) {
                                Text(p.name, style = MaterialTheme.typography.titleMedium)
                                Text(p.category, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (current) StatusPill("Current", SuccessGreen)
                        }
                        val price = if (annual) p.annualPriceInr else p.monthlyPriceInr
                        Text(price?.let { if (it == 0) "Free" else "${inr.format(it)} / ${if (annual) "year" else "month"}" } ?: "Contact sales", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(vertical = 8.dp))
                        p.features.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                        if (!current && isAdmin) OutlinedButton(onClick = { confirm = p }, modifier = Modifier.padding(top = 10.dp)) { Text("Switch to ${p.name}") }
                    }
                }
            }
        }
    }
    confirm?.let { p ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Switch to ${p.name}?") },
            text = { Text("Your page quota becomes ${p.pageQuota} pages per month.") },
            confirmButton = { TextButton(onClick = { vm.change(OrganizationUpdate(planId = p.id)); confirm = null }) { Text("Switch") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}
