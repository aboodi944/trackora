package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.*
import com.example.ui.AssetViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal val LocalLocationTransferRepository =
    staticCompositionLocalOf<LocationTransferRepository?> { null }

private data class TransferSelection(
    val asset: AssetEntity,
    val location: LocationEntity,
    val performedBy: String,
    val notes: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocationsScreen(viewModel: AssetViewModel, onBack: () -> Unit) {
    val inventory by viewModel.inventoryState.collectAsStateWithLifecycle()
    val scope = inventory.scope
    val generation = inventory.generation
    val context = LocalContext.current
    val injected = LocalLocationTransferRepository.current
    val repository = remember(context, injected) {
        injected ?: LocationTransferRepository(AppDatabase.getDatabase(context))
    }
    val locationFlow = remember(repository, scope) { repository.locations(scope) }
    val transferFlow = remember(repository, scope) { repository.transfers(scope) }
    val locations by locationFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val transfers by transferFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val coroutine = rememberCoroutineScope()

    var busy by remember(scope, generation) { mutableStateOf(false) }
    var error by remember(scope, generation) { mutableStateOf<Int?>(null) }
    var showArchived by remember(scope, generation) { mutableStateOf(false) }
    var query by remember(scope, generation) { mutableStateOf("") }
    var assetListLocation by remember(scope, generation) { mutableStateOf<LocationEntity?>(null) }
    var editing by remember(scope, generation) { mutableStateOf<LocationEntity?>(null) }
    var locationForm by remember(scope, generation) { mutableStateOf(false) }
    var locationName by remember(scope, generation) { mutableStateOf("") }
    var locationCode by remember(scope, generation) { mutableStateOf("") }
    var locationNotes by remember(scope, generation) { mutableStateOf("") }
    var archiveTarget by remember(scope, generation) { mutableStateOf<LocationEntity?>(null) }

    var transferForm by remember(scope, generation) { mutableStateOf(false) }
    var selectedAssetId by remember(scope, generation) { mutableStateOf<String?>(null) }
    var selectedLocationId by remember(scope, generation) { mutableStateOf<String?>(null) }
    var performedBy by remember(scope, generation) { mutableStateOf("") }
    var transferNotes by remember(scope, generation) { mutableStateOf("") }
    var transferConfirm by remember(scope, generation) { mutableStateOf<TransferSelection?>(null) }

    fun current(): Boolean = viewModel.inventoryState.value.let {
        it.scope == scope && it.generation == generation
    }
    fun run(block: suspend () -> Unit) {
        if (busy || !current()) return
        busy = true
        error = null
        coroutine.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (current()) error = R.string.locations_storage_error
            } finally {
                if (current()) busy = false
            }
        }
    }
    fun openLocation(location: LocationEntity?) {
        editing = location
        locationName = location?.name.orEmpty()
        locationCode = location?.code.orEmpty()
        locationNotes = location?.notes.orEmpty()
        error = null
        locationForm = true
    }
    fun openTransfer() {
        selectedAssetId = null
        selectedLocationId = null
        performedBy = ""
        transferNotes = ""
        error = null
        transferForm = true
    }

    val availableAssets = inventory.assets.filter {
        it.workspaceId == scope.id && !it.isArchived &&
            it.availability == AssetAvailability.AVAILABLE.storageKey
    }.sortedBy { it.assetTag.lowercase() }
    val activeLocations = locations.filter { !it.archived }
    val visibleLocations = locations.filter { location ->
        location.archived == showArchived && query.trim().let { value ->
            value.isBlank() || location.name.contains(value, ignoreCase = true) ||
                location.code.contains(value, ignoreCase = true) ||
                location.notes.contains(value, ignoreCase = true)
        }
    }

    BackHandler(enabled = busy) { }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.locations_title), fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !busy) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.locations_back))
                    }
                },
                actions = {
                    IconButton(
                        onClick = { openLocation(null) },
                        enabled = !busy,
                        modifier = Modifier.testTag("locations_add")
                    ) {
                        Icon(Icons.Default.Add, stringResource(R.string.locations_add))
                    }
                }
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).testTag("locations_screen"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text(
                    stringResource(R.string.locations_local_only),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    query,
                    { query = it.take(160) },
                    label = { Text(stringResource(R.string.locations_search)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("locations_search")
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { openTransfer() },
                    enabled = !busy && availableAssets.isNotEmpty() && activeLocations.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().testTag("locations_transfer")
                ) {
                    Text(stringResource(R.string.locations_transfer_asset))
                }
                if (availableAssets.isEmpty() || activeLocations.isEmpty()) {
                    Text(
                        stringResource(R.string.locations_transfer_requirements),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(it), color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("locations_error"))
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !showArchived,
                        onClick = { showArchived = false },
                        label = { Text(stringResource(R.string.locations_active)) }
                    )
                    FilterChip(
                        selected = showArchived,
                        onClick = { showArchived = true },
                        label = { Text(stringResource(R.string.locations_archived)) },
                        modifier = Modifier.testTag("locations_archived")
                    )
                }
            }

            if (visibleLocations.isEmpty()) {
                item {
                    Text(
                        stringResource(
                            if (query.isNotBlank()) R.string.locations_empty_search
                            else if (showArchived) R.string.locations_empty_archived
                            else R.string.locations_empty
                        ),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            items(visibleLocations, key = { it.id }) { location ->
                val assetsHere = inventory.assets.filter {
                    it.workspaceId == scope.id && !it.isArchived && it.location.trim() == location.name
                }
                val availableHere = assetsHere.count {
                    it.availability == AssetAvailability.AVAILABLE.storageKey
                }
                Card(
                    modifier = Modifier.fillMaxWidth().testTag("location_row_${location.id}"),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Default.LocationOn, null, tint = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f)) {
                                Text(location.name, style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold)
                                if (location.code.isNotBlank()) {
                                    Text(stringResource(R.string.locations_code_value, location.code),
                                        style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                        if (location.notes.isNotBlank()) {
                            Text(location.notes, style = MaterialTheme.typography.bodySmall)
                        }
                        Text(
                            stringResource(R.string.locations_asset_counts, assetsHere.size, availableHere),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("location_counts_${location.id}")
                        )
                        Text(
                            stringResource(
                                R.string.locations_transfer_count,
                                transfers.count { it.toLocationId == location.id }
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(
                                onClick = { assetListLocation = location },
                                enabled = !busy && assetsHere.isNotEmpty(),
                                modifier = Modifier.testTag("location_assets_${location.id}")
                            ) { Text(stringResource(R.string.locations_view_assets)) }
                            if (!location.archived) {
                                TextButton(
                                    onClick = { openLocation(location) },
                                    enabled = !busy,
                                    modifier = Modifier.testTag("location_edit_${location.id}")
                                ) { Text(stringResource(R.string.locations_edit)) }
                            }
                            TextButton(
                                onClick = { archiveTarget = location },
                                enabled = !busy,
                                modifier = Modifier.testTag("location_archive_${location.id}")
                            ) {
                                Text(stringResource(if (location.archived) R.string.locations_restore else R.string.locations_archive))
                            }
                        }
                    }
                }
            }

            item {
                HorizontalDivider()
                Text(
                    stringResource(R.string.locations_history),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
            if (transfers.isEmpty()) {
                item { Text(stringResource(R.string.locations_history_empty)) }
            } else {
                items(transfers, key = { it.id }) { event ->
                    Card(
                        modifier = Modifier.fillMaxWidth().testTag("transfer_row_${event.id}"),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(event.assetTag, fontWeight = FontWeight.SemiBold)
                            if (event.serialNumber.isNotBlank()) Text(event.serialNumber)
                            Text(stringResource(
                                R.string.locations_transfer_path,
                                event.fromLocationName.ifBlank { stringResource(R.string.locations_unassigned) },
                                event.toLocationName
                            ))
                            Text(stringResource(R.string.locations_transfer_by, event.performedBy),
                                style = MaterialTheme.typography.bodySmall)
                            if (event.notes.isNotBlank()) Text(event.notes, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }

    if (locationForm && current()) {
        AlertDialog(
            onDismissRequest = { if (!busy) locationForm = false },
            properties = DialogProperties(dismissOnClickOutside = false, dismissOnBackPress = !busy),
            title = { Text(stringResource(if (editing == null) R.string.locations_add else R.string.locations_edit)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        locationName, { if (it.length <= 120) locationName = it },
                        label = { Text(stringResource(R.string.locations_name)) },
                        enabled = !busy, singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("location_name")
                    )
                    OutlinedTextField(
                        locationCode, { if (it.length <= 40) locationCode = it },
                        label = { Text(stringResource(R.string.locations_code)) },
                        enabled = !busy, singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("location_code")
                    )
                    OutlinedTextField(
                        locationNotes, { if (it.length <= 500) locationNotes = it },
                        label = { Text(stringResource(R.string.locations_notes)) },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().testTag("location_notes")
                    )
                    error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        run {
                            val target = editing
                            when (val result = repository.saveLocation(
                                scope, target?.id, target?.revision,
                                LocationDraft(locationName, locationCode, locationNotes), ::current
                            )) {
                                is LocationResult.Saved -> if (current()) {
                                    locationForm = false
                                    editing = null
                                    showArchived = false
                                }
                                else -> if (current()) error = locationError(result)
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.testTag("location_save")
                ) { Text(stringResource(R.string.locations_save)) }
            },
            dismissButton = {
                TextButton(onClick = { locationForm = false; error = null }, enabled = !busy) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    archiveTarget?.takeIf { current() }?.let { location ->
        AlertDialog(
            onDismissRequest = { if (!busy) archiveTarget = null },
            title = { Text(stringResource(if (location.archived) R.string.locations_restore else R.string.locations_archive)) },
            text = {
                Text(stringResource(
                    if (location.archived) R.string.locations_restore_confirm else R.string.locations_archive_confirm,
                    location.name
                ))
            },
            confirmButton = {
                Button(
                    onClick = {
                        run {
                            val result = repository.setArchived(
                                scope, location.id, location.revision, !location.archived, ::current
                            )
                            if (current()) {
                                archiveTarget = null
                                error = if (result is LocationResult.Saved) null else locationError(result)
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.testTag("location_archive_confirm")
                ) {
                    Text(stringResource(if (location.archived) R.string.locations_restore else R.string.locations_archive))
                }
            },
            dismissButton = {
                TextButton(onClick = { archiveTarget = null }, enabled = !busy) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    if (transferForm && current()) {
        AlertDialog(
            onDismissRequest = { if (!busy) transferForm = false },
            properties = DialogProperties(dismissOnClickOutside = false, dismissOnBackPress = !busy),
            title = { Text(stringResource(R.string.locations_transfer_asset)) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).testTag("transfer_form"),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(stringResource(R.string.locations_choose_asset), fontWeight = FontWeight.SemiBold)
                    availableAssets.forEach { asset ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(enabled = !busy) { selectedAssetId = asset.id }
                                .testTag("transfer_asset_${asset.id}")
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selectedAssetId == asset.id, { selectedAssetId = asset.id }, enabled = !busy)
                            Column {
                                Text(asset.assetTag)
                                Text(asset.serialNumber.ifBlank { asset.model }, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    Text(stringResource(R.string.locations_choose_destination), fontWeight = FontWeight.SemiBold)
                    activeLocations.forEach { location ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(enabled = !busy) { selectedLocationId = location.id }
                                .testTag("transfer_location_${location.id}")
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selectedLocationId == location.id, { selectedLocationId = location.id }, enabled = !busy)
                            Text(if (location.code.isBlank()) location.name else "${location.name} · ${location.code}")
                        }
                    }
                    OutlinedTextField(
                        performedBy, { if (it.length <= 120) performedBy = it },
                        label = { Text(stringResource(R.string.locations_performed_by)) },
                        enabled = !busy, singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("transfer_performed_by")
                    )
                    OutlinedTextField(
                        transferNotes, { if (it.length <= 1000) transferNotes = it },
                        label = { Text(stringResource(R.string.locations_transfer_notes)) },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().testTag("transfer_notes")
                    )
                    error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val asset = availableAssets.firstOrNull { it.id == selectedAssetId }
                        val location = activeLocations.firstOrNull { it.id == selectedLocationId }
                        if (asset == null || location == null || performedBy.isBlank()) {
                            error = R.string.locations_error_invalid
                        } else {
                            transferConfirm = TransferSelection(asset, location, performedBy.trim(), transferNotes.trim())
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.testTag("transfer_review")
                ) { Text(stringResource(R.string.locations_review_transfer)) }
            },
            dismissButton = {
                TextButton(onClick = { transferForm = false; error = null }, enabled = !busy) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    transferConfirm?.takeIf { current() }?.let { selection ->
        AlertDialog(
            onDismissRequest = { if (!busy) transferConfirm = null },
            title = { Text(stringResource(R.string.locations_confirm_transfer)) },
            text = {
                Text(stringResource(
                    R.string.locations_confirm_transfer_message,
                    selection.asset.assetTag,
                    selection.location.name,
                    selection.performedBy
                ))
            },
            confirmButton = {
                Button(
                    onClick = {
                        run {
                            val result = repository.transfer(
                                scope, selection.asset.id, selection.asset.version,
                                selection.location.id, selection.location.revision,
                                selection.performedBy, selection.notes, ::current
                            )
                            if (current()) {
                                transferConfirm = null
                                if (result is TransferResult.Saved) {
                                    transferForm = false
                                    error = null
                                } else {
                                    error = transferError(result)
                                }
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.testTag("transfer_confirm")
                ) { Text(stringResource(R.string.locations_transfer)) }
            },
            dismissButton = {
                TextButton(onClick = { transferConfirm = null }, enabled = !busy) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
    assetListLocation?.takeIf { current() }?.let { location ->
        val roster = inventory.assets.filter {
            it.workspaceId == scope.id && !it.isArchived && it.location.trim() == location.name
        }.sortedBy { it.assetTag.lowercase() }
        AlertDialog(
            onDismissRequest = { assetListLocation = null },
            title = { Text(stringResource(R.string.locations_assets_title, location.name)) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).testTag("location_asset_roster"),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    roster.forEach { asset ->
                        Card(
                            Modifier.fillMaxWidth().testTag("location_asset_${asset.id}"),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    asset.assetTag,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.testTag("location_asset_tag_${asset.id}")
                                )
                                Text(
                                    asset.serialNumber.ifBlank { asset.model },
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.testTag("location_asset_serial_${asset.id}")
                                )
                                Text(
                                    stringResource(
                                        if (asset.availability == AssetAvailability.AVAILABLE.storageKey)
                                            R.string.status_available else R.string.locations_asset_not_available
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { assetListLocation = null },
                    modifier = Modifier.testTag("location_assets_close")
                ) { Text(stringResource(R.string.saved_views_close)) }
            }
        )
    }
}

private fun locationError(result: LocationResult): Int = when (result) {
    LocationResult.Invalid -> R.string.locations_error_invalid
    LocationResult.DuplicateName -> R.string.locations_error_duplicate_name
    LocationResult.DuplicateCode -> R.string.locations_error_duplicate_code
    LocationResult.NotFound -> R.string.locations_error_not_found
    LocationResult.Stale -> R.string.locations_error_stale
    LocationResult.InUse -> R.string.locations_error_in_use
    LocationResult.WorkspaceChanged -> R.string.locations_error_workspace
    is LocationResult.Saved -> R.string.locations_storage_error
}

private fun transferError(result: TransferResult): Int = when (result) {
    TransferResult.Invalid -> R.string.locations_error_invalid
    TransferResult.AssetUnavailable -> R.string.locations_error_asset_unavailable
    TransferResult.DestinationUnavailable -> R.string.locations_error_destination_unavailable
    TransferResult.CustodyLocked -> R.string.locations_error_custody
    TransferResult.Stale -> R.string.locations_error_stale
    TransferResult.AlreadyThere -> R.string.locations_error_already_there
    TransferResult.WorkspaceChanged -> R.string.locations_error_workspace
    is TransferResult.Saved -> R.string.locations_storage_error
}
