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
import androidx.compose.material.icons.filled.AssignmentInd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.*
import com.example.ui.AssetViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal val LocalCustodyRepository = staticCompositionLocalOf<CustodyRepository?> { null }
internal val LocalCustodyPeopleRepository = staticCompositionLocalOf<PeopleRepository?> { null }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustodyScreen(viewModel: AssetViewModel, onBack: () -> Unit) {
    val inventory by viewModel.inventoryState.collectAsStateWithLifecycle()
    val scope = inventory.scope
    val generation = inventory.generation
    val context = LocalContext.current
    val peopleRepo = LocalCustodyPeopleRepository.current ?: remember(context) {
        PeopleRepository(PeopleDatabase.get(context)) { currentScope, personId ->
            AppDatabase.getDatabase(context).custodyDao().activeForPerson(currentScope.id, personId)
        }
    }
    val repository = LocalCustodyRepository.current ?: remember(context, peopleRepo) {
        CustodyRepository(AppDatabase.getDatabase(context), peopleRepo)
    }
    val active by repository.active(scope).collectAsStateWithLifecycle(initialValue = emptyList())
    val history by repository.history(scope).collectAsStateWithLifecycle(initialValue = emptyList())
    val coroutine = rememberCoroutineScope()
    var people by remember(scope, generation) { mutableStateOf<List<PersonRow>?>(null) }
    var busy by remember(scope, generation) { mutableStateOf(true) }
    var error by remember(scope, generation) { mutableStateOf<Int?>(null) }
    var assignOpen by remember(scope, generation) { mutableStateOf(false) }
    var returnActive by remember(scope, generation) { mutableStateOf<ActiveCustody?>(null) }

    fun current() = viewModel.inventoryState.value.let { it.scope == scope && it.generation == generation }
    LaunchedEffect(scope, generation) {
        try { people = peopleRepo.load(scope, ::current); if (people == null) error = R.string.custody_storage_error }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { if (current()) error = R.string.custody_storage_error }
        finally { if (current()) busy = false }
    }
    fun result(result: CustodyResult) {
        error = when (result) {
            is CustodyResult.Saved -> null
            CustodyResult.Invalid -> R.string.custody_invalid
            CustodyResult.PersonUnavailable -> R.string.custody_person_unavailable
            CustodyResult.AssetUnavailable -> R.string.custody_asset_unavailable
            CustodyResult.AlreadyAssigned -> R.string.custody_already_assigned
            CustodyResult.Stale -> R.string.custody_stale
            CustodyResult.WorkspaceChanged -> R.string.custody_workspace_changed
        }
    }
    BackHandler(enabled = busy) { }
    val availableAssets = inventory.assets.filter {
        it.workspaceId == scope.id && !it.isArchived && it.availability == AssetAvailability.AVAILABLE.storageKey
    }
    val activePeople = people.orEmpty().filter { !it.archived }
    Scaffold(topBar = { TopAppBar(
        title = { Text(stringResource(R.string.custody_title), fontWeight = FontWeight.Bold) },
        navigationIcon = { IconButton(onClick = onBack, enabled = !busy) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.custody_back))
        } }
    ) }, containerColor = MaterialTheme.colorScheme.background) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).testTag("custody_screen"),
            contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text(stringResource(R.string.custody_local_notice), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = { assignOpen = true; error = null },
                    enabled = !busy && availableAssets.isNotEmpty() && activePeople.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().testTag("custody_new")) {
                    Icon(Icons.Default.AssignmentInd, null); Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.custody_new_handover))
                }
                if (!busy && (availableAssets.isEmpty() || activePeople.isEmpty())) {
                    Text(stringResource(if (activePeople.isEmpty()) R.string.custody_need_person else R.string.custody_need_asset),
                        style = MaterialTheme.typography.bodySmall)
                }
                error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("custody_error")) }
            }
            item { Text(stringResource(R.string.custody_active), style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold) }
            if (active.isEmpty()) item { Text(stringResource(R.string.custody_active_empty)) }
            items(active, key = { it.assetId }) { assignment ->
                val event = history.firstOrNull { it.id == assignment.assignmentEventId }
                if (event != null) CustodyCard(event) {
                    if (!busy) { returnActive = assignment; error = null }
                }
            }
            item { Text(stringResource(R.string.custody_history), style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold) }
            if (history.isEmpty()) item { Text(stringResource(R.string.custody_history_empty)) }
            items(history, key = { it.id }) { event -> CustodyHistoryCard(event) }
        }
    }
    if (assignOpen && current()) CustodyFormDialog(
        title = R.string.custody_new_handover, assets = availableAssets, people = activePeople,
        fixed = null, busy = busy, onDismiss = { assignOpen = false; error = null }
    ) { asset, person, draft ->
        busy = true
        coroutine.launch {
            try {
                val saved = repository.assign(scope, asset.id, asset.version, person.id, draft,
                    System.currentTimeMillis(), ::current)
                if (current()) { result(saved); if (saved is CustodyResult.Saved) assignOpen = false }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (current()) error = R.string.custody_storage_error }
            finally { if (current()) busy = false }
        }
    }
    returnActive?.takeIf { current() }?.let { activeRow ->
        val assignment = history.firstOrNull { it.id == activeRow.assignmentEventId }
        val asset = inventory.assets.firstOrNull { it.id == activeRow.assetId && it.workspaceId == scope.id }
        val person = assignment?.let { a -> people.orEmpty().firstOrNull { it.id == a.personId } }
        if (asset != null && assignment != null && person != null) CustodyFormDialog(
            title = R.string.custody_return, assets = listOf(asset), people = listOf(person),
            fixed = asset to person, busy = busy, onDismiss = { returnActive = null; error = null }
        ) { _, _, draft ->
            busy = true
            coroutine.launch {
                try {
                    val saved = repository.returnAsset(scope, asset.id, assignment.id, draft,
                        System.currentTimeMillis(), ::current)
                    if (current()) { result(saved); if (saved is CustodyResult.Saved) returnActive = null }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { if (current()) error = R.string.custody_storage_error }
                finally { if (current()) busy = false }
            }
        }
    }
}

@Composable private fun CustodyCard(event: CustodyEvent, onReturn: () -> Unit) {
    Card(Modifier.fillMaxWidth().testTag("custody_active_${event.assetId}"), shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(event.assetTag, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(event.personName)
            Text(event.condition, style = MaterialTheme.typography.bodySmall)
            Row { TextButton(onClick = onReturn, modifier = Modifier.testTag("custody_return_${event.assetId}")) {
                Text(stringResource(R.string.custody_return))
            }; CustodyPdfButton(event) }
        }
    }
}

@Composable private fun CustodyHistoryCard(event: CustodyEvent) {
    Card(Modifier.fillMaxWidth().testTag("custody_event_${event.id}"), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(if (event.kind == CustodyEvent.ASSIGN) R.string.custody_handover else R.string.custody_return),
                fontWeight = FontWeight.SemiBold)
            Text("${event.assetTag} • ${event.personName}")
            Text(event.condition, style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.custody_record_code, CustodyDocument.recordCode(event)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("custody_code_${event.id}"))
            if (event.kind == CustodyEvent.RETURN && event.assignmentEventId != null) {
                Text(stringResource(R.string.custody_handover_reference, event.assignmentEventId),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("custody_reference_${event.id}"))
            }
            CustodyPdfButton(event)
        }
    }
}

@Composable private fun CustodyFormDialog(
    title: Int, assets: List<AssetEntity>, people: List<PersonRow>, fixed: Pair<AssetEntity, PersonRow>?,
    busy: Boolean, onDismiss: () -> Unit, onSave: (AssetEntity, PersonRow, CustodyDraft) -> Unit
) {
    var asset by remember { mutableStateOf(fixed?.first ?: assets.firstOrNull()) }
    var person by remember { mutableStateOf(fixed?.second ?: people.firstOrNull()) }
    var draft by remember { mutableStateOf(CustodyDraft()) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(title)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (fixed == null) {
                Text(stringResource(R.string.custody_choose_asset), fontWeight = FontWeight.SemiBold)
                assets.forEach { item -> Row(Modifier.fillMaxWidth().clickable { asset = item }.testTag("custody_asset_${item.id}"),
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(asset?.id == item.id, { asset = item }); Text("${item.assetTag} — ${item.manufacturer} ${item.model}")
                } }
                Text(stringResource(R.string.custody_choose_person), fontWeight = FontWeight.SemiBold)
                people.forEach { item -> Row(Modifier.fillMaxWidth().clickable { person = item }.testTag("custody_person_${item.id}"),
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(person?.id == item.id, { person = item }); Text(item.name)
                } }
            } else {
                Text("${asset?.assetTag} • ${person?.name}", fontWeight = FontWeight.SemiBold)
            }
            OutlinedTextField(draft.condition, { if (it.length <= 160) draft = draft.copy(condition = it) },
                label = { Text(stringResource(R.string.custody_condition)) }, modifier = Modifier.fillMaxWidth().testTag("custody_condition"))
            OutlinedTextField(draft.notes, { if (it.length <= 1000) draft = draft.copy(notes = it) },
                label = { Text(stringResource(R.string.custody_notes)) }, modifier = Modifier.fillMaxWidth().testTag("custody_notes"), minLines = 2)
            Text(stringResource(R.string.custody_custodian_signature), fontWeight = FontWeight.SemiBold)
            SignaturePad(draft.custodianSignature, { draft = draft.copy(custodianSignature = it) }, "custody_signature_person", !busy)
            OutlinedTextField(draft.issuerName, { if (it.length <= 120) draft = draft.copy(issuerName = it) },
                label = { Text(stringResource(R.string.custody_issuer_name)) }, modifier = Modifier.fillMaxWidth().testTag("custody_issuer"))
            Text(stringResource(R.string.custody_issuer_signature), fontWeight = FontWeight.SemiBold)
            SignaturePad(draft.issuerSignature, { draft = draft.copy(issuerSignature = it) }, "custody_signature_issuer", !busy)
        } },
        confirmButton = { Button(onClick = { if (asset != null && person != null) onSave(asset!!, person!!, draft) },
            enabled = !busy && asset != null && person != null && draft.valid(), modifier = Modifier.testTag("custody_save")) {
            Text(stringResource(R.string.custody_confirm))
        } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.cancel)) } }
    )
}
