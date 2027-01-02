package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.AppDatabase
import com.example.data.AssetAvailability
import com.example.data.AssetCustodyHistoryEvent
import com.example.data.AssetEntity
import com.example.data.RepairEvent
import com.example.data.RepairInput
import com.example.data.RepairRepository
import com.example.data.RepairResult
import com.example.data.RepairRules
import com.example.data.RepairStatus
import com.example.data.RepairTicket
import com.example.data.WorkspaceScope
import com.example.ui.AssetViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

internal val LocalRepairRepository = staticCompositionLocalOf<RepairRepository?> { null }

@Composable
private fun rememberRepairRepository(): RepairRepository {
    val injected = LocalRepairRepository.current
    val context = LocalContext.current
    return remember(injected, context) { injected ?: RepairRepository(AppDatabase.getDatabase(context)) }
}

private fun formatDate(time: Long): String = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(time))

internal fun repairStatusLabel(status: RepairStatus): Int = when (status) {
    RepairStatus.OPEN -> R.string.repairs_status_open
    RepairStatus.IN_PROGRESS -> R.string.repairs_status_in_progress
    RepairStatus.RESOLVED -> R.string.repairs_status_resolved
}

internal fun repairMessage(result: RepairResult): Int = when (result) {
    is RepairResult.Saved -> R.string.repairs_saved
    RepairResult.IssueRequired -> R.string.repairs_error_issue
    RepairResult.TechnicianRequired -> R.string.repairs_error_technician
    RepairResult.NoteRequired -> R.string.repairs_error_note
    RepairResult.InvalidCost -> R.string.repairs_error_cost
    RepairResult.InvalidStatus -> R.string.repairs_error_status
    RepairResult.TooLong -> R.string.repairs_error_long
    RepairResult.NothingChanged -> R.string.repairs_error_unchanged
    RepairResult.AssetNotEligible -> R.string.repairs_error_eligible
    RepairResult.AlreadyOpen -> R.string.repairs_error_open
    RepairResult.HistoryFull -> R.string.repairs_error_full
    RepairResult.NotFound, RepairResult.Stale -> R.string.repairs_error_stale
    RepairResult.WorkspaceChanged -> R.string.repairs_error_workspace
}

private fun looksEligible(asset: AssetEntity) = !asset.isArchived && (
    asset.availability == AssetAvailability.AVAILABLE.storageKey ||
        asset.availability == AssetAvailability.MAINTENANCE.storageKey
    )

/** Form target: a new ticket, past completed work, or an update to an active ticket. */
private sealed interface RepairFormMode {
    data object New : RepairFormMode
    data object Completed : RepairFormMode
    data class Update(val ticket: RepairTicket) : RepairFormMode
}

/** "Repairs (n)" entry on Asset Details; opens the device's repair history and actions. */
@Composable
internal fun AssetRepairsButton(viewModel: AssetViewModel, asset: AssetEntity) {
    val state by viewModel.inventoryState.collectAsStateWithLifecycle()
    val opened = remember(asset.workspaceId, asset.id) { viewModel.inventoryState.value }
    fun isCurrent(): Boolean = viewModel.inventoryState.value.let {
        it.scope == opened.scope && it.generation == opened.generation && asset.workspaceId == it.scope.id
    }
    if (state.scope != opened.scope || state.generation != opened.generation || !isCurrent()) return

    val repository = rememberRepairRepository()
    val ticketFlow = remember(repository, opened.scope, asset.id) { repository.ticketsForAsset(opened.scope, asset.id) }
    val tickets by ticketFlow.collectAsStateWithLifecycle(initialValue = null)
    var show by remember(opened.scope, opened.generation, asset.id) { mutableStateOf(false) }

    OutlinedButton(
        onClick = { if (isCurrent()) show = true },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("asset_repairs_button")
    ) {
        Text(stringResource(R.string.repairs_button, tickets?.size ?: 0))
    }
    if (show) {
        Dialog(
            onDismissRequest = { show = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Card(
                Modifier.fillMaxSize().padding(12.dp).testTag("asset_repairs_dialog"),
                shape = RoundedCornerShape(16.dp)
            ) {
                key(repository, opened.scope, opened.generation, asset.id) {
                    RepairsPanel(
                        repository = repository,
                        scope = opened.scope,
                        asset = asset,
                        tickets = tickets,
                        isCurrent = ::isCurrent,
                        onClose = { show = false }
                    )
                }
            }
        }
    }
}

@Composable
private fun RepairsPanel(
    repository: RepairRepository,
    scope: WorkspaceScope,
    asset: AssetEntity,
    tickets: List<RepairTicket>?,
    isCurrent: () -> Boolean,
    onClose: () -> Unit
) {
    var form by remember(asset.id) { mutableStateOf<RepairFormMode?>(null) }
    var notice by remember(asset.id) { mutableStateOf<Int?>(null) }
    val current = form
    if (current != null) {
        RepairForm(
            repository = repository,
            asset = asset,
            mode = current,
            isCurrent = isCurrent,
            onDone = { saved ->
                form = null
                notice = if (saved) R.string.repairs_saved else null
            }
        )
        return
    }
    val eligible = looksEligible(asset)
    val active = tickets?.firstOrNull { it.isActive }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.repairs_title), style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold)
                Text(asset.assetTag, style = MaterialTheme.typography.bodyMedium)
            }
            TextButton(onClick = onClose, modifier = Modifier.testTag("asset_repairs_close")) {
                Text(stringResource(R.string.repairs_close))
            }
        }
        Text(stringResource(R.string.repairs_local_notice), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        notice?.let {
            Text(stringResource(it), color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("repairs_notice"))
        }
        if (active == null && eligible) {
            Button(onClick = { if (isCurrent()) form = RepairFormMode.New },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("repairs_new_ticket")) {
                Text(stringResource(R.string.repairs_new_ticket))
            }
        }
        if (!eligible) {
            Text(stringResource(R.string.repairs_not_eligible), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("repairs_not_eligible"))
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Keep the read-only context scrollable with the tickets, not above the fixed actions.
            if (!asset.isArchived && asset.availability == AssetAvailability.MAINTENANCE.storageKey &&
                asset.workspaceId == scope.id && isCurrent()) {
                item { LastReturnDamageCard(repository, scope, asset.id, isCurrent) }
            }
            when {
                tickets == null -> item { Text(stringResource(R.string.repairs_loading)) }
                tickets.isEmpty() -> item {
                    Text(stringResource(R.string.repairs_empty), modifier = Modifier.testTag("repairs_empty"))
                }
                else -> items(tickets, key = { it.id }) { ticket ->
                    RepairTicketCard(
                        repository = repository,
                        scope = scope,
                        ticket = ticket,
                        canUpdate = ticket.isActive && eligible,
                        isCurrent = isCurrent,
                        onUpdate = { if (isCurrent()) form = RepairFormMode.Update(ticket) }
                    )
                }
            }
        }
        OutlinedButton(onClick = { if (isCurrent()) form = RepairFormMode.Completed },
            enabled = !asset.isArchived,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("repairs_log_completed")) {
            Text(stringResource(R.string.repairs_log_completed))
        }
    }
}

@Composable
private fun LastReturnDamageCard(
    repository: RepairRepository,
    scope: WorkspaceScope,
    assetId: String,
    isCurrent: () -> Boolean
) {
    key(repository, scope, assetId) {
        val flow = remember {
            repository.lastReturnDamage(scope, assetId)
                .map { Result.success(it) }.catch { emit(Result.failure(it)) }
        }
        val snapshot by flow.collectAsStateWithLifecycle(initialValue = null)
        if (isCurrent()) {
            val damage: AssetCustodyHistoryEvent? = snapshot?.getOrNull()
            if (snapshot == null || snapshot?.isFailure == true) {
                Text(
                    stringResource(if (snapshot == null) R.string.detail_history_loading else R.string.detail_history_error),
                    modifier = Modifier.fillMaxWidth().testTag("repairs_return_damage_message"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (damage != null && damage.workspaceId == scope.id && damage.assetId == assetId) {
                val locale = LocalConfiguration.current.locales[0]
                val recorded = remember(damage.createdAt, locale) {
                    if (damage.createdAt > 0L) DateFormat.getDateTimeInstance(
                        DateFormat.MEDIUM, DateFormat.SHORT, locale
                    ).format(Date(damage.createdAt)) else null
                }
                Card(
                    modifier = Modifier.fillMaxWidth().testTag("repairs_return_damage"),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.repairs_return_damage_title),
                            modifier = Modifier.fillMaxWidth().semantics { heading() },
                            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(recorded ?: stringResource(R.string.detail_history_unknown_date),
                            modifier = Modifier.fillMaxWidth().testTag("repairs_return_damage_date"),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(damage.notes, modifier = Modifier.fillMaxWidth().testTag("repairs_return_damage_notes"),
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun RepairTicketCard(
    repository: RepairRepository,
    scope: com.example.data.WorkspaceScope,
    ticket: RepairTicket,
    canUpdate: Boolean,
    isCurrent: () -> Boolean,
    onUpdate: () -> Unit
) {
    var expanded by remember(ticket.id) { mutableStateOf(false) }
    var activity by remember(ticket.id, ticket.revision) { mutableStateOf<List<RepairEvent>?>(null) }
    var failed by remember(ticket.id, ticket.revision) { mutableStateOf(false) }
    Card(
        Modifier.fillMaxWidth().testTag("repair_ticket_${ticket.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(repairStatusLabel(ticket.repairStatus)), color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).testTag("repair_status_${ticket.id}"))
                Text(formatDate(ticket.createdAt), style = MaterialTheme.typography.bodySmall)
            }
            Text(ticket.issue, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                ticket.technician.ifBlank { stringResource(R.string.repairs_unassigned) } + " · " +
                    RepairRules.formatCost(ticket.costMilli)
            )
            if (ticket.loggedComplete) {
                Text(stringResource(R.string.repairs_logged_badge), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ticket.resolvedAt?.let {
                Text(stringResource(R.string.repairs_closed_on, formatDate(it)), style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { expanded = !expanded },
                modifier = Modifier.heightIn(min = 48.dp).testTag("repair_activity_toggle_${ticket.id}")) {
                Text(stringResource(if (expanded) R.string.repairs_hide_activity else R.string.repairs_show_activity))
            }
            if (expanded) {
                LaunchedEffect(ticket.id, ticket.revision) {
                    try {
                        val rows = repository.activity(scope, ticket.id, isCurrent)
                        if (isCurrent()) {
                            if (rows == null) failed = true else activity = rows
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        if (isCurrent()) failed = true
                    }
                }
                val rows = activity
                when {
                    failed -> Text(stringResource(R.string.repairs_error_storage), color = MaterialTheme.colorScheme.error)
                    rows == null -> Text(stringResource(R.string.repairs_loading))
                    else -> rows.forEach { event ->
                        HorizontalDivider()
                        Column(Modifier.testTag("repair_event_${event.id}")) {
                            Text(formatDate(event.createdAt) + " · " + stringResource(repairStatusLabel(event.repairStatus)),
                                style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                            Text(event.technician.ifBlank { stringResource(R.string.repairs_unassigned) } + " · " +
                                RepairRules.formatCost(event.costMilli), style = MaterialTheme.typography.bodySmall)
                            if (event.note.isNotBlank()) Text(event.note, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (canUpdate) {
                OutlinedButton(onClick = onUpdate,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("repair_update_${ticket.id}")) {
                    Text(stringResource(R.string.repairs_update_ticket))
                }
            }
        }
    }
}

@Composable
private fun RepairForm(
    repository: RepairRepository,
    asset: AssetEntity,
    mode: RepairFormMode,
    isCurrent: () -> Boolean,
    onDone: (saved: Boolean) -> Unit
) {
    val scope = remember(asset.workspaceId) { com.example.data.WorkspaceScope.fromId(asset.workspaceId) }
    val editing = (mode as? RepairFormMode.Update)?.ticket
    val completed = mode is RepairFormMode.Completed
    var issue by remember(mode) { mutableStateOf("") }
    var technician by remember(mode) { mutableStateOf(editing?.technician.orEmpty()) }
    var cost by remember(mode) {
        mutableStateOf(editing?.let { RepairRules.formatCost(it.costMilli) }.orEmpty())
    }
    var status by remember(mode) {
        mutableStateOf(editing?.repairStatus ?: if (completed) RepairStatus.RESOLVED else RepairStatus.OPEN)
    }
    var note by remember(mode) { mutableStateOf("") }
    var release by remember(mode) { mutableStateOf(false) }
    var busy by remember(mode) { mutableStateOf(false) }
    var error by remember(mode) { mutableStateOf<Int?>(null) }
    val coroutine = rememberCoroutineScope()
    val resolving = status == RepairStatus.RESOLVED
    val choices = when (editing?.repairStatus) {
        RepairStatus.IN_PROGRESS -> listOf(RepairStatus.IN_PROGRESS, RepairStatus.RESOLVED)
        null -> emptyList()
        else -> listOf(RepairStatus.OPEN, RepairStatus.IN_PROGRESS, RepairStatus.RESOLVED)
    }

    fun submit() {
        if (busy || !isCurrent()) return
        busy = true
        error = null
        val input = RepairInput(issue = issue, technician = technician, cost = cost, status = status,
            note = note, releaseToStock = release && resolving)
        coroutine.launch {
            try {
                val result = if (editing != null) {
                    repository.update(scope, editing.id, editing.revision, asset.version, input, isCurrent)
                } else {
                    repository.create(scope, asset.id, asset.version, input, completed, isCurrent)
                }
                if (!isCurrent()) return@launch
                if (result is RepairResult.Saved) onDone(true) else error = repairMessage(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (isCurrent()) error = R.string.repairs_error_storage
            } finally {
                busy = false
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag("repair_form"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            stringResource(
                when {
                    editing != null -> R.string.repairs_update_ticket
                    completed -> R.string.repairs_log_completed
                    else -> R.string.repairs_form_new
                }
            ),
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold
        )
        if (editing != null) {
            Text(editing.issue, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.repairs_status_label), style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                choices.forEach { option ->
                    FilterChip(
                        selected = status == option,
                        onClick = { status = option; if (option != RepairStatus.RESOLVED) release = false },
                        label = { Text(stringResource(repairStatusLabel(option))) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("repair_status_choice_${option.key}")
                    )
                }
            }
        } else {
            OutlinedTextField(
                value = issue, onValueChange = { if (it.length <= RepairRules.ISSUE_MAX) issue = it },
                label = { Text(stringResource(R.string.repairs_issue)) },
                modifier = Modifier.fillMaxWidth().testTag("repair_issue"), minLines = 2
            )
        }
        OutlinedTextField(
            value = technician, onValueChange = { if (it.length <= RepairRules.TECHNICIAN_MAX) technician = it },
            label = {
                Text(stringResource(
                    if (status == RepairStatus.IN_PROGRESS) R.string.repairs_technician_required else R.string.repairs_technician
                ))
            },
            singleLine = true, modifier = Modifier.fillMaxWidth().testTag("repair_technician")
        )
        OutlinedTextField(
            value = cost, onValueChange = { if (it.length <= 14) cost = it },
            label = { Text(stringResource(R.string.repairs_cost)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth().testTag("repair_cost")
        )
        OutlinedTextField(
            value = note, onValueChange = { if (it.length <= RepairRules.NOTE_MAX) note = it },
            label = {
                Text(stringResource(
                    if (resolving && editing != null) R.string.repairs_work_completed else R.string.repairs_work_notes
                ))
            },
            modifier = Modifier.fillMaxWidth().testTag("repair_note"), minLines = 3
        )
        if (resolving && editing != null) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { release = !release }
                    .testTag("repair_release"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(checked = release, onCheckedChange = { release = it })
                Text(stringResource(R.string.repairs_release))
            }
        }
        when {
            editing == null && !completed -> Text(stringResource(R.string.repairs_open_hint),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            completed -> Text(stringResource(R.string.repairs_completed_hint),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        error?.let {
            Text(stringResource(it), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("repair_error"))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            TextButton(onClick = { onDone(false) }, enabled = !busy,
                modifier = Modifier.heightIn(min = 48.dp).testTag("repair_cancel")) {
                Text(stringResource(R.string.repairs_cancel))
            }
            Button(onClick = ::submit, enabled = !busy,
                modifier = Modifier.heightIn(min = 48.dp).testTag("repair_save")) {
                Text(stringResource(if (editing != null && resolving) R.string.repairs_resolve else R.string.repairs_save))
            }
        }
    }
}

private enum class RepairFilter { ACTIVE, REVIEW, RESOLVED }

private data class RepairRow(val key: String, val assetId: String, val asset: AssetEntity?, val ticket: RepairTicket?)

/** Workspace "Repair tickets" report (1.x More → Repairs): active, needs review and resolved. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepairsScreen(viewModel: AssetViewModel, onBack: () -> Unit, onOpenAsset: (String) -> Unit) {
    val inventory by viewModel.inventoryState.collectAsStateWithLifecycle()
    val scope = inventory.scope
    val repository = rememberRepairRepository()
    val ticketFlow = remember(repository, scope) { repository.allTickets(scope) }
    val tickets by ticketFlow.collectAsStateWithLifecycle(initialValue = null)
    var filter by remember(scope, inventory.generation) { mutableStateOf(RepairFilter.ACTIVE) }
    var query by remember(scope, inventory.generation) { mutableStateOf("") }

    val assets = inventory.assets.filter { it.workspaceId == scope.id }
    val byId = assets.associateBy { it.id }
    val all = tickets.orEmpty().filter { it.workspaceId == scope.id }
    val activeAssetIds = all.filter { it.isActive }.map { it.assetId }.toSet()
    val rows: List<RepairRow> = when (filter) {
        RepairFilter.ACTIVE -> all.filter { it.isActive }.sortedBy { it.createdAt }
            .map { RepairRow(it.id, it.assetId, byId[it.assetId], it) }
        RepairFilter.RESOLVED -> all.filter { !it.isActive }.sortedByDescending { it.resolvedAt ?: it.updatedAt }
            .map { RepairRow(it.id, it.assetId, byId[it.assetId], it) }
        RepairFilter.REVIEW -> assets.filter {
            !it.isArchived && it.availability == AssetAvailability.MAINTENANCE.storageKey && it.id !in activeAssetIds
        }.sortedBy { it.assetTag.lowercase() }.map { RepairRow("asset-${it.id}", it.id, it, null) }
    }
    val term = query.trim().lowercase()
    val visible = rows.filter { row ->
        term.isEmpty() || listOfNotNull(
            row.ticket?.assetTag ?: row.asset?.assetTag, row.ticket?.serialNumber ?: row.asset?.serialNumber,
            row.asset?.manufacturer, row.asset?.model, row.ticket?.technician, row.ticket?.issue
        ).joinToString(" ").lowercase().contains(term)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.repairs_report_title), fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("repairs_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.repairs_back))
                    }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).widthIn(max = 720.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    RepairFilter.ACTIVE to R.string.repairs_filter_active,
                    RepairFilter.REVIEW to R.string.repairs_filter_review,
                    RepairFilter.RESOLVED to R.string.repairs_filter_resolved
                ).forEach { (value, label) ->
                    FilterChip(
                        selected = filter == value,
                        onClick = { filter = value; query = "" },
                        label = { Text(stringResource(label)) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("repairs_filter_${value.name}")
                    )
                }
            }
            OutlinedTextField(
                value = query, onValueChange = { query = it.take(120) },
                label = { Text(stringResource(R.string.repairs_search)) },
                singleLine = true, modifier = Modifier.fillMaxWidth().testTag("repairs_search")
            )
            Text(stringResource(R.string.repairs_local_notice), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    tickets == null -> item { Text(stringResource(R.string.repairs_loading)) }
                    visible.isEmpty() -> item {
                        Text(stringResource(R.string.repairs_report_empty), modifier = Modifier.testTag("repairs_report_empty"))
                    }
                    else -> items(visible, key = { it.key }) { row ->
                        RepairReportRow(row, onOpen = {
                            if (row.asset != null && !row.asset.isArchived) onOpenAsset(row.assetId)
                        })
                    }
                }
            }
        }
    }
}

@Composable
private fun RepairReportRow(row: RepairRow, onOpen: () -> Unit) {
    val ticket = row.ticket
    val openable = row.asset != null && !row.asset.isArchived
    Card(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .then(if (openable) Modifier.clickable(onClick = onOpen) else Modifier)
            .testTag("repairs_row_${row.key}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(ticket?.assetTag ?: row.asset?.assetTag.orEmpty(), fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f))
                if (ticket != null) {
                    Text(stringResource(repairStatusLabel(ticket.repairStatus)), color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            row.asset?.let { Text("${it.manufacturer} ${it.model}".trim(), style = MaterialTheme.typography.bodySmall) }
            if (ticket != null) {
                Text(ticket.issue)
                Text(ticket.technician.ifBlank { stringResource(R.string.repairs_unassigned) } + " · " +
                    RepairRules.formatCost(ticket.costMilli), style = MaterialTheme.typography.bodySmall)
                Text(
                    ticket.resolvedAt?.let { stringResource(R.string.repairs_closed_on, formatDate(it)) }
                        ?: stringResource(R.string.repairs_opened_on, formatDate(ticket.createdAt)),
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                Text(stringResource(R.string.repairs_review_hint), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
