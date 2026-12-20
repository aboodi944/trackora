package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.AppDatabase
import com.example.data.Consumable
import com.example.data.ConsumableRepository
import com.example.data.StockMovement
import com.example.data.StockResult
import com.example.data.StockRules
import com.example.ui.AssetViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

internal val LocalConsumableRepository = staticCompositionLocalOf<ConsumableRepository?> { null }

private enum class StockAction { IN, OUT, MINIMUM }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConsumablesScreen(viewModel: AssetViewModel, onBack: () -> Unit) {
    val inventory by viewModel.inventoryState.collectAsStateWithLifecycle()
    val scope = inventory.scope
    val generation = inventory.generation
    val context = LocalContext.current
    val injected = LocalConsumableRepository.current
    val repository = remember(injected, context) { injected ?: ConsumableRepository(AppDatabase.getDatabase(context)) }
    val itemsFlow = remember(repository, scope) { repository.items(scope) }
    val movesFlow = remember(repository, scope) { repository.movements(scope) }
    val items by itemsFlow.collectAsStateWithLifecycle(initialValue = null)
    val moves by movesFlow.collectAsStateWithLifecycle(initialValue = null)
    val coroutine = rememberCoroutineScope()

    var adding by remember(scope, generation) { mutableStateOf(false) }
    var onlyLow by remember(scope, generation) { mutableStateOf(false) }
    var query by remember(scope, generation) { mutableStateOf("") }
    var name by remember(scope, generation) { mutableStateOf("") }
    var location by remember(scope, generation) { mutableStateOf("") }
    var opening by remember(scope, generation) { mutableStateOf("") }
    var minimum by remember(scope, generation) { mutableStateOf("") }
    var target by remember(scope, generation) { mutableStateOf<Pair<Consumable, StockAction>?>(null) }
    var amount by remember(scope, generation) { mutableStateOf("") }
    var expanded by remember(scope, generation) { mutableStateOf<String?>(null) }
    var notice by remember(scope, generation) { mutableStateOf<String?>(null) }
    var error by remember(scope, generation) { mutableStateOf<String?>(null) }
    var busy by remember(scope, generation) { mutableStateOf(false) }

    fun current(): Boolean = viewModel.inventoryState.value.let { it.scope == scope && it.generation == generation }
    val texts = mapOf(
        StockResult.NameRequired to stringResource(R.string.stock_error_name),
        StockResult.LocationRequired to stringResource(R.string.stock_error_location),
        StockResult.TooLong to stringResource(R.string.stock_error_long),
        StockResult.InvalidNumber to stringResource(R.string.stock_error_number),
        StockResult.Duplicate to stringResource(R.string.stock_error_duplicate),
        StockResult.Insufficient to stringResource(R.string.stock_error_insufficient),
        StockResult.HistoryFull to stringResource(R.string.stock_error_full),
        StockResult.NotFound to stringResource(R.string.stock_error_stale),
        StockResult.Stale to stringResource(R.string.stock_error_stale),
        StockResult.WorkspaceChanged to stringResource(R.string.stock_error_workspace)
    )
    val storageError = stringResource(R.string.stock_error_storage)
    val savedNotice = stringResource(R.string.stock_saved)

    fun submit(after: () -> Unit, block: suspend () -> StockResult) {
        if (busy || !current()) return
        busy = true; error = null; notice = null
        coroutine.launch {
            try {
                val result = block()
                if (!current()) return@launch
                if (result is StockResult.Saved) { after(); notice = savedNotice } else error = texts[result] ?: storageError
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (current()) error = storageError
            } finally {
                busy = false
            }
        }
    }

    val all = items.orEmpty().filter { it.workspaceId == scope.id }
    val low = all.count { it.isLow }
    val term = query.trim().lowercase()
    val visible = all.filter { (!onlyLow || it.isLow) && (term.isEmpty() || "${it.name} ${it.location}".lowercase().contains(term)) }
    val historyByItem = moves.orEmpty().filter { it.workspaceId == scope.id }.groupBy { it.consumableId }
    val editing = target
    val formatter = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.stock_title), fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = {
                        when {
                            editing != null -> { target = null; error = null }
                            adding -> { adding = false; error = null }
                            else -> onBack()
                        }
                    }, enabled = !busy, modifier = Modifier.testTag("stock_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.stock_back))
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).testTag("stock_screen"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            notice?.let { item { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("stock_notice")) } }
            error?.let { item { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("stock_error")) } }
            if (editing != null) {
                val (item, action) = editing
                item {
                    Column(Modifier.fillMaxWidth().testTag("stock_editor"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("${item.name} · ${item.location}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.stock_on_hand, item.quantity, item.minimum))
                        OutlinedTextField(amount, { amount = it.take(10); error = null }, singleLine = true,
                            label = { Text(stringResource(if (action == StockAction.MINIMUM) R.string.stock_minimum else R.string.stock_amount)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth().testTag("stock_amount"))
                        Button(
                            onClick = {
                                submit({ target = null; amount = "" }) {
                                    if (action == StockAction.MINIMUM) repository.setMinimum(scope, item.id, item.revision, amount, ::current)
                                    else {
                                        val units = StockRules.parseCount(amount)?.takeIf { it > 0 } ?: return@submit StockResult.InvalidNumber
                                        repository.move(scope, item.id, item.revision, if (action == StockAction.IN) units else -units, ::current)
                                    }
                                }
                            },
                            enabled = !busy && amount.isNotBlank(),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("stock_confirm")
                        ) {
                            Text(stringResource(when (action) {
                                StockAction.MINIMUM -> R.string.stock_save_minimum
                                else -> R.string.stock_confirm
                            }))
                        }
                        TextButton(onClick = { target = null; error = null }, enabled = !busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.stock_cancel)) }
                    }
                }
                return@LazyColumn
            }
            if (adding) {
                item {
                    Column(Modifier.fillMaxWidth().testTag("stock_add_form"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(name, { if (it.length <= StockRules.NAME_MAX) name = it }, singleLine = true,
                            label = { Text(stringResource(R.string.stock_name)) }, modifier = Modifier.fillMaxWidth().testTag("stock_name"))
                        OutlinedTextField(location, { if (it.length <= StockRules.LOCATION_MAX) location = it }, singleLine = true,
                            label = { Text(stringResource(R.string.stock_location)) }, modifier = Modifier.fillMaxWidth().testTag("stock_location"))
                        OutlinedTextField(opening, { opening = it.take(10) }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            label = { Text(stringResource(R.string.stock_opening)) }, modifier = Modifier.fillMaxWidth().testTag("stock_opening"))
                        OutlinedTextField(minimum, { minimum = it.take(10) }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            label = { Text(stringResource(R.string.stock_minimum)) }, modifier = Modifier.fillMaxWidth().testTag("stock_minimum"))
                        Button(onClick = {
                            submit({ adding = false; name = ""; location = ""; opening = ""; minimum = ""; onlyLow = false }) {
                                repository.create(scope, name, location, opening, minimum, ::current)
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("stock_save_item")) {
                            Text(stringResource(R.string.stock_save_item))
                        }
                    }
                }
                return@LazyColumn
            }
            item {
                Button(onClick = { adding = true; notice = null; error = null },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("stock_add")) { Text(stringResource(R.string.stock_add)) }
            }
            item {
                Text(stringResource(R.string.stock_local_notice), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item {
                FilterChip(selected = onlyLow, onClick = { onlyLow = !onlyLow },
                    label = { Text(stringResource(R.string.stock_needs_attention, low)) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("stock_low_filter"))
            }
            item {
                OutlinedTextField(query, { query = it.take(120) }, singleLine = true,
                    label = { Text(stringResource(R.string.stock_search)) }, modifier = Modifier.fillMaxWidth().testTag("stock_search"))
            }
            when {
                items == null -> item { Text(stringResource(R.string.repairs_loading)) }
                visible.isEmpty() -> item {
                    Text(stringResource(when {
                        term.isNotEmpty() -> R.string.stock_no_matches
                        onlyLow -> R.string.stock_empty_low
                        else -> R.string.stock_empty
                    }), modifier = Modifier.testTag("stock_empty"))
                }
                else -> items(visible, key = { it.id }) { item ->
                    val history = historyByItem[item.id].orEmpty()
                    Card(
                        Modifier.fillMaxWidth().testTag("stock_item_${item.id}"),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, if (item.isLow) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("${item.name} · ${item.location}", fontWeight = FontWeight.Bold)
                            Text(stringResource(R.string.stock_on_hand, item.quantity, item.minimum),
                                modifier = Modifier.testTag("stock_quantity_${item.id}"))
                            if (item.isLow) Text(stringResource(R.string.stock_low), color = MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("stock_low_${item.id}"))
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { target = item to StockAction.IN; amount = ""; notice = null },
                                    enabled = !busy, modifier = Modifier.heightIn(min = 48.dp).testTag("stock_in_${item.id}")) {
                                    Text(stringResource(R.string.stock_in))
                                }
                                OutlinedButton(onClick = { target = item to StockAction.OUT; amount = ""; notice = null },
                                    enabled = !busy && item.quantity > 0, modifier = Modifier.heightIn(min = 48.dp).testTag("stock_out_${item.id}")) {
                                    Text(stringResource(R.string.stock_out))
                                }
                                TextButton(onClick = { target = item to StockAction.MINIMUM; amount = item.minimum.toString(); notice = null },
                                    enabled = !busy, modifier = Modifier.heightIn(min = 48.dp).testTag("stock_minimum_${item.id}")) {
                                    Text(stringResource(R.string.stock_edit_minimum))
                                }
                            }
                            TextButton(onClick = { expanded = if (expanded == item.id) null else item.id },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("stock_history_${item.id}")) {
                                Text(if (expanded == item.id) stringResource(R.string.stock_hide_history)
                                else stringResource(R.string.stock_history, history.size))
                            }
                            if (expanded == item.id) history.take(100).forEach { move: StockMovement ->
                                Text(stringResource(R.string.stock_movement, (if (move.change > 0) "+" else "") + move.change,
                                    move.quantityAfter, formatter.format(Date(move.createdAt))),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
