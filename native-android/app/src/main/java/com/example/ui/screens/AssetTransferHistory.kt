package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.AppDatabase
import com.example.data.AssetEntity
import com.example.data.AssetTransferEvent
import com.example.data.LocationTransferRepository
import com.example.data.recordCode
import com.example.ui.AssetViewModel
import kotlinx.coroutines.CancellationException
import java.text.DateFormat
import java.util.Date

@Composable
internal fun TransferRecordContent(event: AssetTransferEvent) {
    val recordedDate = remember(event.createdAt) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(event.createdAt))
    }
    val reference = remember(event) { event.recordCode() }
    Text(event.assetTag, fontWeight = FontWeight.SemiBold)
    if (event.serialNumber.isNotBlank()) Text(event.serialNumber)
    Text(stringResource(
        R.string.locations_transfer_path,
        event.fromLocationName.ifBlank { stringResource(R.string.locations_unassigned) },
        event.toLocationName
    ))
    Text(stringResource(R.string.locations_transfer_by, event.performedBy),
        style = MaterialTheme.typography.bodySmall)
    Text(stringResource(R.string.locations_transfer_recorded_at, recordedDate),
        style = MaterialTheme.typography.bodySmall)
    Text(stringResource(R.string.locations_transfer_reference, reference),
        fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.testTag("transfer_reference_${event.id}"))
    Text(stringResource(R.string.locations_transfer_versions, event.baseAssetVersion, event.targetAssetVersion),
        style = MaterialTheme.typography.bodySmall)
    if (event.notes.isNotBlank()) Text(event.notes, style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun AssetTransferHistoryButton(viewModel: AssetViewModel, asset: AssetEntity) {
    val state by viewModel.inventoryState.collectAsStateWithLifecycle()
    val opened = remember(asset.workspaceId, asset.id) { viewModel.inventoryState.value }
    fun isCurrent(): Boolean = viewModel.inventoryState.value.let {
        it.scope == opened.scope && it.generation == opened.generation && asset.workspaceId == it.scope.id
    }
    // Fail closed even before the destination navigation is reset.
    if (state.scope != opened.scope || state.generation != opened.generation || !isCurrent()) return

    var show by remember(opened.scope, opened.generation, asset.id) { mutableStateOf(false) }
    var events by remember(opened.scope, opened.generation, asset.id) { mutableStateOf<List<AssetTransferEvent>?>(null) }
    var failed by remember(opened.scope, opened.generation, asset.id) { mutableStateOf(false) }
    val context = LocalContext.current
    val injected = LocalLocationTransferRepository.current

    OutlinedButton(onClick = {
        if (isCurrent()) {
            events = null
            failed = false
            show = true
        }
    }, modifier = Modifier.fillMaxWidth().testTag("asset_transfer_history_button")) {
        Text(stringResource(R.string.locations_asset_history_title))
    }

    if (show) {
        LaunchedEffect(opened.scope, opened.generation, asset.id) {
            try {
                val repository = injected ?: LocationTransferRepository(AppDatabase.getDatabase(context))
                val rows = repository.transferHistory(opened.scope, asset.id, ::isCurrent)
                if (isCurrent()) {
                    if (rows == null || rows.any { it.workspaceId != opened.scope.id || it.assetId != asset.id }) {
                        failed = true
                    } else {
                        events = rows
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (isCurrent()) failed = true
            }
        }
        AlertDialog(
            onDismissRequest = { show = false },
            title = { Text(stringResource(R.string.locations_asset_history_title)) },
            text = {
                LazyColumn(
                    Modifier.heightIn(max = 420.dp).testTag("asset_transfer_history_dialog"),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        Text(stringResource(R.string.locations_asset_history_local),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val rows = events
                    when {
                        failed -> item { Text(stringResource(R.string.locations_storage_error),
                            color = MaterialTheme.colorScheme.error) }
                        rows == null -> item { Text(stringResource(R.string.locations_history_loading)) }
                        rows.isEmpty() -> item { Text(stringResource(R.string.locations_asset_history_empty)) }
                        else -> items(rows, key = { it.id }) { event ->
                            HorizontalDivider()
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.testTag("asset_transfer_event_${event.id}")) {
                                TransferRecordContent(event)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { show = false },
                    modifier = Modifier.testTag("asset_transfer_history_close")) {
                    Text(stringResource(R.string.locations_history_close))
                }
            }
        )
    }
}
