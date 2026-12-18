package ai.scriptum.ocr.ui.exam

import ai.scriptum.ocr.core.network.BaseUrlInterceptor
import ai.scriptum.ocr.data.remote.dto.AnswerSheet
import ai.scriptum.ocr.data.remote.dto.Exam
import ai.scriptum.ocr.data.remote.dto.ExamQuestion
import ai.scriptum.ocr.data.remote.dto.QuestionEvaluation
import ai.scriptum.ocr.data.repo.AuthRepository
import ai.scriptum.ocr.data.repo.ExamRepository
import ai.scriptum.ocr.data.repo.ExportRepository
import ai.scriptum.ocr.ui.components.AppTopBar
import ai.scriptum.ocr.ui.components.EmptyState
import ai.scriptum.ocr.ui.components.ErrorState
import ai.scriptum.ocr.ui.components.LoadingState
import ai.scriptum.ocr.ui.components.SectionCard
import ai.scriptum.ocr.ui.components.StatusPill
import ai.scriptum.ocr.ui.components.formatMarks
import ai.scriptum.ocr.ui.components.prettyDate
import ai.scriptum.ocr.ui.components.stageColor
import ai.scriptum.ocr.ui.navigation.Nav
import ai.scriptum.ocr.ui.navigation.Route
import ai.scriptum.ocr.ui.theme.SuccessGreen
import ai.scriptum.ocr.ui.theme.WarningAmber
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ExamViewModel @Inject constructor(
    private val repo: ExamRepository,
    private val exports: ExportRepository,
    auth: AuthRepository,
) : ViewModel() {
    val state = repo.state
    val session = auth.session
    private val _refreshing = MutableStateFlow(false)
    val refreshing = _refreshing.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()
    private val _saving = MutableStateFlow(false)
    val saving = _saving.asStateFlow()

    init { refresh() }

    fun refresh() = viewModelScope.launch {
        _refreshing.value = true
        repo.refresh().onFailure { _error.value = it.message }.onSuccess { _error.value = null }
        _refreshing.value = false
    }

    fun create(exam: Exam, onDone: (String) -> Unit) = viewModelScope.launch {
        _saving.value = true
        repo.createExam(exam).onSuccess { onDone(it.id) }.onFailure { _message.value = it.message }
        _saving.value = false
    }

    private fun act(block: suspend () -> Result<AnswerSheet>, ok: String) = viewModelScope.launch {
        _saving.value = true
        block().onSuccess { _message.value = ok }.onFailure { _message.value = it.message }
        _saving.value = false
    }

    fun saveQuestion(sheetId: String, ev: QuestionEvaluation, marks: Double?, comment: String, answer: String) =
        act({ repo.updateQuestion(sheetId, ev.questionId, marks, comment, answer) }, "Q${ev.questionNumber} saved")

    fun verifyIdentity(sheetId: String, name: String, roll: String, admission: String) =
        act({ repo.verifyIdentity(sheetId, name, roll, admission) }, "Student identity verified")

    fun approve(sheetId: String) = act({ repo.approveSheet(sheetId) }, "Result approved and locked")
    fun reopen(sheetId: String, reason: String) = act({ repo.reopenSheet(sheetId, reason) }, "Result re-opened for review")

    fun downloadMarksheet(exam: Exam, approvedOnly: Boolean) = viewModelScope.launch {
        exports.enqueueDownload(repo.marksheetUrl(exam.id, approvedOnly), "${exam.examName}_${exam.className}_marksheet.csv", "CSV", null,
            if (approvedOnly) "Teacher-approved results only" else "Includes PROVISIONAL rows (clearly marked)")
        _message.value = "Marksheet download started — see Downloads."
    }

    fun clearMessage() { _message.value = null }
}

@Composable
private fun RoleNotice(isTeacher: Boolean) {
    if (!isTeacher) SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Lock, null, tint = WarningAmber)
            Spacer(Modifier.width(10.dp))
            Text("You can view results, but only accounts with the Teacher or Admin role can create exams, evaluate sheets and approve marks. Ask your workspace admin for access.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun ExamsScreen(nav: Nav, vm: ExamViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val session by vm.session.collectAsStateWithLifecycle()
    val isTeacher = session?.user?.isTeacher == true
    Scaffold(
        topBar = { AppTopBar("School examinations", subtitle = "${state.exams.size} exam(s) · ${state.answerSheets.size} answer sheet(s)") },
        floatingActionButton = { if (isTeacher) ExtendedFloatingActionButton(onClick = { nav.go(Route.CreateExam) }, icon = { Icon(Icons.Default.Add, null) }, text = { Text("New exam") }) },
    ) { padding ->
        PullToRefreshBox(refreshing, { vm.refresh() }, Modifier.padding(padding).fillMaxSize()) {
            LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { RoleNotice(isTeacher) }
                error?.let { item { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) } }
                if (state.exams.isEmpty() && !refreshing) item { EmptyState("No exams yet", "Create an exam with a marking rubric, then scan answer sheets for AI-assisted evaluation.", Icons.Default.School) }
                items(state.exams, key = { it.id }) { e ->
                    val sheets = state.answerSheets.filter { it.examId == e.id }
                    Card(onClick = { nav.go(Route.ExamDetail(e.id)) }) {
                        Column(Modifier.padding(16.dp)) {
                            Text(e.examName, style = MaterialTheme.typography.titleMedium)
                            Text("${e.subject} · ${e.className} ${e.section} · ${e.academicYear}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                StatusPill("${e.questions.size} questions · ${formatMarks(e.totalMaxMarks)} marks", MaterialTheme.colorScheme.primary)
                                StatusPill("${sheets.count { it.isApproved }}/${sheets.size} approved", if (sheets.isNotEmpty() && sheets.all { it.isApproved }) SuccessGreen else WarningAmber)
                            }
                        }
                    }
                }
            }
        }
    }
}

private class QuestionDraft {
    var prompt by mutableStateOf("")
    var reference by mutableStateOf("")
    var concepts by mutableStateOf("")
    var scheme by mutableStateOf("")
    var maxMarks by mutableStateOf("5")
    var partial by mutableStateOf(true)
}

@Composable
fun CreateExamScreen(nav: Nav, vm: ExamViewModel = hiltViewModel()) {
    val saving by vm.saving.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); vm.clearMessage() } }
    var name by rememberSaveable { mutableStateOf("") }
    var subject by rememberSaveable { mutableStateOf("") }
    var className by rememberSaveable { mutableStateOf("") }
    var section by rememberSaveable { mutableStateOf("A") }
    var year by rememberSaveable { mutableStateOf("2026-2027") }
    var passing by rememberSaveable { mutableStateOf("") }
    val questions = remember { mutableStateListOf(QuestionDraft()) }
    var formError by remember { mutableStateOf<String?>(null) }

    fun submit() {
        val qs = questions.mapIndexed { i, q ->
            ExamQuestion(
                id = "q_${i + 1}", questionNumber = "${i + 1}", prompt = q.prompt.trim(), referenceAnswer = q.reference.trim(),
                keyConcepts = q.concepts.split(',').map { it.trim() }.filter { it.isNotEmpty() }, markingScheme = q.scheme.trim(),
                maxMarks = q.maxMarks.toDoubleOrNull() ?: 0.0, partialCreditAllowed = q.partial,
            )
        }
        formError = when {
            name.isBlank() || subject.isBlank() -> "Exam name and subject are required."
            qs.any { it.prompt.isBlank() || it.maxMarks <= 0 } -> "Every question needs a prompt and max marks above 0."
            else -> null
        }
        if (formError != null) return
        vm.create(Exam(examName = name.trim(), subject = subject.trim(), className = className.trim(), section = section.trim(), academicYear = year.trim(),
            passingMarks = passing.toDoubleOrNull() ?: 0.0, questions = qs)) { nav.replace(Route.ExamDetail(it)) }
    }

    Scaffold(
        topBar = { AppTopBar("New examination", onBack = { nav.back() }) { Button(onClick = { submit() }, enabled = !saving, modifier = Modifier.padding(end = 8.dp)) { Text("Create") } } },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                SectionCard(title = "Details") {
                    OutlinedTextField(name, { name = it }, label = { Text("Exam name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(subject, { subject = it }, label = { Text("Subject") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(className, { className = it }, label = { Text("Class") }, modifier = Modifier.weight(1f), singleLine = true)
                        OutlinedTextField(section, { section = it }, label = { Text("Section") }, modifier = Modifier.weight(1f), singleLine = true)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(year, { year = it }, label = { Text("Academic year") }, modifier = Modifier.weight(1f), singleLine = true)
                        OutlinedTextField(passing, { passing = it }, label = { Text("Pass marks") }, placeholder = { Text("35%") }, modifier = Modifier.weight(1f), singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    }
                }
            }
            itemsIndexed(questions) { i, q ->
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Question ${i + 1}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        if (questions.size > 1) IconButton(onClick = { questions.removeAt(i) }) { Icon(Icons.Default.Delete, "Remove question ${i + 1}") }
                    }
                    OutlinedTextField(q.prompt, { q.prompt = it }, label = { Text("Question") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(q.reference, { q.reference = it }, label = { Text("Reference answer") }, modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp))
                    OutlinedTextField(q.concepts, { q.concepts = it }, label = { Text("Key concepts (comma separated)") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(q.scheme, { q.scheme = it }, label = { Text("Marking scheme") }, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(q.maxMarks, { q.maxMarks = it }, label = { Text("Max marks") }, modifier = Modifier.width(140.dp), singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                        Spacer(Modifier.width(12.dp))
                        Checkbox(q.partial, { q.partial = it }); Text("Partial credit")
                    }
                }
            }
            item {
                OutlinedButton(onClick = { questions.add(QuestionDraft()) }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Add, null); Text("Add question") }
                formError?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExamDetailScreen(nav: Nav, examId: String, vm: ExamViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val session by vm.session.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val isTeacher = session?.user?.isTeacher == true
    val exam = state.exams.firstOrNull { it.id == examId }
    val sheets = state.answerSheets.filter { it.examId == examId }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); vm.clearMessage() } }

    Scaffold(topBar = { AppTopBar(exam?.examName ?: "Exam", onBack = { nav.back() }, subtitle = exam?.let { "${it.subject} · ${it.className} ${it.section}" }) }, snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        if (exam == null) { if (refreshing) LoadingState(modifier = Modifier.padding(padding)) else ErrorState("Exam not found.", { vm.refresh() }, Modifier.padding(padding)); return@Scaffold }
        PullToRefreshBox(refreshing, { vm.refresh() }, Modifier.padding(padding).fillMaxSize()) {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { RoleNotice(isTeacher) }
                item {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isTeacher) {
                            AssistChip({ nav.go(Route.Camera("EXAM", examId)) }, { Text("Scan answer sheet") }, leadingIcon = { Icon(Icons.Default.CameraAlt, null) })
                            AssistChip({ nav.go(Route.Import("EXAM", examId)) }, { Text("Upload sheets") }, leadingIcon = { Icon(Icons.Default.FileUpload, null) })
                        }
                        AssistChip({ nav.go(Route.MarksVerification(examId)) }, { Text("Marks verification") }, leadingIcon = { Icon(Icons.Default.FactCheck, null) })
                        AssistChip({ vm.downloadMarksheet(exam, approvedOnly = true) }, { Text("Marksheet (approved)") }, leadingIcon = { Icon(Icons.Default.FileDownload, null) })
                        AssistChip({ vm.downloadMarksheet(exam, approvedOnly = false) }, { Text("Marksheet (all, provisional marked)") }, leadingIcon = { Icon(Icons.Default.FileDownload, null) })
                    }
                }
                item {
                    SectionCard(title = "Rubric · ${formatMarks(exam.totalMaxMarks)} marks · pass ${formatMarks(exam.passingMarks)}") {
                        exam.questions.forEach { q -> Text("Q${q.questionNumber} (${formatMarks(q.maxMarks)}): ${q.prompt}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp)) }
                    }
                }
                item { Text("Answer sheets (${sheets.size})", style = MaterialTheme.typography.titleMedium) }
                if (sheets.isEmpty()) item { EmptyState("No answer sheets", "Scan or upload sheets to get provisional AI marks for teacher review.") }
                items(sheets, key = { it.id }) { s -> SheetRow(s) { nav.go(Route.SheetReview(s.id)) } }
            }
        }
    }
}

@Composable
private fun SheetRow(s: AnswerSheet, onClick: () -> Unit) {
    Card(onClick = onClick) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${s.studentName} · Roll ${s.rollNumber}", style = MaterialTheme.typography.titleSmall)
                Text("${formatMarks(s.finalTotal ?: s.provisionalTotal)}/${formatMarks(s.maxTotal)} · ${s.percentage}% · ${s.grade}", style = MaterialTheme.typography.bodySmall)
                if (s.needsIdVerification) Text("Student identity needs verification", style = MaterialTheme.typography.bodySmall, color = WarningAmber)
            }
            StatusPill(if (s.isApproved) "APPROVED" else "PROVISIONAL", stageColor(s.approvalStatus))
        }
    }
}

@Composable
fun SheetReviewScreen(nav: Nav, sheetId: String, vm: ExamViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val session by vm.session.collectAsStateWithLifecycle()
    val saving by vm.saving.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val isTeacher = session?.user?.isTeacher == true
    val sheet = state.answerSheets.firstOrNull { it.id == sheetId }
    val snackbar = remember { SnackbarHostState() }
    var confirmApprove by remember { mutableStateOf(false) }
    var reopenDialog by remember { mutableStateOf(false) }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); vm.clearMessage() } }

    Scaffold(
        topBar = { AppTopBar("Answer-sheet review", onBack = { nav.back() }, subtitle = sheet?.let { "${it.studentName} · ${it.subject}" }) },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (sheet != null && isTeacher) Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (sheet.isApproved) OutlinedButton(onClick = { reopenDialog = true }, enabled = !saving, modifier = Modifier.weight(1f)) { Text("Re-open for changes") }
                else Button(onClick = { confirmApprove = true }, enabled = !saving && !sheet.needsIdVerification, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Verified, null); Spacer(Modifier.width(8.dp)); Text(if (sheet.needsIdVerification) "Verify student first" else "Approve final marks")
                }
            }
        },
    ) { padding ->
        if (sheet == null) { if (refreshing) LoadingState(modifier = Modifier.padding(padding)) else ErrorState("Answer sheet not found.", { vm.refresh() }, Modifier.padding(padding)); return@Scaffold }
        val editable = isTeacher && !sheet.isApproved
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { RoleNotice(isTeacher) }
            item {
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${formatMarks(sheet.finalTotal ?: sheet.evaluations.sumOf { it.effectiveMarks })} / ${formatMarks(sheet.maxTotal)}", style = MaterialTheme.typography.headlineSmall)
                            Text("${sheet.percentage}% · Grade ${sheet.grade} · ${sheet.passStatus.replace('_', ' ')}", style = MaterialTheme.typography.bodySmall)
                        }
                        StatusPill(if (sheet.isApproved) "FINAL" else "PROVISIONAL", stageColor(sheet.approvalStatus))
                    }
                    if (sheet.isApproved) Text("Approved by ${sheet.approvedBy} on ${sheet.approvedAt?.let(::prettyDate)}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                    else Text("AI-suggested marks are provisional. They become final only after an authorized teacher approves them.", style = MaterialTheme.typography.bodySmall, color = WarningAmber, modifier = Modifier.padding(top = 6.dp))
                }
            }
            item { IdentityCard(sheet, editable) { n, r, a -> vm.verifyIdentity(sheet.id, n, r, a) } }
            sheet.pageImages.firstOrNull()?.let { img ->
                item {
                    SectionCard(title = "Scanned sheet") {
                        AsyncImage(BaseUrlInterceptor.serverUrl(img), "Answer sheet image", Modifier.fillMaxWidth().heightIn(max = 420.dp), contentScale = ContentScale.Fit)
                    }
                }
            }
            items(sheet.evaluations, key = { it.questionId }) { ev -> QuestionCard(sheet.id, ev, editable, saving, vm) }
            item {
                SectionCard(title = "Audit trail") {
                    sheet.auditTrail.forEach { a ->
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text("${a.action.replace('_', ' ')}${a.questionNumber?.let { " · Q$it" } ?: ""}", style = MaterialTheme.typography.labelLarge)
                            Text("${a.actor} · ${prettyDate(a.timestamp)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            val change = listOfNotNull(a.previousValue?.let { "from $it" }, a.newValue?.let { "to $it" }).joinToString(" ")
                            if (change.isNotBlank()) Text(change, style = MaterialTheme.typography.bodySmall)
                            a.note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            }
        }
    }
    if (confirmApprove && sheet != null) {
        AlertDialog(
            onDismissRequest = { confirmApprove = false },
            title = { Text("Approve final marks?") },
            text = { Text("You are confirming ${formatMarks(sheet.evaluations.sumOf { it.effectiveMarks })}/${formatMarks(sheet.maxTotal)} for ${sheet.studentName}. Your name is recorded in the audit trail and the result is locked.") },
            confirmButton = { TextButton(onClick = { confirmApprove = false; vm.approve(sheet.id) }) { Text("Approve") } },
            dismissButton = { TextButton(onClick = { confirmApprove = false }) { Text("Cancel") } },
        )
    }
    if (reopenDialog && sheet != null) {
        var reason by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { reopenDialog = false },
            title = { Text("Re-open result") },
            text = { OutlinedTextField(reason, { reason = it }, label = { Text("Reason (recorded in audit trail)") }) },
            confirmButton = { TextButton(onClick = { reopenDialog = false; vm.reopen(sheet.id, reason) }, enabled = reason.isNotBlank()) { Text("Re-open") } },
            dismissButton = { TextButton(onClick = { reopenDialog = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun IdentityCard(sheet: AnswerSheet, editable: Boolean, onVerify: (String, String, String) -> Unit) {
    var name by remember(sheet.studentName) { mutableStateOf(sheet.studentName) }
    var roll by remember(sheet.rollNumber) { mutableStateOf(sheet.rollNumber) }
    var adm by remember(sheet.admissionNumber) { mutableStateOf(sheet.admissionNumber) }
    SectionCard(title = "Student identification") {
        Text("Recognition confidence ${(sheet.identificationConfidence * 100).toInt()}%", style = MaterialTheme.typography.bodySmall,
            color = if (sheet.needsIdVerification) WarningAmber else SuccessGreen)
        if (editable && sheet.needsIdVerification) {
            OutlinedTextField(name, { name = it }, label = { Text("Student name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(roll, { roll = it }, label = { Text("Roll no.") }, modifier = Modifier.weight(1f), singleLine = true)
                OutlinedTextField(adm, { adm = it }, label = { Text("Admission no.") }, modifier = Modifier.weight(1f), singleLine = true)
            }
            Button(onClick = { onVerify(name, roll, adm) }, enabled = name.isNotBlank() && roll.isNotBlank() && roll != "N/A", modifier = Modifier.padding(top = 8.dp)) { Text("Confirm identity") }
        } else {
            Text("${sheet.studentName} · Roll ${sheet.rollNumber} · Adm ${sheet.admissionNumber}", style = MaterialTheme.typography.bodyLarge)
            Text("${sheet.className} ${sheet.section} · ${sheet.subject}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun QuestionCard(sheetId: String, ev: QuestionEvaluation, editable: Boolean, saving: Boolean, vm: ExamViewModel) {
    var marks by remember(ev.teacherMarks, ev.aiSuggestedMarks) { mutableStateOf(formatMarks(ev.effectiveMarks)) }
    var comment by remember(ev.teacherComment) { mutableStateOf(ev.teacherComment) }
    var answer by remember(ev.extractedAnswer) { mutableStateOf(ev.extractedAnswer) }
    val parsed = marks.toDoubleOrNull()
    val invalid = parsed == null || parsed < 0 || parsed > ev.maxMarks
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Question ${ev.questionNumber}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            StatusPill(ev.status.replace('_', ' '), stageColor(ev.status))
        }
        Text("AI suggests ${formatMarks(ev.aiSuggestedMarks)} / ${formatMarks(ev.maxMarks)} · concept coverage ${ev.conceptCoveragePercent.toInt()}% · handwriting confidence ${(ev.recognitionConfidence * 100).toInt()}%",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
        if (ev.crossedOutDetected) Text("Crossed-out text detected", color = WarningAmber, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.width(4.dp))
        Text("Recognized answer", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
        if (editable) OutlinedTextField(answer, { answer = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp))
        else Text(answer.ifBlank { "—" }, style = MaterialTheme.typography.bodyMedium)
        Text("AI evaluation", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
        Text(ev.aiExplanation, style = MaterialTheme.typography.bodyMedium)
        if (ev.missingContent.isNotEmpty()) Text("Missing: " + ev.missingContent.joinToString("; "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp))
        if (ev.incorrectContent.isNotEmpty()) Text("Incorrect: " + ev.incorrectContent.joinToString("; "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        if (ev.mathematicalAccuracy.isNotBlank()) Text("Math: ${ev.mathematicalAccuracy} · steps ${if (ev.logicalStepsValid) "valid" else "need review"}", style = MaterialTheme.typography.bodySmall)
        if (editable) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                OutlinedTextField(marks, { marks = it }, label = { Text("Teacher marks") }, isError = invalid, singleLine = true, modifier = Modifier.width(150.dp),
                    supportingText = { Text("0 – ${formatMarks(ev.maxMarks)}") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Spacer(Modifier.width(8.dp))
                OutlinedTextField(comment, { comment = it }, label = { Text("Comment") }, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.saveQuestion(sheetId, ev, null, comment, answer) }, enabled = !saving) { Text("Accept AI marks") }
                Button(onClick = { vm.saveQuestion(sheetId, ev, parsed, comment, answer) }, enabled = !saving && !invalid) { Text("Save marks") }
            }
        } else if (ev.teacherMarks != null) {
            Text("Teacher marks: ${formatMarks(ev.teacherMarks)}${if (ev.teacherComment.isNotBlank()) " — ${ev.teacherComment}" else ""}", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
fun MarksVerificationScreen(nav: Nav, examId: String, vm: ExamViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val exam = state.exams.firstOrNull { it.id == examId }
    val sheets = state.answerSheets.filter { it.examId == examId }.sortedBy { it.rollNumber }
    Scaffold(topBar = { AppTopBar("Marks verification", onBack = { nav.back() }, subtitle = exam?.examName) }) { padding ->
        if (exam == null) { LoadingState(modifier = Modifier.padding(padding)); return@Scaffold }
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                SectionCard {
                    val approved = sheets.count { it.isApproved }
                    Text("$approved of ${sheets.size} results approved", style = MaterialTheme.typography.titleMedium)
                    Text("${sheets.count { it.needsIdVerification }} need identity verification · ${sheets.count { !it.isApproved && it.evaluations.any { e -> e.status == "PENDING_REVIEW" } }} have unreviewed questions",
                        style = MaterialTheme.typography.bodySmall)
                    if (sheets.isNotEmpty()) {
                        val avg = sheets.map { it.percentage }.average()
                        Text("Class average ${"%.1f".format(avg)}% · pass rate ${sheets.count { it.passStatus == "PASS" }}/${sheets.count { it.isApproved }} approved", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                Column(Modifier.horizontalScroll(rememberScrollState())) {
                    val header = listOf("Roll", "Student") + exam.questions.map { "Q${it.questionNumber}/${formatMarks(it.maxMarks)}" } + listOf("Total", "Status")
                    Row { header.forEachIndexed { i, h -> Text(h, Modifier.width(if (i == 1) 160.dp else 76.dp).padding(6.dp), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium) } }
                    sheets.forEach { s ->
                        Card(onClick = { nav.go(Route.SheetReview(s.id)) }, modifier = Modifier.padding(vertical = 2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(s.rollNumber, Modifier.width(76.dp).padding(6.dp))
                                Text(s.studentName, Modifier.width(160.dp).padding(6.dp), maxLines = 1)
                                exam.questions.forEach { q ->
                                    val ev = s.evaluations.firstOrNull { it.questionId == q.id }
                                    val overridden = ev?.status == "OVERRIDDEN"
                                    Text(ev?.let { formatMarks(it.effectiveMarks) } ?: "—", Modifier.width(76.dp).padding(6.dp), color = if (overridden) WarningAmber else MaterialTheme.colorScheme.onSurface)
                                }
                                Text(formatMarks(s.finalTotal ?: s.evaluations.sumOf { it.effectiveMarks }), Modifier.width(76.dp).padding(6.dp), fontWeight = FontWeight.SemiBold)
                                Text(if (s.isApproved) "Final" else "Prov.", Modifier.width(76.dp).padding(6.dp), color = stageColor(s.approvalStatus))
                            }
                        }
                    }
                }
            }
            if (sheets.isEmpty()) item { EmptyState("No answer sheets", "Results will appear here once sheets are evaluated.") }
        }
    }
}
