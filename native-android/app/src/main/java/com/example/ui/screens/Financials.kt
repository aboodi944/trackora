package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.WorkspaceCurrency
import com.example.data.AppDatabase
import com.example.data.AssetEntity
import com.example.data.FinancialRules
import com.example.data.FinancialsDraft
import com.example.data.FinancialsRepository
import com.example.data.FinancialsResult
import com.example.data.LicenseRules
import com.example.data.RepairRules
import com.example.data.WarrantyState
import com.example.ui.AssetViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal val LocalFinancialsRepository = staticCompositionLocalOf<FinancialsRepository?> { null }

@Composable
internal fun rememberFinancialsRepository(): FinancialsRepository {
    val injected = LocalFinancialsRepository.current
    val context = LocalContext.current
    return remember(injected, context) { injected ?: FinancialsRepository(AppDatabase.getDatabase(context)) }
}

@Composable
internal fun AssetFinancialsCard(viewModel: AssetViewModel, asset: AssetEntity) {
    val currency = rememberWorkspaceCurrency(asset.workspaceId)
    val state by viewModel.inventoryState.collectAsStateWithLifecycle()
    val opened = remember(asset.workspaceId, asset.id) { viewModel.inventoryState.value }
    fun isCurrent(): Boolean = viewModel.inventoryState.value.let {
        it.scope == opened.scope && it.generation == opened.generation && asset.workspaceId == it.scope.id
    }
    if (state.scope != opened.scope || state.generation != opened.generation || !isCurrent()) return
    val repository = rememberFinancialsRepository()
    val flow = remember(repository, opened.scope, asset.id) { repository.forAsset(opened.scope, asset.id) }
    val financials by flow.collectAsStateWithLifecycle(initialValue = null)
    val todayProvider = LocalLicenseToday.current
    val today = remember(todayProvider) { todayProvider?.invoke() ?: LicenseRules.today() }
    var editing by remember(asset.id) { mutableStateOf(false) }
    var notice by remember(asset.id) { mutableStateOf<String?>(null) }
    val f = financials

    Card(
        Modifier.fillMaxWidth().testTag("asset_financials_card"), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.fin_title), fontWeight = FontWeight.Bold)
            if (f == null) {
                Text(stringResource(R.string.fin_empty), modifier = Modifier.testTag("fin_empty"))
            } else {
                if (f.purchaseDate.isNotEmpty() || f.purchaseCostMilli > 0) {
                    Text(stringResource(R.string.fin_purchased, f.purchaseDate.ifEmpty { "—" }, WorkspaceCurrency.format(f.purchaseCostMilli, currency)))
                }
                if (f.purchaseCostMilli > 0 && f.purchaseDate.isNotEmpty()) {
                    val d = FinancialRules.depreciation(f, today)
                    Text(
                        if (d.fullyDepreciated) stringResource(R.string.fin_fully_depreciated, WorkspaceCurrency.format(f.residualValueMilli, currency))
                        else stringResource(R.string.fin_book_value, WorkspaceCurrency.format(d.bookValueMilli, currency), d.percent),
                        fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("fin_book_value")
                    )
                    Text(stringResource(R.string.fin_monthly, WorkspaceCurrency.format(d.monthlyMilli, currency), f.lifespanMonths),
                        style = MaterialTheme.typography.bodySmall)
                }
                val days = LicenseRules.daysUntil(f.warrantyExpires, today)
                Text(
                    when (FinancialRules.warrantyState(f, today)) {
                        WarrantyState.NONE -> stringResource(R.string.fin_no_warranty)
                        WarrantyState.ACTIVE -> stringResource(R.string.fin_warranty_active, f.warrantyExpires)
                        WarrantyState.EXPIRING -> stringResource(R.string.fin_warranty_expiring, (days ?: 0L).toInt(), f.warrantyExpires)
                        WarrantyState.EXPIRED -> stringResource(R.string.fin_warranty_expired, f.warrantyExpires)
                    },
                    color = when (FinancialRules.warrantyState(f, today)) {
                        WarrantyState.EXPIRED -> MaterialTheme.colorScheme.error
                        WarrantyState.EXPIRING -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.testTag("fin_warranty")
                )
            }
            notice?.let { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("fin_notice")) }
            OutlinedButton(onClick = { if (isCurrent()) { notice = null; editing = true } },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("fin_edit")) {
                Text(stringResource(if (f == null) R.string.fin_add else R.string.fin_edit))
            }
        }
    }
    if (editing) {
        val savedText = stringResource(R.string.fin_saved)
        FinancialsForm(
            repository = repository, scope = opened.scope, asset = asset, current = f, isCurrent = ::isCurrent,
            onDone = { editing = false; notice = savedText }, onCancel = { editing = false }
        )
    }
}

@Composable
private fun FinancialsForm(
    repository: FinancialsRepository,
    scope: com.example.data.WorkspaceScope,
    asset: AssetEntity,
    current: com.example.data.AssetFinancials?,
    isCurrent: () -> Boolean,
    onDone: () -> Unit,
    onCancel: () -> Unit
) {
    val start = remember(current) { FinancialRules.draftOf(current) }
    var draft by remember(current) { mutableStateOf(start) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val coroutine = rememberCoroutineScope()
    val messages = mapOf(
        FinancialsResult.InvalidPurchaseDate to stringResource(R.string.fin_error_purchase),
        FinancialsResult.InvalidWarrantyDate to stringResource(R.string.fin_error_warranty),
        FinancialsResult.InvalidCost to stringResource(R.string.fin_error_cost),
        FinancialsResult.InvalidResidual to stringResource(R.string.fin_error_residual),
        FinancialsResult.ResidualAboveCost to stringResource(R.string.fin_error_residual_above),
        FinancialsResult.InvalidLifespan to stringResource(R.string.fin_error_lifespan),
        FinancialsResult.NotFound to stringResource(R.string.fin_error_stale),
        FinancialsResult.Stale to stringResource(R.string.fin_error_stale),
        FinancialsResult.WorkspaceChanged to stringResource(R.string.fin_error_workspace)
    )
    val storage = stringResource(R.string.fin_error_storage)

    Dialog(onDismissRequest = { if (!busy) onCancel() }) {
        Card(Modifier.fillMaxWidth().testTag("fin_form"), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.fin_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                OutlinedTextField(draft.purchaseDate, { if (it.length <= 10) draft = draft.copy(purchaseDate = it) }, singleLine = true,
                    label = { Text(stringResource(R.string.fin_purchase_date)) }, modifier = Modifier.fillMaxWidth().testTag("fin_purchase_date"))
                OutlinedTextField(draft.warrantyExpires, { if (it.length <= 10) draft = draft.copy(warrantyExpires = it) }, singleLine = true,
                    label = { Text(stringResource(R.string.fin_warranty)) }, modifier = Modifier.fillMaxWidth().testTag("fin_warranty_date"))
                OutlinedTextField(draft.purchaseCost, { if (it.length <= 16) draft = draft.copy(purchaseCost = it) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    label = { Text(stringResource(R.string.fin_cost)) }, modifier = Modifier.fillMaxWidth().testTag("fin_cost"))
                OutlinedTextField(draft.residualValue, { if (it.length <= 16) draft = draft.copy(residualValue = it) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    label = { Text(stringResource(R.string.fin_residual)) }, modifier = Modifier.fillMaxWidth().testTag("fin_residual"))
                OutlinedTextField(draft.lifespanMonths, { if (it.length <= 3) draft = draft.copy(lifespanMonths = it) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = { Text(stringResource(R.string.fin_lifespan)) }, modifier = Modifier.fillMaxWidth().testTag("fin_lifespan"))
                Text(stringResource(R.string.fin_local_notice), style = MaterialTheme.typography.bodySmall)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("fin_error")) }
                Button(
                    onClick = {
                        if (busy || !isCurrent()) return@Button
                        busy = true; error = null
                        coroutine.launch {
                            try {
                                val result = repository.save(scope, asset.id,
                                    current?.revision, draft, isCurrent)
                                if (result is FinancialsResult.Saved) onDone() else error = messages[result] ?: storage
                            } catch (c: CancellationException) {
                                throw c
                            } catch (_: Exception) {
                                error = storage
                            } finally {
                                busy = false
                            }
                        }
                    },
                    enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("fin_save")
                ) { Text(stringResource(R.string.fin_save)) }
                TextButton(onClick = onCancel, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.fin_cancel))
                }
            }
        }
    }
}

/** Dashboard summary of fleet value and warranties; hidden until any device has purchase details. */
@Composable
internal fun HomeValueCard(viewModel: AssetViewModel) {
    val state by viewModel.inventoryState.collectAsStateWithLifecycle()
    val repository = rememberFinancialsRepository()
    val flow = remember(repository, state.scope) { repository.all(state.scope) }
    val records by flow.collectAsStateWithLifecycle(initialValue = emptyList())
    val todayProvider = LocalLicenseToday.current
    val today = remember(todayProvider) { todayProvider?.invoke() ?: LicenseRules.today() }
    val live = state.assets.filter { it.workspaceId == state.scope.id && !it.isArchived }.map { it.id }.toSet()
    val rows = records.filter { it.workspaceId == state.scope.id && it.assetId in live }
    if (rows.isEmpty()) return
    val cost = rows.sumOf { it.purchaseCostMilli }
    val book = rows.sumOf { if (it.purchaseDate.isEmpty()) it.purchaseCostMilli else FinancialRules.depreciation(it, today).bookValueMilli }
    val expiring = rows.count { FinancialRules.warrantyState(it, today) == WarrantyState.EXPIRING }
    val expired = rows.count { FinancialRules.warrantyState(it, today) == WarrantyState.EXPIRED }
    Card(
        Modifier.fillMaxWidth().testTag("home_value_card"), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.fin_title), fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.home_value_totals, RepairRules.formatCost(book), RepairRules.formatCost(cost)),
                modifier = Modifier.testTag("home_value_totals"))
            Text(stringResource(R.string.home_value_warranty, expiring, expired),
                color = if (expired + expiring > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("home_value_warranty"))
        }
    }
}
