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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.WorkspaceCurrency
import com.example.data.AppDatabase
import com.example.data.LicenseCategory
import com.example.data.LicenseDraft
import com.example.data.LicenseError
import com.example.data.LicenseRepository
import com.example.data.LicenseResult
import com.example.data.LicenseRules
import com.example.data.RenewalState
import com.example.data.RepairRules
import com.example.data.SoftwareLicense
import com.example.ui.AssetViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.abs

internal val LocalLicenseRepository = staticCompositionLocalOf<LicenseRepository?> { null }

/** Supplies "today" (yyyy-MM-dd) so renewal states are testable. */
internal val LocalLicenseToday = staticCompositionLocalOf<(() -> String)?> { null }

internal fun licenseCategoryLabel(category: LicenseCategory): Int = when (category) {
    LicenseCategory.PRODUCTIVITY -> R.string.licenses_category_productivity
    LicenseCategory.SECURITY -> R.string.licenses_category_security
    LicenseCategory.DEVOPS -> R.string.licenses_category_devops
    LicenseCategory.DESIGN -> R.string.licenses_category_design
    LicenseCategory.INFRASTRUCTURE -> R.string.licenses_category_infrastructure
}

internal fun licenseMessage(result: LicenseResult): Int = when (result) {
    is LicenseResult.Saved -> R.string.licenses_saved
    is LicenseResult.Invalid -> when (result.error) {
        LicenseError.NAME_REQUIRED -> R.string.licenses_error_name
        LicenseError.CATEGORY_REQUIRED -> R.string.licenses_error_category
        LicenseError.TOTAL_SEATS -> R.string.licenses_error_total
        LicenseError.USED_SEATS -> R.string.licenses_error_used
        LicenseError.COST -> R.string.licenses_error_cost
        LicenseError.RENEWAL_DATE -> R.string.licenses_error_date
        LicenseError.TOO_LONG -> R.string.licenses_error_long
    }
    LicenseResult.NotFound, LicenseResult.Stale -> R.string.licenses_error_stale
    LicenseResult.WorkspaceChanged -> R.string.licenses_error_workspace
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicensesScreen(viewModel: AssetViewModel, onBack: () -> Unit) {
    val inventory by viewModel.inventoryState.collectAsStateWithLifecycle()
    val scope = inventory.scope
    val generation = inventory.generation
    val context = LocalContext.current
    val injected = LocalLicenseRepository.current
    val repository = remember(injected, context) { injected ?: LicenseRepository(AppDatabase.getDatabase(context)) }
    val todayProvider = LocalLicenseToday.current
    val today = remember(todayProvider) { todayProvider?.invoke() ?: LicenseRules.today() }
    val licenseFlow = remember(repository, scope) { repository.licenses(scope) }
    val licenses by licenseFlow.collectAsStateWithLifecycle(initialValue = null)
    var showArchived by remember(scope, generation) { mutableStateOf(false) }
    var editing by remember(scope, generation) { mutableStateOf<SoftwareLicense?>(null) }
    var formOpen by remember(scope, generation) { mutableStateOf(false) }
    var notice by remember(scope, generation) { mutableStateOf<Int?>(null) }
    var seatsFor by remember(scope, generation) { mutableStateOf<String?>(null) }
    val seatRepository = rememberLicenseSeatRepository()
    val seatFlow = remember(seatRepository, scope) { seatRepository.seats(scope) }
    val seats by seatFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    fun current(): Boolean = viewModel.inventoryState.value.let { it.scope == scope && it.generation == generation }

    val rows = licenses.orEmpty().filter { it.workspaceId == scope.id }
    val active = rows.filter { !it.archived }
    val visible = rows.filter { it.archived == showArchived }
    val seatsUsed = active.sumOf { it.usedSeats.toLong() }
    val seatsTotal = active.sumOf { it.totalSeats.toLong() }
    val spend = active.sumOf { it.annualCostMilli }
    val attention = active.count {
        LicenseRules.renewalState(it, today).let { s -> s == RenewalState.DUE_SOON || s == RenewalState.EXPIRED }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.licenses_title), fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("licenses_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.licenses_back))
                    }
                },
                actions = {
                    IconButton(
                        onClick = { if (current()) { editing = null; notice = null; formOpen = true } },
                        modifier = Modifier.testTag("licenses_add")
                    ) { Icon(Icons.Filled.Add, stringResource(R.string.licenses_add)) }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).testTag("licenses_screen"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Card(
                    Modifier.fillMaxWidth().testTag("licenses_summary"),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.licenses_seats_summary, seatsUsed.toInt(), seatsTotal.toInt()),
                            fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("licenses_seats_summary"))
                        Text(stringResource(R.string.licenses_annual_spend, RepairRules.formatCost(spend)),
                            modifier = Modifier.testTag("licenses_annual_spend"))
                        if (attention > 0) {
                            Text(stringResource(R.string.licenses_attention, attention),
                                color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("licenses_attention"))
                        }
                    }
                }
            }
            item {
                Text(stringResource(R.string.licenses_local_notice), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            notice?.let { message ->
                item { Text(stringResource(message), color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("licenses_notice")) }
            }
            item {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.licenses_show_archived), modifier = Modifier.weight(1f))
                    Switch(checked = showArchived, onCheckedChange = { showArchived = it },
                        modifier = Modifier.testTag("licenses_show_archived"))
                }
            }
            when {
                licenses == null -> item { Text(stringResource(R.string.repairs_loading)) }
                visible.isEmpty() && !showArchived -> item {
                    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp).testTag("licenses_empty"),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.licenses_empty_title), style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.licenses_empty_body), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                else -> items(visible, key = { it.id }) { license ->
                    LicenseCard(license, today, onClick = {
                        if (current()) { editing = license; notice = null; formOpen = true }
                    })
                    if (!license.archived) {
                        TextButton(onClick = { if (current()) seatsFor = license.id },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("license_people_${license.id}")) {
                            Text(stringResource(R.string.seats_button, seats.count { it.licenseId == license.id }))
                        }
                    }
                }
            }
        }
    }

    seatsFor?.let { id ->
        val license = rows.firstOrNull { it.id == id && !it.archived }
        if (license == null) seatsFor = null else LicenseSeatsDialog(
            repository = seatRepository, license = license, seats = seats.filter { it.licenseId == id && it.workspaceId == scope.id },
            scope = scope, isCurrent = ::current, onClose = { seatsFor = null }
        )
    }

    if (formOpen) {
        Dialog(onDismissRequest = { formOpen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Card(Modifier.fillMaxSize().padding(12.dp), shape = RoundedCornerShape(16.dp)) {
                LicenseForm(
                    repository = repository,
                    license = editing,
                    scope = scope,
                    isCurrent = ::current,
                    onDone = { saved ->
                        formOpen = false
                        notice = if (saved) R.string.licenses_saved else null
                    }
                )
            }
        }
    }
}

@Composable
private fun LicenseCard(license: SoftwareLicense, today: String, onClick: () -> Unit) {
    val currency = rememberWorkspaceCurrency(license.workspaceId)
    val state = LicenseRules.renewalState(license, today)
    val days = LicenseRules.daysUntil(license.renewalDate, today)
    Card(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick).testTag("license_${license.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(license.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f))
                Text(stringResource(R.string.licenses_per_year, WorkspaceCurrency.format(license.annualCostMilli, currency)),
                    fontWeight = FontWeight.SemiBold)
            }
            Text(
                listOf(license.vendor, stringResource(licenseCategoryLabel(license.licenseCategory)))
                    .filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(stringResource(R.string.licenses_seats, license.usedSeats, license.totalSeats),
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("license_seats_${license.id}"))
            LinearProgressIndicator(
                progress = { if (license.totalSeats > 0) (license.usedSeats.toFloat() / license.totalSeats).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.fillMaxWidth()
            )
            val renewalText = when {
                license.archived -> stringResource(R.string.licenses_archived_label)
                days == null -> stringResource(R.string.licenses_no_renewal)
                state == RenewalState.EXPIRED -> stringResource(R.string.licenses_expired, abs(days).toInt())
                days == 0L -> stringResource(R.string.licenses_due_today)
                state == RenewalState.DUE_SOON -> stringResource(R.string.licenses_due_in, days.toInt())
                else -> stringResource(R.string.licenses_renews, license.renewalDate)
            }
            Text(
                renewalText, style = MaterialTheme.typography.bodySmall,
                color = if (!license.archived && (state == RenewalState.EXPIRED || state == RenewalState.DUE_SOON))
                    MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("license_renewal_${license.id}")
            )
        }
    }
}

@Composable
private fun LicenseForm(
    repository: LicenseRepository,
    license: SoftwareLicense?,
    scope: com.example.data.WorkspaceScope,
    isCurrent: () -> Boolean,
    onDone: (saved: Boolean) -> Unit
) {
    var name by remember(license) { mutableStateOf(license?.name.orEmpty()) }
    var vendor by remember(license) { mutableStateOf(license?.vendor.orEmpty()) }
    var category by remember(license) { mutableStateOf(license?.licenseCategory) }
    var total by remember(license) { mutableStateOf(license?.totalSeats?.toString().orEmpty()) }
    var used by remember(license) { mutableStateOf(license?.usedSeats?.toString().orEmpty()) }
    var cost by remember(license) { mutableStateOf(license?.let { RepairRules.formatCost(it.annualCostMilli) }.orEmpty()) }
    var renewal by remember(license) { mutableStateOf(license?.renewalDate.orEmpty()) }
    var notes by remember(license) { mutableStateOf(license?.notes.orEmpty()) }
    var busy by remember(license) { mutableStateOf(false) }
    var error by remember(license) { mutableStateOf<Int?>(null) }
    val coroutine = rememberCoroutineScope()

    fun run(block: suspend () -> LicenseResult) {
        if (busy || !isCurrent()) return
        busy = true
        error = null
        coroutine.launch {
            try {
                val result = block()
                if (!isCurrent()) return@launch
                if (result is LicenseResult.Saved) onDone(true) else error = licenseMessage(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (isCurrent()) error = R.string.licenses_error_storage
            } finally {
                busy = false
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 640.dp)
            .testTag("license_form"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(stringResource(if (license == null) R.string.licenses_add else R.string.licenses_edit),
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        val editable = license?.archived != true
        OutlinedTextField(name, { if (it.length <= LicenseRules.NAME_MAX) name = it },
            label = { Text(stringResource(R.string.licenses_name)) }, singleLine = true, enabled = editable,
            modifier = Modifier.fillMaxWidth().testTag("license_name"))
        OutlinedTextField(vendor, { if (it.length <= LicenseRules.VENDOR_MAX) vendor = it },
            label = { Text(stringResource(R.string.licenses_vendor)) }, singleLine = true, enabled = editable,
            modifier = Modifier.fillMaxWidth().testTag("license_vendor"))
        Text(stringResource(R.string.licenses_category), style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LicenseCategory.entries.forEach { option ->
                FilterChip(
                    selected = category == option, enabled = editable,
                    onClick = { category = option },
                    label = { Text(stringResource(licenseCategoryLabel(option))) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("license_category_${option.key}")
                )
            }
        }
        OutlinedTextField(total, { if (it.length <= 7) total = it },
            label = { Text(stringResource(R.string.licenses_total_seats)) }, singleLine = true, enabled = editable,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth().testTag("license_total_seats"))
        OutlinedTextField(used, { if (it.length <= 7) used = it },
            label = { Text(stringResource(R.string.licenses_used_seats)) }, singleLine = true, enabled = editable,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth().testTag("license_used_seats"))
        OutlinedTextField(cost, { if (it.length <= 14) cost = it },
            label = { Text(stringResource(R.string.licenses_annual_cost)) }, singleLine = true, enabled = editable,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth().testTag("license_cost"))
        OutlinedTextField(renewal, { if (it.length <= 10) renewal = it },
            label = { Text(stringResource(R.string.licenses_renewal_date)) }, singleLine = true, enabled = editable,
            modifier = Modifier.fillMaxWidth().testTag("license_renewal"))
        OutlinedTextField(notes, { if (it.length <= LicenseRules.NOTES_MAX) notes = it },
            label = { Text(stringResource(R.string.licenses_notes)) }, minLines = 2, enabled = editable,
            modifier = Modifier.fillMaxWidth().testTag("license_notes"))
        error?.let {
            Text(stringResource(it), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("license_error"))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically) {
            if (license != null) {
                OutlinedButton(
                    onClick = { run { repository.setArchived(scope, license.id, license.revision, !license.archived, isCurrent) } },
                    enabled = !busy, modifier = Modifier.heightIn(min = 48.dp).testTag("license_archive_toggle")
                ) { Text(stringResource(if (license.archived) R.string.licenses_restore else R.string.licenses_archive)) }
            }
            TextButton(onClick = { onDone(false) }, enabled = !busy,
                modifier = Modifier.heightIn(min = 48.dp).testTag("license_cancel")) {
                Text(stringResource(R.string.licenses_cancel))
            }
            if (editable) {
                Button(
                    onClick = {
                        run {
                            repository.save(scope, license?.id, license?.revision, LicenseDraft(
                                name = name, vendor = vendor, category = category, totalSeats = total,
                                usedSeats = used, annualCost = cost, renewalDate = renewal, notes = notes
                            ), isCurrent)
                        }
                    },
                    enabled = !busy, modifier = Modifier.heightIn(min = 48.dp).testTag("license_save")
                ) { Text(stringResource(R.string.licenses_save)) }
            }
        }
    }
}
