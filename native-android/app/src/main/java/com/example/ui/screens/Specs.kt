package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.AppDatabase
import com.example.data.AssetEntity
import com.example.data.AssetSpecs
import com.example.data.SpecsRepository
import com.example.data.SpecsResult
import com.example.data.WorkspaceScope
import com.example.ui.AssetViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal val LocalSpecsRepository = staticCompositionLocalOf<SpecsRepository?> { null }

@Composable
internal fun AssetSpecsCard(viewModel: AssetViewModel, asset: AssetEntity) {
    val state by viewModel.inventoryState.collectAsStateWithLifecycle()
    val opened = remember(asset.workspaceId, asset.id) { viewModel.inventoryState.value }
    fun isCurrent(): Boolean = viewModel.inventoryState.value.let {
        it.scope == opened.scope && it.generation == opened.generation && asset.workspaceId == it.scope.id
    }
    if (state.scope != opened.scope || state.generation != opened.generation || !isCurrent()) return
    val injected = LocalSpecsRepository.current
    val context = LocalContext.current
    val repository = remember(injected, context) { injected ?: SpecsRepository(AppDatabase.getDatabase(context)) }
    val flow = remember(repository, opened.scope, asset.id) { repository.forAsset(opened.scope, asset.id) }
    val specs by flow.collectAsStateWithLifecycle(initialValue = null)
    var editing by remember(asset.id) { mutableStateOf(false) }
    val s = specs
    Card(Modifier.fillMaxWidth().testTag("asset_specs_card"), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.specs_title), fontWeight = FontWeight.Bold)
            if (s == null || s.isEmpty()) Text(stringResource(R.string.specs_empty), modifier = Modifier.testTag("specs_empty"))
            else listOf(
                R.string.specs_processor to s.processor, R.string.specs_ram to s.ram, R.string.specs_storage to s.storage,
                R.string.specs_os to s.operatingSystem, R.string.specs_mac to s.macAddress, R.string.specs_ip to s.ipAddress,
                R.string.specs_department to s.department, R.string.specs_notes to s.notes
            ).filter { it.second.isNotBlank() }.forEach { (label, value) ->
                Text(stringResource(label) + ": " + value, style = MaterialTheme.typography.bodyMedium)
            }
            OutlinedButton(onClick = { if (isCurrent()) editing = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("specs_edit")) {
                Text(stringResource(R.string.specs_edit))
            }
        }
    }
    if (editing) SpecsForm(repository, opened.scope, asset, s, ::isCurrent) { editing = false }
}

@Composable
private fun SpecsForm(repository: SpecsRepository, scope: WorkspaceScope, asset: AssetEntity, current: AssetSpecs?,
    isCurrent: () -> Boolean, onClose: () -> Unit) {
    var draft by remember(current) { mutableStateOf(current ?: AssetSpecs(scope.id, asset.id)) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val coroutine = rememberCoroutineScope()
    val messages = mapOf(
        SpecsResult.TooLong to stringResource(R.string.specs_error_long),
        SpecsResult.InvalidMac to stringResource(R.string.specs_error_mac),
        SpecsResult.InvalidIp to stringResource(R.string.specs_error_ip),
        SpecsResult.NotFound to stringResource(R.string.fin_error_stale),
        SpecsResult.Stale to stringResource(R.string.fin_error_stale),
        SpecsResult.WorkspaceChanged to stringResource(R.string.fin_error_workspace)
    )
    val storage = stringResource(R.string.fin_error_storage)
    Dialog(onDismissRequest = { if (!busy) onClose() }) {
        Card(Modifier.fillMaxWidth().testTag("specs_form"), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.specs_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                @Composable fun field(label: Int, tag: String, value: String, max: Int = 120, single: Boolean = true, set: (String) -> Unit) =
                    OutlinedTextField(value, { if (it.length <= max) set(it) }, singleLine = single, label = { Text(stringResource(label)) },
                        modifier = Modifier.fillMaxWidth().testTag(tag))
                field(R.string.specs_processor, "specs_processor", draft.processor) { draft = draft.copy(processor = it) }
                field(R.string.specs_ram, "specs_ram", draft.ram) { draft = draft.copy(ram = it) }
                field(R.string.specs_storage, "specs_storage", draft.storage) { draft = draft.copy(storage = it) }
                field(R.string.specs_os, "specs_os", draft.operatingSystem) { draft = draft.copy(operatingSystem = it) }
                field(R.string.specs_mac, "specs_mac", draft.macAddress, 17) { draft = draft.copy(macAddress = it) }
                field(R.string.specs_ip, "specs_ip", draft.ipAddress, 39) { draft = draft.copy(ipAddress = it) }
                field(R.string.specs_department, "specs_department", draft.department) { draft = draft.copy(department = it) }
                field(R.string.specs_notes, "specs_notes", draft.notes, 4000, single = false) { draft = draft.copy(notes = it) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("specs_error")) }
                Button(onClick = {
                    if (busy || !isCurrent()) return@Button
                    busy = true; error = null
                    coroutine.launch {
                        try {
                            val r = repository.save(scope, asset.id, current?.revision, draft, isCurrent)
                            if (r is SpecsResult.Saved) onClose() else error = messages[r] ?: storage
                        } catch (c: CancellationException) { throw c } catch (_: Exception) { error = storage } finally { busy = false }
                    }
                }, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("specs_save")) {
                    Text(stringResource(R.string.fin_save))
                }
                TextButton(onClick = onClose, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.fin_cancel))
                }
            }
        }
    }
}
