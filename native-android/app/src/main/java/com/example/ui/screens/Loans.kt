package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.ActiveCustody
import com.example.data.AppDatabase
import com.example.data.CustodyEvent
import com.example.data.CustodyLoan
import com.example.data.CustodyLoanExtension
import com.example.data.LicenseRules
import com.example.data.LoanRepository
import com.example.data.LoanResult
import com.example.data.LoanRules
import com.example.data.LoanStanding
import com.example.ui.AssetViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal val LocalLoanRepository = staticCompositionLocalOf<LoanRepository?> { null }

/** One device currently out on signed custody, with its optional return-by date. */
private data class OutRow(val active: ActiveCustody, val assign: CustodyEvent?, val loan: CustodyLoan?)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoansScreen(viewModel: AssetViewModel, onBack: () -> Unit) {
    val inventory by viewModel.inventoryState.collectAsStateWithLifecycle()
    val scope = inventory.scope
    val generation = inventory.generation
    val context = LocalContext.current
    val injected = LocalLoanRepository.current
    val repository = remember(injected, context) { injected ?: LoanRepository(AppDatabase.getDatabase(context)) }
    val todayProvider = LocalLicenseToday.current
    val today = remember(todayProvider) { todayProvider?.invoke() ?: LicenseRules.today() }
    val loansFlow = remember(repository, scope) { repository.loans(scope) }
    val activeFlow = remember(repository, scope) { repository.assignments(scope) }
    val eventsFlow = remember(repository, scope) { repository.custodyEvents(scope) }
    val loans by loansFlow.collectAsStateWithLifecycle(initialValue = null)
    val active by activeFlow.collectAsStateWithLifecycle(initialValue = null)
    val events by eventsFlow.collectAsStateWithLifecycle(initialValue = null)
    val coroutine = rememberCoroutineScope()

    var returnedTab by remember(scope, generation) { mutableStateOf(false) }
    var query by remember(scope, generation) { mutableStateOf("") }
    var editing by remember(scope, generation) { mutableStateOf<OutRow?>(null) }
    var due by remember(scope, generation) { mutableStateOf("") }
    var reason by remember(scope, generation) { mutableStateOf("") }
    var notice by remember(scope, generation) { mutableStateOf<String?>(null) }
    var error by remember(scope, generation) { mutableStateOf<String?>(null) }
    var busy by remember(scope, generation) { mutableStateOf(false) }

    fun current(): Boolean = viewModel.inventoryState.value.let { it.scope == scope && it.generation == generation }

    val msgDate = stringResource(R.string.loans_error_date)
    val msgNotOut = stringResource(R.string.loans_error_not_out)
    val msgExtensions = stringResource(R.string.loans_error_extensions)
    val msgSame = stringResource(R.string.loans_error_same)
    val msgStale = stringResource(R.string.loans_error_stale)
    val msgWorkspace = stringResource(R.string.loans_error_workspace)
    val msgStorage = stringResource(R.string.loans_error_storage)
    val savedNotice = stringResource(R.string.loans_saved)
    val removedNotice = stringResource(R.string.loans_removed)

    fun message(result: LoanResult): String = when (result) {
        is LoanResult.Saved, LoanResult.Removed -> ""
        LoanResult.InvalidDate -> msgDate
        LoanResult.NotOnLoan -> msgNotOut
        LoanResult.TooManyExtensions -> msgExtensions
        LoanResult.NothingChanged -> msgSame
        LoanResult.Stale -> msgStale
        LoanResult.WorkspaceChanged -> msgWorkspace
    }

    fun run(done: String, block: suspend () -> LoanResult) {
        if (busy || !current()) return
        busy = true
        error = null
        coroutine.launch {
            try {
                val result = block()
                if (!current()) return@launch
                if (result is LoanResult.Saved || result == LoanResult.Removed) {
                    notice = done; editing = null
                } else error = message(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (current()) error = msgStorage
            } finally {
                busy = false
            }
        }
    }

    val loanByAssignment = loans.orEmpty().filter { it.workspaceId == scope.id }.associateBy { it.assignmentEventId }
    val eventList = events.orEmpty().filter { it.workspaceId == scope.id }
    val assignById = eventList.filter { it.kind == CustodyEvent.ASSIGN }.associateBy { it.id }
    val returnByAssignment = eventList.filter { it.kind == CustodyEvent.RETURN && it.assignmentEventId != null }
        .associateBy { it.assignmentEventId!! }
    val activeIds = active.orEmpty().map { it.assignmentEventId }.toSet()
    val outRows = active.orEmpty().filter { it.workspaceId == scope.id }.map {
        OutRow(it, assignById[it.assignmentEventId], loanByAssignment[it.assignmentEventId])
    }
    val returned = loanByAssignment.values.filter { it.assignmentEventId !in activeIds }
    val overdue = outRows.count { it.loan != null && LoanRules.standing(it.loan, today) == LoanStanding.OVERDUE }
    val dueSoon = outRows.count { it.loan != null && LoanRules.standing(it.loan, today) == LoanStanding.DUE_SOON }
    val term = query.trim().lowercase()
    fun matches(vararg parts: String?) = term.isEmpty() || parts.filterNotNull().joinToString(" ").lowercase().contains(term)
    val loading = loans == null || active == null || events == null

    fun openEditor(row: OutRow) {
        editing = row; due = row.loan?.dueDate.orEmpty(); error = null; notice = null
    }
    fun bump(days: Int) {
        val base = LoanRules.dueDate(due, today) ?: editing?.loan?.dueDate?.takeIf { it >= today } ?: today
        LoanRules.addDays(base, days)?.let { due = it; error = null }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(if (editing != null) R.string.loans_editor_title else R.string.loans_title),
                        fontWeight = FontWeight.Bold)
                },
                navigationIcon = {
                    IconButton(onClick = { if (editing != null) { editing = null; error = null } else onBack() },
                        enabled = !busy, modifier = Modifier.testTag("loans_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.loans_back))
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).testTag("loans_screen"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            notice?.let { text -> item { Text(text, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("loans_notice")) } }
            val row = editing
            if (row != null) {
                item {
                    Column(Modifier.fillMaxWidth().testTag("loan_editor"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(listOfNotNull(row.assign?.assetTag, row.assign?.personName).joinToString(" · "),
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(due, { if (it.length <= 10) { due = it; error = null } }, singleLine = true,
                            label = { Text(stringResource(R.string.loans_due_field)) },
                            modifier = Modifier.fillMaxWidth().testTag("loan_due"))
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AssistChip(onClick = { bump(7) }, label = { Text(stringResource(R.string.loans_plus_7)) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("loan_plus_7"))
                            AssistChip(onClick = { bump(14) }, label = { Text(stringResource(R.string.loans_plus_14)) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("loan_plus_14"))
                            AssistChip(onClick = { bump(30) }, label = { Text(stringResource(R.string.loans_plus_30)) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("loan_plus_30"))
                        }
                        val extending = row.loan != null && due.isNotBlank() && due > row.loan.dueDate
                        if (extending) OutlinedTextField(reason, { reason = it.take(CustodyLoanExtension.MAX_REASON_LENGTH) },
                            singleLine = true, label = { Text(stringResource(R.string.loans_extension_reason)) },
                            modifier = Modifier.fillMaxWidth().testTag("loan_reason"))
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("loan_error")) }
                        Button(
                            onClick = {
                                run(savedNotice) {
                                    repository.setDueDate(scope, row.active.assignmentEventId, row.loan?.revision, due,
                                        reason = if (extending) reason else null, isCurrent = ::current)
                                }
                            },
                            enabled = !busy && due.isNotBlank() && (!extending || reason.isNotBlank()),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("loan_save")
                        ) { Text(stringResource(R.string.loans_save)) }
                        TextButton(onClick = { editing = null; error = null }, enabled = !busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.loans_cancel))
                        }
                    }
                }
                return@LazyColumn
            }
            item {
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.loans_overdue_count, overdue), fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("loans_overdue"))
                        Text(stringResource(R.string.loans_due_soon_count, dueSoon), modifier = Modifier.testTag("loans_due_soon"))
                    }
                }
            }
            item {
                Text(stringResource(R.string.loans_hint) + " " + stringResource(R.string.loans_local_notice),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !returnedTab, onClick = { returnedTab = false; notice = null },
                        label = { Text(stringResource(R.string.loans_tab_out, outRows.size)) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("loans_tab_out"))
                    FilterChip(selected = returnedTab, onClick = { returnedTab = true; notice = null },
                        label = { Text(stringResource(R.string.loans_tab_returned)) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("loans_tab_returned"))
                }
            }
            item {
                OutlinedTextField(query, { query = it.take(120) }, singleLine = true,
                    label = { Text(stringResource(R.string.loans_search)) },
                    modifier = Modifier.fillMaxWidth().testTag("loans_search"))
            }
            error?.let { text -> item { Text(text, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("loans_error")) } }
            if (loading) {
                item { Text(stringResource(R.string.repairs_loading)) }
            } else if (!returnedTab) {
                // Overdue first, then by return date; devices without a date last.
                val visible = outRows.filter { matches(it.assign?.assetTag, it.assign?.serialNumber, it.assign?.personName) }
                    .sortedWith(compareBy({ it.loan == null }, { it.loan?.dueDate ?: "" }, { it.assign?.assetTag ?: "" }))
                if (visible.isEmpty()) item {
                    Text(stringResource(if (term.isEmpty()) R.string.loans_empty_out else R.string.loans_no_matches),
                        modifier = Modifier.testTag("loans_empty"))
                } else items(visible, key = { it.active.assignmentEventId }) { out ->
                    OutLoanCard(out, today, busy, onEdit = { openEditor(out) }, onRemove = {
                        out.loan?.let { loan ->
                            run(removedNotice) { repository.clearDueDate(scope, loan.assignmentEventId, loan.revision, ::current) }
                        }
                    })
                }
            } else {
                val visible = returned.filter { matches(it.assetTag, it.personName) }
                    .sortedByDescending { returnByAssignment[it.assignmentEventId]?.createdAt ?: it.updatedAt }
                if (visible.isEmpty()) item {
                    Text(stringResource(if (term.isEmpty()) R.string.loans_empty_returned else R.string.loans_no_matches),
                        modifier = Modifier.testTag("loans_empty"))
                } else items(visible, key = { it.assignmentEventId }) { loan ->
                    ReturnedLoanCard(loan, returnByAssignment[loan.assignmentEventId])
                }
            }
        }
    }
}

@Composable
private fun OutLoanCard(row: OutRow, today: String, busy: Boolean, onEdit: () -> Unit, onRemove: () -> Unit) {
    val id = row.active.assignmentEventId
    val loan = row.loan
    Card(
        Modifier.fillMaxWidth().testTag("loan_out_$id"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(row.assign?.assetTag ?: row.active.assetId, fontWeight = FontWeight.Bold)
            row.assign?.personName?.let { Text(it) }
            if (loan == null) {
                Text(stringResource(R.string.loans_no_date), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("loan_status_$id"))
            } else {
                val days = LicenseRules.daysUntil(loan.dueDate, today) ?: 0L
                val standing = LoanRules.standing(loan, today)
                val status = when {
                    days < 0 -> stringResource(R.string.loans_overdue_by, (-days).toInt())
                    days == 0L -> stringResource(R.string.loans_due_today)
                    else -> stringResource(R.string.loans_days_left, days.toInt())
                }
                Text(stringResource(R.string.loans_return_by, loan.dueDate) + " · " + status,
                    color = when (standing) {
                        LoanStanding.OVERDUE -> MaterialTheme.colorScheme.error
                        LoanStanding.DUE_SOON -> MaterialTheme.colorScheme.tertiary
                        LoanStanding.ON_TIME -> MaterialTheme.colorScheme.primary
                    },
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("loan_status_$id"))
                if (loan.extensions > 0) {
                    Text(stringResource(R.string.loans_extended, loan.extensions), style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("loan_extensions_$id"))
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onEdit, enabled = !busy,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("loan_edit_$id")) {
                    Text(stringResource(if (loan == null) R.string.loans_set_date else R.string.loans_change_date))
                }
                if (loan != null) {
                    TextButton(onClick = onRemove, enabled = !busy,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("loan_remove_$id")) {
                        Text(stringResource(R.string.loans_remove_date))
                    }
                }
            }
        }
    }
}

@Composable
private fun ReturnedLoanCard(loan: CustodyLoan, returnEvent: CustodyEvent?) {
    Card(
        Modifier.fillMaxWidth().testTag("loan_returned_${loan.assignmentEventId}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(loan.assetTag, fontWeight = FontWeight.Bold)
            Text(loan.personName)
            Text(stringResource(R.string.loans_was_due, loan.dueDate), style = MaterialTheme.typography.bodySmall)
            val text = if (returnEvent == null) stringResource(R.string.loans_returned_unknown) else {
                val day = LicenseRules.today(returnEvent.createdAt)
                val late = LoanRules.daysLate(loan, day)
                if (late == 0L) stringResource(R.string.loans_returned_on_time, day)
                else stringResource(R.string.loans_returned_late, late.toInt(), day)
            }
            Text(text, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("loan_outcome_${loan.assignmentEventId}"))
        }
    }
}
