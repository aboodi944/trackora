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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.example.data.AppDatabase
import com.example.data.AssetEntity
import com.example.data.LicenseRules
import com.example.data.Reminder
import com.example.data.ReminderKind
import com.example.data.ReminderLevel
import com.example.data.ReminderRules
import com.example.ui.AssetViewModel
import com.example.ui.WorkspaceInventoryState

internal val LocalReminderDatabase = staticCompositionLocalOf<AppDatabase?> { null }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemindersScreen(viewModel: AssetViewModel, onBack: () -> Unit, onOpen: (Reminder) -> Unit) {
    val inventory by viewModel.inventoryState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val injected = LocalReminderDatabase.current
    val db = remember(injected, context) { injected ?: AppDatabase.getDatabase(context) }
    // Recreate collector state, filter and list position together; a new Flow alone
    // does not clear the previous collectAsStateWithLifecycle value.
    key(db, inventory.scope.id, inventory.generation) {
        ScopedRemindersContent(db, inventory, onBack, onOpen)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScopedRemindersContent(
    db: AppDatabase,
    inventory: WorkspaceInventoryState,
    onBack: () -> Unit,
    onOpen: (Reminder) -> Unit
) {
    val scope = inventory.scope
    val todayProvider = LocalLicenseToday.current
    val today = remember(todayProvider) { todayProvider?.invoke() ?: LicenseRules.today() }
    val reservations by remember(db, scope) { db.reservationDao().observe(scope.id) }.collectAsStateWithLifecycle(null)
    val loans by remember(db, scope) { db.loanDao().observe(scope.id) }.collectAsStateWithLifecycle(null)
    val active by remember(db, scope) { db.custodyDao().observeActive(scope.id) }.collectAsStateWithLifecycle(null)
    val licenses by remember(db, scope) { db.licenseDao().observe(scope.id) }.collectAsStateWithLifecycle(null)
    val stock by remember(db, scope) { db.consumableDao().observe(scope.id) }.collectAsStateWithLifecycle(null)
    val financials by remember(db, scope) { db.financialsDao().observe(scope.id) }.collectAsStateWithLifecycle(null)
    // Read the inventory from the same scoped Room database as reminder sources. The outer key
    // still resets this collector on workspace or session-generation changes.
    val scopedAssets by remember(db, scope.id, inventory.generation) { db.assetDao().observeAssetsForWorkspace(scope.id) }
        .collectAsStateWithLifecycle<List<AssetEntity>?>(null)
    var filter by remember(scope) { mutableStateOf<ReminderKind?>(null) }

    // Keep the screen in a single coherent snapshot until every scoped source, including
    // inventory, has emitted. An empty list is a valid workspace result, not a loading signal.
    val loading = listOf(reservations, loans, active, licenses, stock, financials, scopedAssets).any { it == null }
    val all = if (loading) emptyList() else ReminderRules.buildForWorkspace(
        scope.id, today, reservations.orEmpty(), loans.orEmpty(), active.orEmpty(),
        licenses.orEmpty(), stock.orEmpty(), financials.orEmpty(), scopedAssets.orEmpty()
    )
    val visible = all.filter { filter == null || it.kind == filter }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.reminders_title), fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("reminders_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.reminders_back))
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).testTag("reminders_screen"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Text(stringResource(R.string.reminders_summary, all.count { it.level == ReminderLevel.URGENT },
                        all.count { it.level == ReminderLevel.SOON }), fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(16.dp).testTag("reminders_summary"))
                }
            }
            item {
                Text(stringResource(R.string.reminders_local_notice), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = filter == null, onClick = { filter = null },
                        label = { Text(stringResource(R.string.reminders_all)) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("reminders_filter_all"))
                    ReminderKind.entries.forEach { kind ->
                        FilterChip(selected = filter == kind, onClick = { filter = kind },
                            label = { Text(stringResource(kindLabel(kind)) + " · " + all.count { it.kind == kind }) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("reminders_filter_${kind.name.lowercase()}"))
                    }
                }
            }
            item(
                key = "content:${scope.id}:${inventory.generation}:${loading}:" +
                    visible.joinToString("|") { "${it.kind.name}:${it.id}:${it.level.name}" }
            ) {
                if (loading) {
                    Text(stringResource(R.string.repairs_loading))
                } else if (visible.isEmpty()) {
                    Text(stringResource(R.string.reminders_empty), modifier = Modifier.testTag("reminders_empty"))
                } else {
                    for (reminder in visible) {
                        key(reminder.kind, reminder.id) {
                            ReminderCard(reminder, onOpen = { onOpen(reminder) })
                        }
                    }
                }
            }
        }
    }
}

private fun kindLabel(kind: ReminderKind) = when (kind) {
    ReminderKind.PICKUP -> R.string.reminders_kind_pickup
    ReminderKind.LOAN -> R.string.reminders_kind_loan
    ReminderKind.LICENSE -> R.string.reminders_kind_license
    ReminderKind.WARRANTY -> R.string.reminders_kind_warranty
    ReminderKind.STOCK -> R.string.reminders_kind_stock
}

@Composable
private fun ReminderCard(reminder: Reminder, onOpen: () -> Unit) {
    val urgent = reminder.level == ReminderLevel.URGENT
    val days = reminder.days.toInt()
    val detail = when (reminder.kind) {
        ReminderKind.PICKUP -> if (days <= 0) stringResource(R.string.reminders_pickup_today, reminder.date)
            else stringResource(R.string.reminders_pickup_in, days, reminder.date)
        ReminderKind.LOAN -> if (days < 0) stringResource(R.string.reminders_loan_overdue, -days, reminder.date)
            else stringResource(R.string.reminders_loan_due, days, reminder.date)
        ReminderKind.LICENSE -> if (days < 0) stringResource(R.string.reminders_license_expired, -days, reminder.date)
            else stringResource(R.string.reminders_license_due, days, reminder.date)
        ReminderKind.WARRANTY -> if (days < 0) stringResource(R.string.reminders_warranty_expired, -days, reminder.date)
            else stringResource(R.string.reminders_warranty_due, days, reminder.date)
        ReminderKind.STOCK -> if (urgent) stringResource(R.string.reminders_stock_out)
            else stringResource(R.string.reminders_stock_low, days)
    }
    Card(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onOpen)
            .testTag("reminder_${reminder.kind.name.lowercase()}_${reminder.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, if (urgent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(kindLabel(reminder.kind)), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(reminder.title, fontWeight = FontWeight.Bold)
            Text(detail, color = if (urgent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("reminder_detail_${reminder.id}"))
        }
    }
}
