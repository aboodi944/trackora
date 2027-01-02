package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.AppDatabase
import com.example.data.AssetAvailability
import com.example.data.AssetCurrentCustody
import com.example.data.AssetCustodyHistoryEvent
import com.example.data.CustodyEvent
import com.example.data.LoanRepository
import com.example.data.LoanRules
import com.example.data.AssetCategory
import com.example.data.AssetWriteResult
import com.example.data.WorkspaceScope
import com.example.ui.AssetViewModel
import com.example.ui.WorkspaceInventoryState
import com.example.ui.components.AvailabilityBadge
import com.example.ui.components.labelRes
import com.example.ui.components.nameRes
import com.example.ui.theme.TrackoraMonoFontFamily
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssetDetailScreen(
    viewModel: AssetViewModel,
    assetId: String,
    onNavigateBack: () -> Unit,
    onNavigateToEdit: (String) -> Unit
) {
    val opened = remember(viewModel, assetId) { viewModel.inventoryState.value }
    val assetFlow = remember(viewModel, assetId) { viewModel.observeAsset(assetId) }
    val asset by assetFlow.collectAsStateWithLifecycle(initialValue = null)

    var showArchiveDialog by remember { mutableStateOf(false) }
    var conflictVersion by remember { mutableStateOf<Long?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.asset_details),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.size(48.dp).testTag("back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_navigate_back)
                        )
                    }
                },
                actions = {
                    if (asset != null) {
                        IconButton(
                            onClick = { onNavigateToEdit(assetId) },
                            // Material's IconButton clickable area is 40dp; its 48dp
                            // padding sits outside the merged button node. Size the
                            // button itself so the actual target is 48dp.
                            modifier = Modifier.size(48.dp).testTag("edit_asset_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = stringResource(R.string.edit_asset)
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        val currentAsset = asset
        if (currentAsset == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.error_asset_not_found),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            val category = AssetCategory.fromStorageKey(currentAsset.category)
            val availability = AssetAvailability.fromStorageKey(currentAsset.availability)
            val workspace = WorkspaceScope.fromId(currentAsset.workspaceId)

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .testTag("asset_detail_scroll")
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 600.dp)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AnimatedVisibility(visible = conflictVersion != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = stringResource(R.string.error_stale_version, conflictVersion ?: 0L),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    Card(
                        modifier = Modifier.fillMaxWidth().testTag("detail_identity_card"),
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            // Wallet-like identity: the long equipment title can use the
                            // full card width instead of competing with the tag icon.
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(16.dp),
                                            color = MaterialTheme.colorScheme.surface,
                                            modifier = Modifier.size(44.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Default.LocalOffer,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                        }
                                        Column(
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = MaterialTheme.colorScheme.surface,
                                                contentColor = MaterialTheme.colorScheme.onSurface
                                            ) {
                                                SelectionContainer {
                                                    Text(
                                                        text = currentAsset.assetTag,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                            .testTag("detail_asset_tag_value"),
                                                        style = MaterialTheme.typography.labelLarge.copy(textDirection = TextDirection.Ltr),
                                                        fontFamily = TrackoraMonoFontFamily,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }
                                            AvailabilityBadge(availability = availability, modifier = Modifier.testTag("detail_status_badge"))
                                        }
                                    }
                                    SelectionContainer {
                                        Text(
                                            text = "${currentAsset.manufacturer} ${currentAsset.model}",
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.testTag("detail_equipment_title").semantics { heading() }
                                        )
                                    }
                                }
                            }

                            // Prioritize the two facts typically needed while locating
                            // or identifying a device. Keep every value selectable.
                            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                val sideBySide = maxWidth >= 400.dp && LocalDensity.current.fontScale < 1.3f
                                val serialTile: @Composable (Modifier) -> Unit = { tileModifier ->
                                    AssetIdentityTile(
                                        label = stringResource(R.string.serial_number),
                                        value = currentAsset.serialNumber.ifEmpty { stringResource(R.string.not_specified) },
                                        identifier = currentAsset.serialNumber.isNotEmpty(),
                                        valueTag = "detail_serial_value",
                                        modifier = tileModifier.testTag("detail_serial_tile")
                                    )
                                }
                                val locationTile: @Composable (Modifier) -> Unit = { tileModifier ->
                                    AssetIdentityTile(
                                        label = stringResource(R.string.location),
                                        value = currentAsset.location.ifEmpty { stringResource(R.string.not_specified) },
                                        valueTag = "detail_location_value",
                                        modifier = tileModifier.testTag("detail_location_tile")
                                    )
                                }
                                if (sideBySide) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        serialTile(Modifier.weight(1f))
                                        locationTile(Modifier.weight(1f))
                                    }
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        serialTile(Modifier.fillMaxWidth())
                                        locationTile(Modifier.fillMaxWidth())
                                    }
                                }
                            }

                            Column(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AssetInfoField("manufacturer", stringResource(R.string.manufacturer), currentAsset.manufacturer)
                                AssetInfoField("model", stringResource(R.string.model), currentAsset.model)
                                AssetInfoField("category", stringResource(R.string.category), stringResource(category.labelRes()))
                            }
                        }
                    }

                    if (currentAsset.id == assetId && currentAsset.workspaceId == opened.scope.id) {
                        AssetCurrentCustodyCard(viewModel, opened, assetId)
                        AssetCustodyHistorySection(viewModel, opened, assetId)
                    }

                    // Group the actual operational actions before the administrative
                    // fields. These are the existing scoped controls, not new routes.
                    Surface(
                        modifier = Modifier.fillMaxWidth().testTag("detail_actions_group"),
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            LabelButton(currentAsset)
                            AssetTransferHistoryButton(viewModel, currentAsset)
                            AssetRepairsButton(viewModel, currentAsset)
                        }
                    }

                    Card(
                        modifier = Modifier.fillMaxWidth().testTag("detail_metadata_card"),
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.detail_record_metadata),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.semantics { heading() }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            DetailRow(
                                label = stringResource(R.string.workspace),
                                value = stringResource(workspace.nameRes())
                            )
                            DetailRow(
                                label = stringResource(R.string.detail_status_state),
                                value = stringResource(
                                    if (currentAsset.isArchived) R.string.state_archived_tombstone else R.string.state_active
                                ),
                                valueTag = "detail_archive_state"
                            )
                            DetailRow(
                                label = stringResource(R.string.detail_version),
                                value = stringResource(R.string.version_badge, currentAsset.version),
                                valueFontFamily = TrackoraMonoFontFamily,
                                valueTag = "detail_version_value"
                            )
                            DetailRow(
                                label = stringResource(R.string.detail_uuid),
                                value = currentAsset.id.take(18) + "…",
                                valueFontFamily = TrackoraMonoFontFamily
                            )
                        }
                    }

                    AssetFinancialsCard(viewModel, currentAsset)
                    AssetSpecsCard(viewModel, currentAsset)
                    OutlinedButton(
                        onClick = { showArchiveDialog = true },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = if (currentAsset.isArchived) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        ),
                        border = BorderStroke(
                            1.dp,
                            if (currentAsset.isArchived) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("archive_asset_button")
                    ) {
                        Icon(
                            imageVector = if (currentAsset.isArchived) Icons.Default.Restore else Icons.Default.Archive,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(
                                if (currentAsset.isArchived) R.string.unarchive else R.string.archive
                            ),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }

    val formSessionGeneration = remember { viewModel.inventoryState.value.generation }

    val dialogAsset = asset
    if (showArchiveDialog && dialogAsset != null) {
        val archiving = !dialogAsset.isArchived
        AlertDialog(
            onDismissRequest = { showArchiveDialog = false },
            title = {
                Text(
                    text = stringResource(
                        if (archiving) R.string.confirm_archive_title else R.string.confirm_restore_title
                    )
                )
            },
            text = {
                Text(
                    text = stringResource(
                        if (archiving) R.string.confirm_archive_message else R.string.confirm_restore_message,
                        dialogAsset.assetTag
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.setArchived(
                            assetId = dialogAsset.id,
                            expectedVersion = dialogAsset.version,
                            formSessionGeneration = formSessionGeneration,
                            archive = archiving
                        ) { result ->
                            showArchiveDialog = false
                            when (result) {
                                is AssetWriteResult.Success -> {
                                    conflictVersion = null
                                    onNavigateBack()
                                }
                                is AssetWriteResult.StaleVersion -> {
                                    conflictVersion = result.currentVersion
                                }
                                else -> Unit
                            }
                        }
                    },
                    modifier = Modifier.testTag("confirm_archive_button")
                ) {
                    Text(
                        text = stringResource(
                            if (archiving) R.string.confirm_archive_action else R.string.confirm_restore_action
                        ),
                        color = if (archiving) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showArchiveDialog = false },
                    modifier = Modifier.testTag("cancel_archive_button")
                ) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

@Composable
private fun AssetCurrentCustodyCard(
    viewModel: AssetViewModel,
    opened: WorkspaceInventoryState,
    assetId: String
) {
    val inventory by viewModel.inventoryState.collectAsStateWithLifecycle()
    if (inventory.scope != opened.scope || inventory.generation != opened.generation ||
        !viewModel.isStillOpen(opened)) return

    val context = LocalContext.current
    val injected = LocalLoanRepository.current
    val repository = remember(injected, context) { injected ?: LoanRepository(AppDatabase.getDatabase(context)) }

    // A changed generation or asset must discard the old collected value, including A → B → A.
    key(repository, opened.scope, opened.generation, assetId) {
        val flow = remember {
            repository.assetCurrentCustody(opened.scope, assetId)
                .map { Result.success(it) }
                .catch { emit(Result.failure(it)) }
        }
        val snapshot by flow.collectAsStateWithLifecycle(initialValue = null)
        val rows = snapshot?.getOrNull()
        val row = rows?.singleOrNull()?.takeIf {
            it.workspaceId == opened.scope.id && it.assetId == assetId
        }
        val name = row?.personName?.takeIf { it.isNotBlank() }
        if (viewModel.isStillOpen(opened)) {
            Card(
                modifier = Modifier.fillMaxWidth().testTag("detail_custody_card"),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        stringResource(R.string.detail_custody_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.fillMaxWidth().semantics { heading() }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    if (name == null || row == null) {
                        val message = when {
                            snapshot == null -> R.string.detail_custody_loading
                            rows == null -> R.string.detail_custody_unavailable
                            rows.isEmpty() -> R.string.detail_custody_none
                            else -> R.string.detail_custody_incomplete
                        }
                        Text(stringResource(message), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().testTag("detail_custody_message"))
                    } else {
                        AssetInfoField("custodian", stringResource(R.string.detail_custody_person), name)
                        row.employeeId?.takeIf { it.isNotBlank() }?.let {
                            AssetInfoField("custodian_employee", stringResource(R.string.people_id), it, identifier = true)
                        }
                        AssetCustodyReturnDate(row)
                    }
                }
            }
        }
    }
}

@Composable
private fun AssetCustodyHistorySection(
    viewModel: AssetViewModel,
    opened: WorkspaceInventoryState,
    assetId: String
) {
    val state by viewModel.inventoryState.collectAsStateWithLifecycle()
    if (state.scope != opened.scope || state.generation != opened.generation ||
        !viewModel.isStillOpen(opened)) return
    val context = LocalContext.current
    val injected = LocalLoanRepository.current
    val repository = remember(injected, context) { injected ?: LoanRepository(AppDatabase.getDatabase(context)) }
    key(repository, opened.scope, opened.generation, assetId) {
        var expanded by remember { mutableStateOf(false) }
        OutlinedButton(
            onClick = { if (viewModel.isStillOpen(opened)) expanded = !expanded },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("detail_custody_history_toggle")
        ) {
            Text(stringResource(if (expanded) R.string.detail_history_hide else R.string.detail_history_show),
                textAlign = TextAlign.Center)
        }
        // No history collection or retained snapshot when collapsed.
        if (expanded && viewModel.isStillOpen(opened)) {
            val flow = remember { repository.assetCustodyHistory(opened.scope, assetId) }
            AssetCustodyHistoryRecords(opened.scope, assetId, flow) { viewModel.isStillOpen(opened) }
        }
    }
}

/** Bounded display, shared by the scoped detail and synthetic flow-state tests. */
@Composable
internal fun AssetCustodyHistoryRecords(
    scope: WorkspaceScope,
    assetId: String,
    history: Flow<List<AssetCustodyHistoryEvent>>,
    isCurrent: () -> Boolean
) {
    key(scope, assetId, history) {
        val flow = remember(history) { history.map { Result.success(it) }.catch { emit(Result.failure(it)) } }
        val snapshot by flow.collectAsStateWithLifecycle(initialValue = null)
        if (isCurrent()) {
            val rows = snapshot?.getOrNull()
            val valid = rows != null && rows.size <= 21 &&
                rows.all { it.workspaceId == scope.id && it.assetId == assetId } &&
                rows.map { it.id }.distinct().size == rows.size
            Card(
                modifier = Modifier.fillMaxWidth().testTag("detail_custody_history_card"),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (snapshot == null || !valid || rows.isNullOrEmpty()) {
                        val message = when {
                            snapshot == null -> R.string.detail_history_loading
                            !valid -> R.string.detail_history_error
                            else -> R.string.detail_history_empty
                        }
                        Text(stringResource(message), modifier = Modifier.fillMaxWidth().testTag("detail_history_message"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    } else {
                        if (rows.size > 20) {
                            Text(stringResource(R.string.detail_history_truncated),
                                modifier = Modifier.fillMaxWidth().testTag("detail_history_truncated"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                        for ((index, event) in rows.take(20).withIndex()) {
                            key(event.id) {
                                if (index != 0) HorizontalDivider()
                                AssetCustodyHistoryRow(event)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AssetCustodyHistoryRow(event: AssetCustodyHistoryEvent) {
    val locale = LocalConfiguration.current.locales[0]
    val recorded = remember(event.createdAt, locale) {
        if (event.createdAt > 0L) DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale)
            .format(Date(event.createdAt)) else null
    }
    val field = "history_${event.id}"
    Column(Modifier.fillMaxWidth().testTag("detail_${field}_event"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(when (event.kind) {
            CustodyEvent.ASSIGN -> R.string.detail_history_handover
            CustodyEvent.RETURN -> R.string.detail_history_return
            else -> R.string.detail_history_unknown_kind
        }), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.fillMaxWidth().semantics { heading() }.testTag("detail_${field}_kind"))
        Text(if (recorded != null) stringResource(R.string.locations_transfer_recorded_at, recorded)
            else stringResource(R.string.detail_history_unknown_date),
            modifier = Modifier.fillMaxWidth().testTag("detail_${field}_date"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (event.personName.isNotBlank()) AssetInfoField("${field}_person",
            stringResource(R.string.detail_custody_person), event.personName)
        if (event.employeeId.isNotBlank()) AssetInfoField("${field}_employee",
            stringResource(R.string.people_id), event.employeeId, identifier = true)
        if (event.condition.isNotBlank()) AssetInfoField("${field}_condition",
            stringResource(R.string.detail_history_condition), event.condition)
        if (event.notes.isNotBlank()) AssetInfoField("${field}_notes", stringResource(R.string.custody_notes), event.notes)
    }
}

@Composable
private fun AssetCustodyReturnDate(row: AssetCurrentCustody) {
    val due = row.dueDate
    if (due == null) {
        Text(stringResource(R.string.loans_no_date), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().testTag("detail_custody_due_status"))
        return
    }
    val days = row.returnDays(inventoryAttentionToday())
    if (days == null) {
        Text(stringResource(R.string.detail_custody_invalid_due), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().testTag("detail_custody_due_status"))
        return
    }
    AssetInfoField("custody_due", stringResource(R.string.detail_custody_due), due, identifier = true)
    val status = when {
        days < 0 -> stringResource(R.string.loans_overdue_by, (-days).toInt())
        days == 0L -> stringResource(R.string.loans_due_today)
        else -> stringResource(R.string.loans_days_left, days.toInt())
    }
    Text(status,
        color = when {
            days < 0L -> MaterialTheme.colorScheme.error
            days <= LoanRules.DUE_SOON_DAYS -> MaterialTheme.colorScheme.tertiary
            else -> MaterialTheme.colorScheme.primary
        },
        fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.fillMaxWidth().testTag("detail_custody_due_status"))
}

@Composable
private fun AssetIdentityTile(
    label: String,
    value: String,
    valueTag: String,
    modifier: Modifier = Modifier,
    identifier: Boolean = false
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            SelectionContainer {
                Text(
                    text = value,
                    style = if (identifier) MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr)
                        else MaterialTheme.typography.bodyLarge,
                    fontFamily = if (identifier) TrackoraMonoFontFamily else null,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth().testTag(valueTag)
                )
            }
        }
    }
}

@Composable
private fun AssetInfoField(
    field: String,
    label: String,
    value: String,
    identifier: Boolean = false
) {
    // Keep label and selectable value in natural-height, full-width blocks.
    // Do not distribute width using parent-data weights on selection containers.
    Column(
        modifier = Modifier.fillMaxWidth().testTag("detail_${field}_field"),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().testTag("detail_${field}_label")
        )
        SelectionContainer {
            Text(
                text = value,
                style = if (identifier) MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr)
                    else MaterialTheme.typography.bodyMedium,
                fontFamily = if (identifier) TrackoraMonoFontFamily else null,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth().testTag("detail_${field}_value")
            )
        }
    }
}

@Composable
fun DetailRow(
    label: String,
    value: String,
    valueFontFamily: FontFamily? = null,
    valueTag: String? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = valueFontFamily,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            modifier = if (valueTag != null) Modifier.testTag(valueTag) else Modifier
        )
    }
}
