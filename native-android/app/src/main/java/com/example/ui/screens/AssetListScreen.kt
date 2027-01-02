package com.example.ui.screens

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.compose.BackHandler
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Laptop
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.catch
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.ActiveCustody
import com.example.data.AuditDatabase
import com.example.data.AuditRepository
import com.example.data.AuditVerifiedAsset
import com.example.data.AppDatabase
import com.example.data.CustodyLoan
import com.example.data.LoanRepository
import com.example.data.LoanRules
import com.example.data.LoanStanding
import com.example.data.AssetAvailability
import com.example.data.AssetCategory
import com.example.data.AssetEntity
import com.example.data.AssetFinancials
import com.example.data.AssetReservation
import com.example.data.ReservationRepository
import com.example.data.ReservationState
import com.example.data.FinancialRules
import com.example.data.LicenseRules
import com.example.data.WarrantyState
import com.example.ui.AssetViewModel
import com.example.ui.WorkspaceInventoryState
import com.example.ui.components.AvailabilityBadge
import com.example.ui.components.labelRes
import com.example.ui.components.nameRes
import com.example.ui.theme.TrackoraMonoFontFamily

internal enum class InventoryWarrantyFilter(val labelRes: Int) {
    ALL(R.string.filter_all),
    ENDING(R.string.filter_warranty),
    EXPIRED(R.string.filter_warranty_expired),
    EXPIRING_30(R.string.filter_warranty_expiring_30)
}

internal data class InventoryWarrantyIds(
    val ending: Set<String>,
    val expired: Set<String>,
    val expiring30: Set<String>
) {
    fun forFilter(filter: InventoryWarrantyFilter): Set<String> = when (filter) {
        InventoryWarrantyFilter.ALL -> emptySet()
        InventoryWarrantyFilter.ENDING -> ending
        InventoryWarrantyFilter.EXPIRED -> expired
        InventoryWarrantyFilter.EXPIRING_30 -> expiring30
    }
}

/** Counts follow the open workspace/archive mode, independent of search and advanced filters. */
internal fun inventoryWarrantyIds(
    state: WorkspaceInventoryState,
    financialRecords: List<AssetFinancials>,
    today: String
): InventoryWarrantyIds {
    val eligibleIds = state.assets.asSequence()
        .filter { it.workspaceId == state.scope.id && it.isArchived == state.showArchived }
        .map { it.id }.toSet()
    val ending = mutableSetOf<String>()
    val expired = mutableSetOf<String>()
    val expiring30 = mutableSetOf<String>()
    for (record in financialRecords) {
        if (record.workspaceId != state.scope.id || record.assetId !in eligibleIds) continue
        when (FinancialRules.warrantyState(record, today)) {
            WarrantyState.EXPIRED -> {
                ending.add(record.assetId)
                expired.add(record.assetId)
            }
            WarrantyState.EXPIRING -> {
                ending.add(record.assetId)
                val days = LicenseRules.daysUntil(record.warrantyExpires, today)
                if (days != null && days in 0L..30L) expiring30.add(record.assetId)
            }
            else -> Unit
        }
    }
    return InventoryWarrantyIds(ending, expired, expiring30)
}

private fun inventoryOverdueEligibleIds(state: WorkspaceInventoryState): Set<String> =
    if (state.showArchived) emptySet() else state.assets.asSequence().filter {
        it.workspaceId == state.scope.id && !it.isArchived && it.availability == AssetAvailability.ASSIGNED.storageKey
    }.map { it.id }.toSet()

/** The original overdue-returns view includes only assigned, non-archived assets whose current
 * signed custody assignment still owns a valid past-due loan. Never join by tag or serial. */
internal fun inventoryOverdueIds(
    state: WorkspaceInventoryState,
    loans: List<CustodyLoan>,
    assignments: List<ActiveCustody>,
    today: String
): Set<String> {
    if (state.showArchived || today.isBlank() || LicenseRules.normalizeDate(today) != today) return emptySet()
    val eligible = inventoryOverdueEligibleIds(state)
    val active = assignments.asSequence().filter {
        it.workspaceId == state.scope.id && it.assetId in eligible
    }.map { it.assetId to it.assignmentEventId }.toSet()
    return loans.asSequence().filter {
        it.workspaceId == state.scope.id && (it.assetId to it.assignmentEventId) in active &&
            it.dueDate.isNotBlank() && LicenseRules.normalizeDate(it.dueDate) == it.dueDate &&
            LoanRules.standing(it, today) == LoanStanding.OVERDUE
    }.map { it.assetId }.toSet()
}

private enum class InventoryAttentionFilter { ALL, OVERDUE, PICKUPS_TODAY, NEVER_VERIFIED_LOCAL }

/** A verified completed report is historical evidence for the exact asset, not its
 * mutable tag/serial. Missing, draft, archived and foreign rows never change that history. */
internal fun inventoryNeverVerifiedIds(
    state: WorkspaceInventoryState,
    verified: List<AuditVerifiedAsset>
): Set<String> {
    if (state.showArchived) return emptySet()
    val verifiedIds = verified.asSequence().filter { it.workspaceId == state.scope.id }
        .map { it.assetId }.toSet()
    return state.assets.asSequence().filter {
        it.workspaceId == state.scope.id && !it.isArchived &&
            it.availability != AssetAvailability.RETIRED.storageKey && it.id !in verifiedIds
    }.map { it.id }.toSet()
}

private sealed interface LocalAuditEvidence {
    data object Loading : LocalAuditEvidence
    data object Unavailable : LocalAuditEvidence
    data class Ready(val verified: List<AuditVerifiedAsset>) : LocalAuditEvidence
}

private fun inventoryPickupEligibleIds(state: WorkspaceInventoryState): Set<String> =
    if (state.showArchived) emptySet() else state.assets.asSequence()
        .filter { it.workspaceId == state.scope.id && !it.isArchived }
        .map { it.id }.toSet()

/** Today's scheduled pickups, not all open pickup windows. A booked asset can have any
 * current availability; the actual handover still enforces the reservation rules. */
internal fun inventoryPickupTodayIds(
    state: WorkspaceInventoryState,
    reservations: List<AssetReservation>,
    today: String
): Set<String> {
    if (state.showArchived || today.isBlank() || LicenseRules.normalizeDate(today) != today) return emptySet()
    val eligible = inventoryPickupEligibleIds(state)
    return reservations.asSequence().filter {
        it.workspaceId == state.scope.id && it.assetId in eligible &&
            // The convenience reservationState getter defaults unknown values to BOOKED.
            it.state == ReservationState.BOOKED.key && it.pickupDate == today &&
            it.dueDate >= today && LicenseRules.normalizeDate(it.dueDate) == it.dueDate
    }.map { it.assetId }.toSet()
}

/** Refresh local calendar day on resume and system date/time changes. Test clocks stay injectable. */
@Composable
internal fun inventoryAttentionToday(): String {
    val provider = LocalLicenseToday.current
    if (provider != null) return provider()
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var day by remember(context) { mutableStateOf(LicenseRules.today()) }
    DisposableEffect(context, lifecycle) {
        fun refresh() { day = LicenseRules.today() }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { refresh() }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            context.unregisterReceiver(receiver)
        }
    }
    return day
}

@Composable
private fun InventoryAttentionChip(
    selected: Boolean,
    count: Int?,
    labelRes: Int,
    countRes: Int,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier,
    boundedLabel: Boolean = false,
    enableWhenUnloaded: Boolean = false
) {
    FilterChip(
        selected = selected,
        enabled = selected || count != null || enableWhenUnloaded,
        onClick = onClick,
        label = {
            Text(
                text = count?.let { stringResource(countRes, it) } ?: stringResource(labelRes),
                modifier = if (boundedLabel) Modifier.fillMaxWidth() else Modifier,
                softWrap = true,
                maxLines = Int.MAX_VALUE
            )
        },
        modifier = modifier.heightIn(min = 48.dp).testTag(tag)
    )
}

@Composable
private fun InventoryAttentionChoices(
    filter: InventoryAttentionFilter,
    overdueCount: Int?,
    pickupCount: Int?,
    neverVerifiedCount: Int?,
    onSelect: (InventoryAttentionFilter) -> Unit,
    modifier: Modifier,
    boundedLabel: Boolean = false
) {
    InventoryAttentionChip(
        selected = filter == InventoryAttentionFilter.OVERDUE,
        count = overdueCount,
        labelRes = R.string.filter_overdue_returns,
        countRes = R.string.filter_overdue_returns_count,
        tag = "filter_overdue_returns_chip",
        onClick = { onSelect(InventoryAttentionFilter.OVERDUE) },
        modifier = modifier,
        boundedLabel = boundedLabel
    )
    InventoryAttentionChip(
        selected = filter == InventoryAttentionFilter.PICKUPS_TODAY,
        count = pickupCount,
        labelRes = R.string.filter_pickups_today,
        countRes = R.string.filter_pickups_today_count,
        tag = "filter_pickups_today_chip",
        onClick = { onSelect(InventoryAttentionFilter.PICKUPS_TODAY) },
        modifier = modifier,
        boundedLabel = boundedLabel
    )
    InventoryAttentionChip(
        selected = filter == InventoryAttentionFilter.NEVER_VERIFIED_LOCAL,
        count = neverVerifiedCount,
        labelRes = R.string.filter_never_verified_local,
        countRes = R.string.filter_never_verified_local_count,
        tag = "filter_never_verified_local_chip",
        onClick = { onSelect(InventoryAttentionFilter.NEVER_VERIFIED_LOCAL) },
        modifier = modifier,
        boundedLabel = boundedLabel,
        enableWhenUnloaded = true
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssetListScreen(
    viewModel: AssetViewModel,
    onNavigateToAdd: () -> Unit,
    onNavigateToDetail: (String) -> Unit,
    scanOnOpen: Boolean = false,
    onScanConsumed: () -> Unit = {}
) {
    val state by viewModel.inventoryState.collectAsStateWithLifecycle()
    val currentWorkspace = state.scope
    val searchQuery = state.searchQuery
    val selectedCategory = state.selectedCategory
    val selectedAvailability = state.selectedAvailability
    val showArchived = state.showArchived
    val filteredAssets = remember(state) { state.computeFilteredAssets() }
    var inventorySort by remember(state.scope, state.generation) { mutableStateOf(InventorySort.RECENTLY_UPDATED) }
    var showInventorySort by remember(state.scope, state.generation) { mutableStateOf(false) }
    var warrantyFilter by remember(state.scope, state.generation) { mutableStateOf(InventoryWarrantyFilter.ALL) }
    val financialsRepository = rememberFinancialsRepository()
    // A new composition identity discards even same-workspace values from an older session.
    val financialRecords = key(financialsRepository, state.scope, state.generation) {
        val financialsFlow = remember { financialsRepository.all(state.scope) }
        val records by financialsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
        records
    }
    val warrantyToday = LocalLicenseToday.current?.invoke() ?: LicenseRules.today()
    val warrantyIds = remember(state.scope, state.generation, state.assets, state.showArchived, financialRecords, warrantyToday) {
        inventoryWarrantyIds(state, financialRecords, warrantyToday)
    }
    val selectedWarrantyIds = warrantyIds.forFilter(warrantyFilter)
    var attentionFilter by remember(state.scope, state.generation, showArchived) {
        mutableStateOf(InventoryAttentionFilter.ALL)
    }
    val hasPickupCandidates = remember(state.scope, state.generation, state.assets, showArchived) {
        inventoryPickupEligibleIds(state).isNotEmpty()
    }
    // Both attention modes use the same local clock. Keep empty/archive views cheap.
    val attentionToday = if (hasPickupCandidates) inventoryAttentionToday() else warrantyToday
    val hasOverdueCandidates = remember(state.scope, state.generation, state.assets, state.showArchived) {
        inventoryOverdueEligibleIds(state).isNotEmpty()
    }
    // No eligible assets means the count is exactly zero; do not open extra Room observers.
    val overdueIds: Set<String>? = if (!hasOverdueCandidates) {
        emptySet()
    } else {
        val loanContext = LocalContext.current
        val injectedLoans = LocalLoanRepository.current
        val loanRepository = remember(loanContext, injectedLoans) {
            injectedLoans ?: LoanRepository(AppDatabase.getDatabase(loanContext))
        }
        // One keyed subscription: discard both previous-session values before a new join.
        val overdueSnapshot = key(loanRepository, state.scope, state.generation) {
            val flow = remember {
                combine(loanRepository.loans(state.scope), loanRepository.assignments(state.scope)) { loans, active ->
                    loans to active
                }
            }
            val snapshot by flow.collectAsStateWithLifecycle(initialValue = null)
            snapshot
        }
        remember(state.scope, state.generation, state.assets, state.showArchived, overdueSnapshot, attentionToday) {
            overdueSnapshot?.let { (loans, assignments) -> inventoryOverdueIds(state, loans, assignments, attentionToday) }
        }
    }
    val pickupIds: Set<String>? = if (!hasPickupCandidates) {
        emptySet()
    } else {
        val reservationContext = LocalContext.current
        val injectedReservations = LocalReservationRepository.current
        val repository = remember(reservationContext, injectedReservations) {
            injectedReservations ?: ReservationRepository(AppDatabase.getDatabase(reservationContext))
        }
        val reservations = key(repository, state.scope, state.generation) {
            val flow = remember { repository.reservations(state.scope) }
            val rows by flow.collectAsStateWithLifecycle(initialValue = null)
            rows
        }
        remember(state.scope, state.generation, state.assets, showArchived, reservations, attentionToday) {
            reservations?.let { inventoryPickupTodayIds(state, it, attentionToday) }
        }
    }
    // Audit history is intentionally device-local. Open its collector only when the
    // filter is selected; switching scope/generation disposes the old collector and count.
    val localAuditEvidence = if (attentionFilter == InventoryAttentionFilter.NEVER_VERIFIED_LOCAL) {
        val auditContext = LocalContext.current
        val injectedAudit = LocalAuditRepository.current
        val repository = remember(auditContext, injectedAudit) {
            injectedAudit ?: AuditRepository(AuditDatabase.get(auditContext))
        }
        key(repository, state.scope, state.generation) {
            val flow = remember {
                repository.verifiedAssets(state.scope)
                    .map<List<AuditVerifiedAsset>, LocalAuditEvidence> { LocalAuditEvidence.Ready(it) }
                    .catch { cause ->
                        if (cause is CancellationException || cause !is Exception) throw cause
                        emit(LocalAuditEvidence.Unavailable)
                    }
            }
            val evidence by flow.collectAsStateWithLifecycle(initialValue = LocalAuditEvidence.Loading)
            evidence
        }
    } else null
    val neverVerifiedIds = remember(state.scope, state.generation, state.assets, showArchived, localAuditEvidence) {
        (localAuditEvidence as? LocalAuditEvidence.Ready)?.let { inventoryNeverVerifiedIds(state, it.verified) }
    }
    val expandedAttentionChips = LocalDensity.current.fontScale >= 1.3f
    val selectedAttentionIds = when (attentionFilter) {
        InventoryAttentionFilter.ALL -> emptySet()
        InventoryAttentionFilter.OVERDUE -> overdueIds
        InventoryAttentionFilter.PICKUPS_TODAY -> pickupIds
        InventoryAttentionFilter.NEVER_VERIFIED_LOCAL -> neverVerifiedIds
    }
    // Retain the same list identity when only overlay/focus state changes.
    val assets = remember(filteredAssets, warrantyFilter, selectedWarrantyIds, attentionFilter, selectedAttentionIds, inventorySort) {
        sortInventoryAssets(filteredAssets.filter {
            (warrantyFilter == InventoryWarrantyFilter.ALL || it.id in selectedWarrantyIds) &&
                (attentionFilter == InventoryAttentionFilter.ALL || it.id in selectedAttentionIds.orEmpty())
        }, inventorySort)
    }
    val allWorkspaceAssets = state.assets

    var showFilters by remember { mutableStateOf(false) }
    var showSavedViews by remember(state.scope, state.generation) { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val hasAdvancedFilter = selectedCategory != null || selectedAvailability != null
    val hasActiveFilter = hasAdvancedFilter || showArchived || warrantyFilter != InventoryWarrantyFilter.ALL || attentionFilter != InventoryAttentionFilter.ALL
    val highlightFilters = showFilters || hasActiveFilter
    BackHandler(enabled = showInventorySort) { showInventorySort = false }

    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val scanner = LocalAssetScanner.current
    var scanMessage by remember(state.generation) { mutableStateOf<String?>(null) }
    var matchingAssetsForSelection by remember(state.generation) { mutableStateOf<Pair<String, List<AssetEntity>>?>(null) }
    var scanAttemptCounter by remember { mutableIntStateOf(0) }
    var scanJob by remember { mutableStateOf<Job?>(null) }

    fun matchesCode(asset: AssetEntity, code: String): Boolean =
        (ScanField.TAG.accepts(code) && asset.assetTag.equals(code, ignoreCase = true)) ||
            (ScanField.SERIAL.accepts(code) && asset.serialNumber == code)


    fun startScan() {
        val captured = viewModel.inventoryState.value
        if (captured.scope != currentWorkspace || captured.generation != state.generation) return
        val attemptId = ++scanAttemptCounter
        scanJob?.cancel()
        scanMessage = null
        matchingAssetsForSelection = null
        focusManager.clearFocus()
        fun currentAttempt() = viewModel.inventoryState.value.takeIf {
            it.scope == captured.scope && it.generation == captured.generation && attemptId == scanAttemptCounter
        }
        scanJob = scope.launch {
            val rawValue = try {
                scanner(context)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (currentAttempt() != null) scanMessage = context.getString(R.string.scan_unavailable)
                return@launch
            }
            ensureActive()
            val latestState = currentAttempt() ?: return@launch
            if (rawValue == null) return@launch
            if (!ScanField.TAG.accepts(rawValue) && !ScanField.SERIAL.accepts(rawValue)) {
                scanMessage = context.getString(R.string.scan_invalid)
                return@launch
            }
            val matches = latestState.assets.filter { it.workspaceId == captured.scope.id && matchesCode(it, rawValue) }
            when (matches.size) {
                0 -> scanMessage = context.getString(R.string.scan_no_match)
                1 -> onNavigateToDetail(matches.single().id)
                else -> matchingAssetsForSelection = rawValue to matches
            }
        }
    }

    LaunchedEffect(scanOnOpen) {
        if (scanOnOpen) {
            onScanConsumed()
            startScan()
        }
    }
    LaunchedEffect(selectedCategory, selectedAvailability) {
        if (hasAdvancedFilter) showFilters = true
    }


    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.nav_assets),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(currentWorkspace.nameRes()),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                actions = {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (highlightFilters) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.background
                    ) {
                        IconButton(
                            onClick = { showInventorySort = false; showFilters = !showFilters },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("toggle_filters_button")
                                .semantics { selected = hasActiveFilter }
                        ) {
                            Icon(
                                imageVector = Icons.Default.FilterList,
                                contentDescription = stringResource(R.string.cd_toggle_filters),
                                tint = if (highlightFilters) MaterialTheme.colorScheme.onPrimaryContainer
                                    else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onNavigateToAdd,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("fab_add_asset")
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = stringResource(R.string.add_asset)
                )
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth().testTag("asset_search_controls"),
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { viewModel.setSearchQuery(it) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("search_asset_input"),
                                placeholder = {
                                    Text(
                                        text = stringResource(R.string.search_hint),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                trailingIcon = {
                                    if (searchQuery.isNotEmpty()) {
                                        IconButton(
                                            onClick = { viewModel.setSearchQuery("") },
                                            modifier = Modifier.size(48.dp).testTag("clear_search_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Clear,
                                                contentDescription = stringResource(R.string.cd_clear_search)
                                            )
                                        }
                                    }
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(20.dp),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() })
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            IconButton(
                                onClick = ::startScan,
                                modifier = Modifier.size(48.dp).testTag("scan_to_find_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.QrCodeScanner,
                                    contentDescription = stringResource(R.string.scan_to_find),
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }
                }

                scanMessage?.let { message ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("scan_message_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("scan_message_text")
                            )
                            IconButton(
                                onClick = { scanMessage = null },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Clear,
                                    contentDescription = stringResource(R.string.scan_cancel),
                                    tint = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                }

                matchingAssetsForSelection?.let { selection ->
                    val generation = state.generation
                    val workspace = state.scope
                    val attempt = scanAttemptCounter
                    val currentMatches = selection.second
                    AlertDialog(
                        onDismissRequest = { matchingAssetsForSelection = null },
                        title = { Text(stringResource(R.string.scan_multiple_matches)) },
                        text = {
                            Column(modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                currentMatches.forEach { asset ->
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                val latest = viewModel.inventoryState.value
                                                matchingAssetsForSelection = null
                                                if (latest.scope == workspace && latest.generation == generation &&
                                                    attempt == scanAttemptCounter && latest.assets.any { it.id == asset.id && matchesCode(it, selection.first) }) {
                                                    onNavigateToDetail(asset.id)
                                                } else if (latest.scope == workspace && latest.generation == generation) {
                                                    scanMessage = context.getString(R.string.scan_no_match)
                                                }
                                            }
                                            .testTag("scan_match_item_${asset.assetTag}")
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            Text(text = asset.assetTag, fontWeight = FontWeight.Bold, fontFamily = TrackoraMonoFontFamily)
                                            Text(text = "${asset.manufacturer} ${asset.model}", style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                        },
                        confirmButton = {},
                        dismissButton = {
                            OutlinedButton(onClick = { matchingAssetsForSelection = null }) {
                                Text(stringResource(R.string.scan_cancel))
                            }
                        },
                        modifier = Modifier.testTag("scan_multiple_dialog")
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = !showArchived,
                        onClick = { viewModel.setShowArchived(false) },
                        label = { Text(stringResource(R.string.filter_active)) },
                        modifier = Modifier.testTag("filter_active_chip")
                    )
                    FilterChip(
                        selected = showArchived,
                        onClick = { attentionFilter = InventoryAttentionFilter.ALL; viewModel.setShowArchived(true) },
                        label = { Text(stringResource(R.string.filter_archived)) },
                        modifier = Modifier.testTag("filter_archived_chip")
                    )
                    // Keeps the existing one-tap combined filter; a specific selection is shown
                    // here as a clearable summary when the advanced panel is collapsed.
                    val displayedWarranty = if (warrantyFilter == InventoryWarrantyFilter.ALL)
                        InventoryWarrantyFilter.ENDING else warrantyFilter
                    FilterChip(
                        selected = warrantyFilter != InventoryWarrantyFilter.ALL,
                        onClick = {
                            warrantyFilter = if (warrantyFilter == InventoryWarrantyFilter.ALL)
                                InventoryWarrantyFilter.ENDING else InventoryWarrantyFilter.ALL
                        },
                        label = { Text(stringResource(displayedWarranty.labelRes, warrantyIds.forFilter(displayedWarranty).size)) },
                        modifier = Modifier.widthIn(min = 48.dp, max = 240.dp).heightIn(min = 48.dp).testTag("filter_warranty_chip")
                    )
                    TextButton(
                        onClick = {
                            focusManager.clearFocus()
                            // Saved views do not persist temporary attention filters. Leave the
                            // attention result set before opening the separate modal window.
                            attentionFilter = InventoryAttentionFilter.ALL
                            showInventorySort = false
                            showSavedViews = true
                        },
                        modifier = Modifier.testTag("saved_views_button")
                    ) {
                        Text(stringResource(R.string.saved_views_title))
                    }
                    // Preserve the compact inventory viewport and existing controls at normal text size.
                    if (!showArchived && !expandedAttentionChips) {
                        InventoryAttentionChoices(attentionFilter, overdueIds?.size, pickupIds?.size, neverVerifiedIds?.size,
                            onSelect = { filter ->
                                attentionFilter = if (attentionFilter == filter) InventoryAttentionFilter.ALL else filter
                            },
                            modifier = Modifier.widthIn(min = 48.dp, max = 240.dp))
                    }
                    if (!expandedAttentionChips) {
                        InventorySortButton(inventorySort,
                            onClick = { focusManager.clearFocus(); showFilters = false; showInventorySort = !showInventorySort },
                            modifier = Modifier.widthIn(min = 48.dp, max = 240.dp),
                            expanded = showInventorySort)
                    }
                }

                // At large text each attention chip wraps to the actual viewport width; they
                // share one scrollable row rather than crowding the inventory vertically.
                if (expandedAttentionChips) {
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val chipWidth = maxWidth
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (!showArchived) {
                                InventoryAttentionChoices(attentionFilter, overdueIds?.size, pickupIds?.size, neverVerifiedIds?.size,
                                    onSelect = { filter ->
                                        attentionFilter = if (attentionFilter == filter) InventoryAttentionFilter.ALL else filter
                                    },
                                    modifier = Modifier.width(chipWidth), boundedLabel = true)
                            }
                            InventorySortButton(inventorySort,
                                onClick = { focusManager.clearFocus(); showFilters = false; showInventorySort = !showInventorySort },
                                modifier = Modifier.width(chipWidth), boundedLabel = true,
                                expanded = showInventorySort)
                        }
                    }
                }

                if (showInventorySort) {
                    InventorySortChooser(inventorySort, onSelect = { choice ->
                        val latest = viewModel.inventoryState.value
                        if (latest.scope == state.scope && latest.generation == state.generation) inventorySort = choice
                        showInventorySort = false
                    }, onDismiss = { showInventorySort = false })
                }

                AnimatedVisibility(
                    visible = showFilters,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .testTag("asset_advanced_filters")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.filter_category_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                FilterChip(
                                    selected = selectedCategory == null,
                                    onClick = { viewModel.setCategoryFilter(null) },
                                    label = { Text(stringResource(R.string.filter_all)) },
                                    modifier = Modifier.testTag("filter_category_all")
                                )
                                AssetCategory.entries.forEach { cat ->
                                    FilterChip(
                                        selected = selectedCategory == cat,
                                        onClick = { viewModel.setCategoryFilter(cat) },
                                        label = { Text(stringResource(cat.labelRes())) },
                                        modifier = Modifier.testTag("filter_category_${cat.name}")
                                    )
                                }
                            }

                            Text(
                                text = stringResource(R.string.filter_availability_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                FilterChip(
                                    selected = selectedAvailability == null,
                                    onClick = { viewModel.setAvailabilityFilter(null) },
                                    label = { Text(stringResource(R.string.filter_all)) },
                                    modifier = Modifier.testTag("filter_availability_all")
                                )
                                AssetAvailability.entries.forEach { avail ->
                                    FilterChip(
                                        selected = selectedAvailability == avail,
                                        onClick = { viewModel.setAvailabilityFilter(avail) },
                                        label = { Text(stringResource(avail.labelRes())) },
                                        modifier = Modifier.testTag("filter_availability_${avail.name}")
                                    )
                                }
                            }
                            // Original 1.x views, without altering the existing 60-day reminder policy.
                            Text(
                                text = stringResource(R.string.filter_warranty_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                listOf(InventoryWarrantyFilter.EXPIRED, InventoryWarrantyFilter.EXPIRING_30).forEach { filter ->
                                    FilterChip(
                                        selected = warrantyFilter == filter,
                                        onClick = {
                                            warrantyFilter = if (warrantyFilter == filter)
                                                InventoryWarrantyFilter.ALL else filter
                                        },
                                        label = {
                                            Text(
                                                stringResource(filter.labelRes, warrantyIds.forFilter(filter).size),
                                                modifier = Modifier.fillMaxWidth(),
                                                softWrap = true,
                                                maxLines = Int.MAX_VALUE
                                            )
                                        },
                                        modifier = Modifier.fillMaxWidth().widthIn(min = 48.dp).heightIn(min = 48.dp)
                                            .testTag("filter_warranty_${filter.name}")
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (assets.isEmpty()) {
                val hasScopedRecords = allWorkspaceAssets.any { it.isArchived == showArchived }
                val auditStatus = when (localAuditEvidence) {
                    LocalAuditEvidence.Loading -> R.string.filter_local_verification_loading
                    LocalAuditEvidence.Unavailable -> R.string.filter_local_verification_error
                    else -> null
                }
                val emptyTextRes = when {
                    auditStatus != null -> auditStatus
                    attentionFilter == InventoryAttentionFilter.NEVER_VERIFIED_LOCAL &&
                        neverVerifiedIds?.isEmpty() == true -> R.string.filter_local_verification_empty
                    hasScopedRecords -> R.string.empty_search_assets
                    showArchived -> R.string.empty_archived_assets
                    else -> R.string.empty_assets
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Inventory2,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                        )
                        Text(
                            text = stringResource(emptyTextRes),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.testTag(if (auditStatus != null) "audit_attention_status" else "empty_assets_text")
                        )
                    }
                }
            } else {
                // An attention-filter toggle is a different result set, not an item deletion.
                // Start that view at the top and dispose the old list's item animations rather
                // than carrying its disappearing cards into another view or modal composition.
                key(state.scope, state.generation, attentionFilter, inventorySort) {
                    LazyColumn(
                        modifier = Modifier
                            .widthIn(max = 600.dp)
                            .fillMaxWidth()
                            .weight(1f)
                            .testTag("asset_list"),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(top = 4.dp, bottom = 88.dp)
                    ) {
                        items(items = assets, key = { it.id }) { asset ->
                            AssetListItemCard(
                                asset = asset,
                                onClick = { onNavigateToDetail(asset.id) },
                                modifier = Modifier.animateItem()
                            )
                        }
                    }
                }
            }
        }
    }

    // Dialog is an independent window, not an item in the inventory's measured Column.
    // Its visibility now invalidates this screen-level branch rather than the list layout.
    if (showSavedViews) {
        key(state.scope, state.generation) {
            SavedViewsDialog(state, viewModel) {
                showSavedViews = false
                attentionFilter = InventoryAttentionFilter.ALL
            }
        }
    }
}

@Composable
private fun AssetListItemCard(
    asset: AssetEntity,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val category = AssetCategory.fromStorageKey(asset.category)
    val availability = AssetAvailability.fromStorageKey(asset.availability)
    val categoryIcon = when (category) {
        AssetCategory.LAPTOP -> Icons.Default.Laptop
        AssetCategory.DESKTOP -> Icons.Default.DesktopWindows
        AssetCategory.SERVER -> Icons.Default.Storage
        AssetCategory.MONITOR -> Icons.Default.Monitor
        AssetCategory.MOBILE -> Icons.Default.Smartphone
        AssetCategory.NETWORK -> Icons.Default.Router
        else -> Icons.Default.Inventory2
    }

    Card(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .testTag("asset_item_${asset.assetTag}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 76.dp)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    Icon(categoryIcon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "${asset.manufacturer} ${asset.model}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = asset.assetTag,
                    style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                    fontFamily = TrackoraMonoFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("asset_card_tag")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(category.labelRes()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    AvailabilityBadge(availability = availability, modifier = Modifier.testTag("asset_card_status"))
                }
                if (asset.isArchived) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.archived_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                if (asset.serialNumber.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = stringResource(R.string.serial_prefix),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = asset.serialNumber,
                            style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Ltr),
                            fontFamily = TrackoraMonoFontFamily,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f).testTag("asset_card_serial"),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (asset.location.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.LocationOn,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = asset.location,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("asset_card_location")
                        )
                    }
                }
            }
        }
    }
}
