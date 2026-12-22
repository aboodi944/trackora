package com.example.ui.screens

import com.example.ui.SoundFeedback
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.example.data.AuditComparison
import com.example.data.AuditDatabase
import com.example.data.AuditDraft
import com.example.data.AuditEngine
import com.example.data.AuditFinishResult
import com.example.data.AuditReport
import com.example.data.AuditRepository
import com.example.data.AuditScanStatus
import com.example.data.AuditWorkspace
import com.example.ui.AssetViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

internal val LocalAuditRepository = staticCompositionLocalOf<AuditRepository?> { null }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuditsScreen(viewModel: AssetViewModel) {
    val state by viewModel.inventoryState.collectAsStateWithLifecycle()
    val openedScope = state.scope
    val generation = state.generation
    val context = LocalContext.current
    val injected = LocalAuditRepository.current
    val repository = remember(context, injected) { injected ?: AuditRepository(AuditDatabase.get(context)) }
    val scanner = LocalAssetScanner.current
    val coroutine = rememberCoroutineScope()
    var snapshot by remember(openedScope, generation) { mutableStateOf<AuditWorkspace?>(null) }
    var busy by remember(openedScope, generation) { mutableStateOf(true) }
    var error by remember(openedScope, generation) { mutableStateOf<Int?>(null) }
    var chosenLocation by remember(openedScope, generation) { mutableStateOf<String?>(null) }
    var input by remember(openedScope, generation) { mutableStateOf("") }
    var lastScan by remember(openedScope, generation) { mutableStateOf<AuditScanStatus?>(null) }
    var confirmReport by remember(openedScope, generation) { mutableStateOf<AuditReport?>(null) }
    var confirmDiscard by remember(openedScope, generation) { mutableStateOf(false) }
    var displayedReport by remember(openedScope, generation) { mutableStateOf<AuditReport?>(null) }
    var comparison by remember(openedScope, generation) { mutableStateOf<AuditComparison?>(null) }

    fun isCurrent(): Boolean {
        val latest = viewModel.inventoryState.value
        return latest.scope == openedScope && latest.generation == generation
    }
    fun liveAssets() = viewModel.inventoryState.value.takeIf { isCurrent() }?.assets ?: emptyList()

    suspend fun reload() {
        repository.load(openedScope, ::isCurrent)?.let { if (isCurrent()) snapshot = it }
    }
    fun operate(block: suspend () -> Unit) {
        if (busy || !isCurrent()) return
        busy = true
        error = null
        coroutine.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (isCurrent()) error = R.string.audit_storage_error
            } finally {
                if (isCurrent()) busy = false
            }
        }
    }

    LaunchedEffect(openedScope, generation) {
        try {
            reload()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (isCurrent()) error = R.string.audit_storage_error
        } finally {
            if (isCurrent()) busy = false
        }
    }

    suspend fun applyScan(id: String, code: String) {
        val result = repository.scan(openedScope, id, code, ::liveAssets, ::isCurrent) ?: return
        if (!isCurrent()) return
        snapshot = snapshot?.copy(draft = result.draft)
        lastScan = result.status
        when (result.status) {
            AuditScanStatus.VERIFIED, AuditScanStatus.ALREADY_VERIFIED -> SoundFeedback.play(context, SoundFeedback.Cue.SCAN)
            AuditScanStatus.INVALID -> Unit
            else -> SoundFeedback.play(context, SoundFeedback.Cue.WARNING)
        }
        if (result.status != AuditScanStatus.INVALID) input = ""
    }

    val activeDraft = snapshot?.draft
    val activeAssets = state.assets.filter { it.workspaceId == openedScope.id && !it.isArchived }
    val locations = activeAssets.map { it.location }.distinct().sorted()
    val liveReview = remember(activeDraft, state.assets) {
        activeDraft?.let { AuditEngine.review(openedScope, it, state.assets, maxOf(System.currentTimeMillis(), it.startedAt)) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.nav_audits), fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }, containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).testTag("audit_screen"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            item {
                Text(stringResource(R.string.audit_local_notice),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp))
            }
            error?.let { message ->
                item {
                    Text(stringResource(message), color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp).testTag("audit_error"))
                }
            }

            if (snapshot == null) {
                item {
                    if (busy) Text(stringResource(R.string.audit_loading))
                    else Button(onClick = { operate { reload() } }) { Text(stringResource(R.string.audit_retry)) }
                }
            } else if (activeDraft == null) {
                item {
                    AuditCard {
                        Text(stringResource(R.string.audit_new), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.audit_choose_location), style = MaterialTheme.typography.bodyMedium)
                        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = chosenLocation == null, onClick = { chosenLocation = null },
                                label = { Text(stringResource(R.string.audit_all_locations)) }, modifier = Modifier.testTag("audit_location_all"))
                            locations.forEach { location ->
                                FilterChip(selected = chosenLocation == location, onClick = { chosenLocation = location },
                                    label = { Text(location.ifBlank { stringResource(R.string.audit_unassigned_location) }) },
                                    modifier = Modifier.testTag("audit_location_${location}"))
                            }
                        }
                        val count = activeAssets.count { chosenLocation == null || it.location == chosenLocation }
                        Text(stringResource(R.string.audit_expected_count, count), style = MaterialTheme.typography.bodyMedium)
                        if (count == 0) Text(stringResource(R.string.audit_no_assets), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(
                            onClick = {
                                val location = chosenLocation
                                operate {
                                    repository.begin(openedScope, location, System.currentTimeMillis(), ::isCurrent)
                                    if (isCurrent()) { lastScan = null; input = ""; reload() }
                                }
                            },
                            enabled = !busy && count > 0,
                            shape = CircleShape, modifier = Modifier.fillMaxWidth().testTag("audit_start_button")
                        ) { Text(stringResource(R.string.audit_start)) }
                    }
                }
            } else if (liveReview != null) {
                item {
                    AuditCard {
                        Text(locationLabel(activeDraft.location), style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold)
                        AuditTotals(liveReview)
                        Text(stringResource(R.string.audit_draft_saved), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = input, onValueChange = { if (it.length <= 128) input = it },
                                label = { Text(stringResource(R.string.audit_enter_code)) }, singleLine = true,
                                enabled = !busy, modifier = Modifier.weight(1f).testTag("audit_code_input")
                            )
                            FilledTonalButton(onClick = {
                                val id = activeDraft.id
                                operate {
                                    val code = try { scanner(context) } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        if (isCurrent()) error = R.string.scan_unavailable
                                        null
                                    }
                                    if (code != null && isCurrent()) applyScan(id, code)
                                }
                            }, enabled = !busy, modifier = Modifier.testTag("audit_camera_button")) {
                                Icon(Icons.Default.QrCodeScanner, contentDescription = stringResource(R.string.scan_to_find))
                            }
                        }
                        Button(
                            onClick = { val text = input; operate { applyScan(activeDraft.id, text) } },
                            enabled = !busy && input.isNotBlank(),
                            modifier = Modifier.fillMaxWidth().testTag("audit_verify_button")
                        ) { Text(stringResource(R.string.audit_verify)) }
                        lastScan?.let { scan ->
                            val success = scan == AuditScanStatus.VERIFIED || scan == AuditScanStatus.ALREADY_VERIFIED
                            Text(stringResource(scan.messageRes()),
                                color = if (success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                modifier = Modifier.testTag("audit_scan_status"))
                        }
                        if (activeDraft.mismatches.isNotEmpty() || activeDraft.unknownCodes.isNotEmpty()) {
                            Text(stringResource(R.string.audit_mismatch_count, activeDraft.mismatches.size))
                            Text(stringResource(R.string.audit_unknown_count, activeDraft.unknownCodes.size))
                        }
                        HorizontalDivider()
                        Button(
                            onClick = { confirmReport = liveReview }, enabled = !busy,
                            modifier = Modifier.fillMaxWidth().testTag("audit_review_button")
                        ) { Text(stringResource(R.string.audit_review)) }
                        TextButton(onClick = { confirmDiscard = true }, enabled = !busy, modifier = Modifier.testTag("audit_discard_button")) {
                            Text(stringResource(R.string.audit_discard), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
                if (activeDraft.mismatches.isNotEmpty()) {
                    item { Text(stringResource(R.string.audit_mismatch_count, activeDraft.mismatches.size),
                        style = MaterialTheme.typography.titleMedium, modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp)) }
                    items(activeDraft.mismatches, key = { "active_mismatch_${it.assetId}" }) { mismatch ->
                        Text("${mismatch.tag} · ${mismatch.observedLocation.ifBlank { stringResource(R.string.audit_unassigned_location) }}",
                            modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp), color = MaterialTheme.colorScheme.error)
                    }
                }
                if (activeDraft.unknownCodes.isNotEmpty()) {
                    item { Text(stringResource(R.string.audit_unknown_count, activeDraft.unknownCodes.size),
                        style = MaterialTheme.typography.titleMedium, modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp)) }
                    items(activeDraft.unknownCodes, key = { "active_unknown_$it" }) { code ->
                        Text(code, modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp), color = MaterialTheme.colorScheme.error)
                    }
                }
                item {
                    Text(stringResource(R.string.audit_expected_items), style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold, modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp))
                }
                items(liveReview.expected, key = { "expected_${it.assetId}" }) { item ->
                    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp)) {
                        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(item.tag, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
                            if (item.verified) Text(stringResource(R.string.audit_verified), color = MaterialTheme.colorScheme.primary)
                            else TextButton(onClick = { operate { applyScan(activeDraft.id, item.tag) } }, enabled = !busy,
                                modifier = Modifier.testTag("audit_verify_${item.tag}")) {
                                Text(stringResource(R.string.audit_verify))
                            }
                        }
                    }
                }
            }

            snapshot?.let { loaded ->
                item {
                    Text(stringResource(R.string.audit_history), style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold, modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp))
                }
                if (loaded.history.isEmpty()) item {
                    Text(stringResource(R.string.audit_history_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(loaded.history, key = { "history_${it.id}" }) { entry ->
                    Surface(
                        onClick = {
                            operate {
                                val report = repository.report(openedScope, entry.id, ::isCurrent) ?: return@operate
                                val older = loaded.history.firstOrNull { it.id != entry.id && it.location == entry.location && it.completedAt < entry.completedAt }
                                val previous = older?.let { repository.report(openedScope, it.id, ::isCurrent) }
                                if (isCurrent()) {
                                    comparison = previous?.let { AuditEngine.compare(report, it) }
                                    displayedReport = report
                                }
                            }
                        }, enabled = !busy, shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp).testTag("audit_history_${entry.id}")
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(locationLabel(entry.location), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(DateFormat.getDateTimeInstance().format(Date(entry.completedAt)),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(stringResource(R.string.audit_history_counts, entry.verifiedCount, entry.expectedCount, entry.missingCount))
                        }
                    }
                }
            }
        }
    }

    confirmReport?.let { review ->
        AlertDialog(
            onDismissRequest = { if (!busy) confirmReport = null },
            title = { Text(stringResource(R.string.audit_review)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AuditTotals(review)
                    Text(stringResource(R.string.audit_review_hint))
                    error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(enabled = !busy, onClick = {
                    operate {
                        when (val result = repository.finish(openedScope, review, maxOf(System.currentTimeMillis(), review.startedAt), ::liveAssets, ::isCurrent)) {
                            is AuditFinishResult.Completed -> {
                                confirmReport = null
                                comparison = null
                                displayedReport = result.report
                                lastScan = null
                                input = ""
                                reload()
                            }
                            is AuditFinishResult.Changed -> {
                                confirmReport = result.review
                                error = R.string.audit_review_changed
                                reload()
                            }
                            AuditFinishResult.Unavailable -> {
                                confirmReport = null
                                error = R.string.audit_storage_error
                                reload()
                            }
                        }
                    }
                }, modifier = Modifier.testTag("audit_complete_button")) { Text(stringResource(R.string.audit_complete)) }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { confirmReport = null }) { Text(stringResource(R.string.scan_cancel)) } }
        )
    }

    if (confirmDiscard && activeDraft != null) {
        AlertDialog(
            onDismissRequest = { if (!busy) confirmDiscard = false },
            title = { Text(stringResource(R.string.audit_discard)) },
            text = { Text(stringResource(R.string.audit_discard_hint)) },
            confirmButton = {
                Button(enabled = !busy, onClick = {
                    operate {
                        if (repository.discard(openedScope, activeDraft.id, ::isCurrent)) {
                            input = ""
                            lastScan = null
                            confirmDiscard = false
                            reload()
                        } else error = R.string.audit_storage_error
                    }
                }, modifier = Modifier.testTag("audit_confirm_discard")) { Text(stringResource(R.string.audit_discard)) }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { confirmDiscard = false }) { Text(stringResource(R.string.scan_cancel)) } }
        )
    }

    displayedReport?.let { report ->
        AuditReportDialog(report, comparison) { displayedReport = null; comparison = null }
    }
}

@Composable private fun locationLabel(location: String?): String =
    if (location == null) stringResource(R.string.audit_all_locations)
    else if (location.isBlank()) stringResource(R.string.audit_unassigned_location) else location

@Composable private fun AuditCard(content: @Composable () -> Unit) {
    Card(shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}

@Composable private fun AuditTotals(report: AuditReport) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(R.string.audit_expected_items to report.expected.size, R.string.audit_verified to report.verifiedCount,
            R.string.audit_missing to report.missingCount).forEach { (label, count) ->
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.weight(1f)) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(label), style = MaterialTheme.typography.labelSmall)
                    Text(count.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

private fun AuditScanStatus.messageRes() = when (this) {
    AuditScanStatus.VERIFIED -> R.string.audit_scanned
    AuditScanStatus.ALREADY_VERIFIED -> R.string.audit_duplicate
    AuditScanStatus.LOCATION_MISMATCH -> R.string.audit_mismatch
    AuditScanStatus.UNKNOWN -> R.string.audit_unknown
    AuditScanStatus.AMBIGUOUS -> R.string.scan_multiple_matches
    AuditScanStatus.INVALID -> R.string.scan_invalid
    AuditScanStatus.WRONG_SCOPE -> R.string.audit_storage_error
}

@Composable
private fun AuditReportDialog(report: AuditReport, comparison: AuditComparison?, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, modifier = Modifier.testTag("audit_report_dialog"),
        title = { Text(stringResource(R.string.audit_report)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Text(locationLabel(report.location), fontWeight = FontWeight.SemiBold); AuditTotals(report) }
                item { Text(DateFormat.getDateTimeInstance().format(Date(report.completedAt)), style = MaterialTheme.typography.bodySmall) }
                comparison?.let { c ->
                    item {
                        Text(stringResource(R.string.audit_comparison), fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.audit_comparison_counts, c.foundAgain.size, c.stillUnverified.size,
                            c.newlyUnverified.size, c.addedToScope.size, c.leftScope.size))
                    }
                }
                items(report.expected, key = { "report_${it.assetId}" }) { item ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(item.tag, modifier = Modifier.weight(1f))
                        Text(stringResource(if (item.verified) R.string.audit_verified else R.string.audit_missing),
                            color = if (item.verified) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    }
                }
                item { Text(stringResource(R.string.audit_mismatch_count, report.mismatches.size), fontWeight = FontWeight.SemiBold) }
                items(report.mismatches, key = { "mismatch_${it.assetId}" }) { Text("${it.tag} · ${it.observedLocation}") }
                item { Text(stringResource(R.string.audit_unknown_count, report.unknownCodes.size), fontWeight = FontWeight.SemiBold) }
                items(report.unknownCodes, key = { "unknown_$it" }) { Text(it) }
            }
        }, confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.saved_views_close)) } })
}
