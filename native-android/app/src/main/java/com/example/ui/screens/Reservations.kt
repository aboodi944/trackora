package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.AppDatabase
import com.example.data.AssetAvailability
import com.example.data.AssetEntity
import com.example.data.AssetReservation
import com.example.data.LicenseRules
import com.example.data.ReservationKind
import com.example.data.ReservationRepository
import com.example.data.ReservationResult
import com.example.data.ReservationRules
import com.example.data.ReservationState
import com.example.ui.AssetViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal val LocalReservationRepository = staticCompositionLocalOf<ReservationRepository?> { null }

private enum class ReservationPage { AGENDA, HISTORY, DEVICES, EDITOR, CANCEL }

private fun assetTitle(asset: AssetEntity?) =
    listOfNotNull(asset?.assetTag, asset?.manufacturer, asset?.model).filter { it.isNotBlank() }.joinToString(" · ")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReservationsScreen(viewModel: AssetViewModel, onBack: () -> Unit) {
    val inventory by viewModel.inventoryState.collectAsStateWithLifecycle()
    val scope = inventory.scope
    val generation = inventory.generation
    val context = LocalContext.current
    val injected = LocalReservationRepository.current
    val repository = remember(injected, context) { injected ?: ReservationRepository(AppDatabase.getDatabase(context)) }
    val todayProvider = LocalLicenseToday.current
    val today = remember(todayProvider) { todayProvider?.invoke() ?: LicenseRules.today() }
    val flow = remember(repository, scope) { repository.reservations(scope) }
    val reservations by flow.collectAsStateWithLifecycle(initialValue = null)
    val coroutine = rememberCoroutineScope()

    var page by remember(scope, generation) { mutableStateOf(ReservationPage.AGENDA) }
    var query by remember(scope, generation) { mutableStateOf("") }
    var target by remember(scope, generation) { mutableStateOf<AssetEntity?>(null) }
    var editing by remember(scope, generation) { mutableStateOf<AssetReservation?>(null) }
    var kind by remember(scope, generation) { mutableStateOf(ReservationKind.EMPLOYEE) }
    var recipient by remember(scope, generation) { mutableStateOf("") }
    var pickup by remember(scope, generation) { mutableStateOf("") }
    var due by remember(scope, generation) { mutableStateOf("") }
    var notice by remember(scope, generation) { mutableStateOf<String?>(null) }
    var error by remember(scope, generation) { mutableStateOf<String?>(null) }
    var busy by remember(scope, generation) { mutableStateOf(false) }

    fun current(): Boolean = viewModel.inventoryState.value.let { it.scope == scope && it.generation == generation }
    val assets = inventory.assets.filter { it.workspaceId == scope.id }
    val byId = assets.associateBy { it.id }
    val rows = reservations.orEmpty().filter { it.workspaceId == scope.id }
    val upcoming = rows.filter { it.isUpcoming(today) }
    val ready = upcoming.count { it.pickupOpen(today) }
    val term = query.trim().lowercase()
    fun matches(asset: AssetEntity?, extra: String = "") =
        term.isEmpty() || listOf(assetTitle(asset), asset?.serialNumber.orEmpty(), asset?.location.orEmpty(), extra)
            .joinToString(" ").lowercase().contains(term)

    // Resolved strings for messages produced inside coroutines.
    val msgRecipient = stringResource(R.string.reservations_error_recipient)
    val msgLong = stringResource(R.string.reservations_error_long)
    val msgDates = stringResource(R.string.reservations_error_dates)
    val msgUnavailable = stringResource(R.string.reservations_error_unavailable)
    val msgNotHanded = stringResource(R.string.reservations_error_not_handed_over)
    val msgFull = stringResource(R.string.reservations_error_full)
    val msgStale = stringResource(R.string.reservations_error_stale)
    val msgWorkspace = stringResource(R.string.reservations_error_workspace)
    val msgStorage = stringResource(R.string.reservations_error_storage)
    val conflictTemplate = stringResource(R.string.reservations_error_conflict, "%1\$s", "%2\$s")
    val savedNotice = stringResource(R.string.reservations_saved)
    val cancelledNotice = stringResource(R.string.reservations_cancelled_notice)
    val handedNotice = stringResource(R.string.reservations_handed_over_notice)

    fun message(result: ReservationResult): String = when (result) {
        is ReservationResult.Saved -> ""
        ReservationResult.RecipientRequired -> msgRecipient
        ReservationResult.TooLong -> msgLong
        ReservationResult.InvalidDates -> msgDates
        is ReservationResult.Conflict -> conflictTemplate.replace("%1\$s", result.existing.pickupDate)
            .replace("%2\$s", result.existing.dueDate)
        ReservationResult.AssetUnavailable -> msgUnavailable
        ReservationResult.NotHandedOver -> msgNotHanded
        ReservationResult.HistoryFull -> msgFull
        ReservationResult.NotFound, ReservationResult.Stale -> msgStale
        ReservationResult.WorkspaceChanged -> msgWorkspace
    }

    fun go(next: ReservationPage) { page = next; error = null; query = "" }
    fun run(done: String, block: suspend () -> ReservationResult) {
        if (busy || !current()) return
        busy = true
        error = null
        coroutine.launch {
            try {
                val result = block()
                if (!current()) return@launch
                if (result is ReservationResult.Saved) { notice = done; go(ReservationPage.AGENDA) } else error = message(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (current()) error = msgStorage
            } finally {
                busy = false
            }
        }
    }
    fun open(asset: AssetEntity?, booking: AssetReservation?, cancel: Boolean = false) {
        target = asset; editing = booking
        kind = booking?.reservationKind ?: ReservationKind.EMPLOYEE
        recipient = booking?.recipient.orEmpty()
        pickup = booking?.pickupDate.orEmpty(); due = booking?.dueDate.orEmpty()
        notice = null
        go(if (cancel) ReservationPage.CANCEL else ReservationPage.EDITOR)
    }
    fun back() {
        when (page) {
            ReservationPage.AGENDA, ReservationPage.HISTORY -> onBack()
            ReservationPage.EDITOR -> go(if (editing == null) ReservationPage.DEVICES else ReservationPage.AGENDA)
            else -> go(ReservationPage.AGENDA)
        }
    }
    val list = page == ReservationPage.AGENDA || page == ReservationPage.HISTORY

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(when (page) {
                        ReservationPage.AGENDA, ReservationPage.HISTORY -> R.string.reservations_title
                        ReservationPage.DEVICES -> R.string.reservations_select_device
                        ReservationPage.CANCEL -> R.string.reservations_cancel_title
                        ReservationPage.EDITOR -> if (editing != null) R.string.reservations_reschedule_title else R.string.reservations_new
                    }), fontWeight = FontWeight.Bold)
                },
                navigationIcon = {
                    IconButton(onClick = ::back, enabled = !busy, modifier = Modifier.testTag("reservations_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.reservations_back))
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).testTag("reservations_screen"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            notice?.let { text -> item { Text(text, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("reservations_notice")) } }
            if (list) {
                item {
                    Button(onClick = { notice = null; go(ReservationPage.DEVICES) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("reservations_new")) {
                        Text(stringResource(R.string.reservations_new))
                    }
                }
                item {
                    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                        Text(stringResource(R.string.reservations_pickup_open, ready), fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(16.dp).testTag("reservations_ready"))
                    }
                }
                item {
                    Text(stringResource(R.string.reservations_local_notice), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = page == ReservationPage.AGENDA, onClick = { go(ReservationPage.AGENDA) },
                            label = { Text(stringResource(R.string.reservations_upcoming, upcoming.size)) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("reservations_tab_upcoming"))
                        FilterChip(selected = page == ReservationPage.HISTORY, onClick = { go(ReservationPage.HISTORY) },
                            label = { Text(stringResource(R.string.reservations_history)) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("reservations_tab_history"))
                    }
                }
            }
            if (list || page == ReservationPage.DEVICES) {
                item {
                    OutlinedTextField(query, { query = it.take(120) }, singleLine = true,
                        label = { Text(stringResource(if (list) R.string.reservations_search else R.string.reservations_search_devices)) },
                        modifier = Modifier.fillMaxWidth().testTag("reservations_search"))
                }
            }
            when (page) {
                ReservationPage.AGENDA, ReservationPage.HISTORY -> {
                    val agenda = page == ReservationPage.AGENDA
                    val results = rows.filter { it.isUpcoming(today) == agenda && matches(byId[it.assetId], it.recipient) }
                        .let { r -> if (agenda) r.sortedBy { it.pickupDate } else r.sortedByDescending { it.pickupDate } }
                    when {
                        reservations == null -> item { Text(stringResource(R.string.repairs_loading)) }
                        results.isEmpty() -> item {
                            Text(stringResource(when {
                                term.isNotEmpty() -> R.string.reservations_no_matches
                                agenda -> R.string.reservations_empty_upcoming
                                else -> R.string.reservations_empty_history
                            }), modifier = Modifier.testTag("reservations_empty"))
                        }
                        else -> items(results, key = { it.id }) { booking ->
                            ReservationCard(
                                booking = booking, asset = byId[booking.assetId], today = today, busy = busy,
                                onReschedule = { open(byId[booking.assetId], booking) },
                                onCancel = { open(byId[booking.assetId], booking, cancel = true) },
                                onHandedOver = {
                                    run(handedNotice) { repository.markHandedOver(scope, booking.id, booking.revision, ::current) }
                                }
                            )
                        }
                    }
                }
                ReservationPage.DEVICES -> {
                    val options = assets.filter {
                        !it.isArchived && it.availability == AssetAvailability.AVAILABLE.storageKey && matches(it)
                    }.sortedBy { it.assetTag.lowercase() }
                    if (options.isEmpty()) item {
                        Text(stringResource(R.string.reservations_empty_devices), modifier = Modifier.testTag("reservations_no_devices"))
                    } else items(options, key = { it.id }) { asset ->
                        val count = rows.count { it.assetId == asset.id && it.isUpcoming(today) }
                        Card(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { open(asset, null) }
                                .testTag("reservations_device_${asset.id}"),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(Modifier.padding(14.dp)) {
                                Text(assetTitle(asset), fontWeight = FontWeight.SemiBold)
                                Text(stringResource(R.string.reservations_device_bookings, asset.location, count),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                ReservationPage.EDITOR, ReservationPage.CANCEL -> item {
                    val asset = target
                    val booking = editing
                    val conflict = if (page == ReservationPage.EDITOR && asset != null) {
                        ReservationRules.dates(pickup, due, today)?.let { (start, end) ->
                            ReservationRules.overlap(rows.filter { it.assetId == asset.id }, start, end, booking?.id)
                        }
                    } else null
                    Column(Modifier.fillMaxWidth().testTag("reservation_editor"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(assetTitle(asset).ifBlank { booking?.assetTag.orEmpty() }, style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold)
                        if (booking != null) {
                            Text("${booking.recipient} · ${booking.pickupDate} – ${booking.dueDate}")
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = kind == ReservationKind.EMPLOYEE, onClick = { kind = ReservationKind.EMPLOYEE },
                                    label = { Text(stringResource(R.string.reservations_employee)) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("reservation_kind_employee"))
                                FilterChip(selected = kind == ReservationKind.DEPARTMENT, onClick = { kind = ReservationKind.DEPARTMENT },
                                    label = { Text(stringResource(R.string.reservations_department)) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("reservation_kind_department"))
                            }
                            OutlinedTextField(recipient, { if (it.length <= ReservationRules.RECIPIENT_MAX) recipient = it },
                                singleLine = true,
                                label = { Text(stringResource(if (kind == ReservationKind.EMPLOYEE)
                                    R.string.reservations_employee_name else R.string.reservations_department_name)) },
                                modifier = Modifier.fillMaxWidth().testTag("reservation_recipient"))
                        }
                        if (page == ReservationPage.EDITOR) {
                            OutlinedTextField(pickup, { if (it.length <= 10) { pickup = it; error = null } }, singleLine = true,
                                label = { Text(stringResource(R.string.reservations_pickup_date)) },
                                modifier = Modifier.fillMaxWidth().testTag("reservation_pickup"))
                            OutlinedTextField(due, { if (it.length <= 10) { due = it; error = null } }, singleLine = true,
                                label = { Text(stringResource(R.string.reservations_return_date)) },
                                modifier = Modifier.fillMaxWidth().testTag("reservation_due"))
                            Text(stringResource(R.string.reservations_dates_hint), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            conflict?.let {
                                Text(stringResource(R.string.reservations_error_conflict, it.pickupDate, it.dueDate),
                                    color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("reservation_conflict"))
                            }
                        }
                        error?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("reservation_error"))
                        }
                        if (page == ReservationPage.CANCEL && booking != null) {
                            Button(onClick = {
                                run(cancelledNotice) { repository.cancel(scope, booking.id, booking.revision, ::current) }
                            }, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("reservation_confirm_cancel")) {
                                Text(stringResource(R.string.reservations_confirm_cancel))
                            }
                            TextButton(onClick = { go(ReservationPage.AGENDA) }, enabled = !busy,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                                Text(stringResource(R.string.reservations_keep))
                            }
                        } else if (asset != null || booking != null) {
                            Button(
                                onClick = {
                                    run(savedNotice) {
                                        if (booking != null) repository.reschedule(scope, booking.id, booking.revision, pickup, due, ::current)
                                        else repository.create(scope, asset!!.id, kind, recipient, pickup, due, ::current)
                                    }
                                },
                                enabled = !busy && conflict == null,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("reservation_save")
                            ) {
                                Text(stringResource(if (booking != null) R.string.reservations_save_dates else R.string.reservations_confirm))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReservationCard(
    booking: AssetReservation,
    asset: AssetEntity?,
    today: String,
    busy: Boolean,
    onReschedule: () -> Unit,
    onCancel: () -> Unit,
    onHandedOver: () -> Unit
) {
    Card(
        Modifier.fillMaxWidth().testTag("reservation_${booking.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(assetTitle(asset).ifBlank { booking.assetTag }, fontWeight = FontWeight.Bold)
            Text(stringResource(if (booking.reservationKind == ReservationKind.EMPLOYEE)
                R.string.reservations_employee else R.string.reservations_department) + " · " + booking.recipient)
            Text("${booking.pickupDate} – ${booking.dueDate}", color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("reservation_dates_${booking.id}"))
            if (booking.isUpcoming(today)) {
                if (booking.pickupOpen(today)) {
                    Text(stringResource(R.string.reservations_handover_hint), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (booking.pickupOpen(today)) {
                        Button(onClick = onHandedOver, enabled = !busy,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("reservation_handed_over_${booking.id}")) {
                            Text(stringResource(R.string.reservations_mark_handed_over))
                        }
                    }
                    OutlinedButton(onClick = onReschedule, enabled = !busy,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("reservation_reschedule_${booking.id}")) {
                        Text(stringResource(R.string.reservations_reschedule))
                    }
                    TextButton(onClick = onCancel, enabled = !busy,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("reservation_cancel_${booking.id}")) {
                        Text(stringResource(R.string.reservations_cancel_booking))
                    }
                }
            } else {
                Text(stringResource(when (booking.reservationState) {
                    ReservationState.ISSUED -> R.string.reservations_state_issued
                    ReservationState.CANCELLED -> R.string.reservations_state_cancelled
                    ReservationState.BOOKED -> R.string.reservations_state_expired
                }), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("reservation_state_${booking.id}"))
            }
        }
    }
}
