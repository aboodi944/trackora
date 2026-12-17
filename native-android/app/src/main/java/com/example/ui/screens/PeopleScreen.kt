package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Person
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

internal val LocalPeopleRepository = staticCompositionLocalOf<PeopleRepository?> { null }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeopleScreen(viewModel: AssetViewModel, onBack: () -> Unit) {
    val state by viewModel.inventoryState.collectAsStateWithLifecycle()
    val scope = state.scope
    val generation = state.generation
    val context = LocalContext.current
    val injected = LocalPeopleRepository.current
    val repository = remember(context, injected) {
        injected ?: PeopleRepository(PeopleDatabase.get(context)) { currentScope, personId ->
            AppDatabase.getDatabase(context).custodyDao().activeForPerson(currentScope.id, personId)
        }
    }
    val coroutine = rememberCoroutineScope()
    var records by remember(scope, generation) { mutableStateOf<List<PersonRow>?>(null) }
    var busy by remember(scope, generation) { mutableStateOf(true) }
    var error by remember(scope, generation) { mutableStateOf<Int?>(null) }
    var query by remember(scope, generation) { mutableStateOf("") }
    var archived by remember(scope, generation) { mutableStateOf(false) }
    var editing by remember(scope, generation) { mutableStateOf<PersonRow?>(null) }
    var formOpen by remember(scope, generation) { mutableStateOf(false) }
    var draft by remember(scope, generation) { mutableStateOf(PersonDraft()) }
    var confirm by remember(scope, generation) { mutableStateOf<PersonRow?>(null) }

    fun current(): Boolean = viewModel.inventoryState.value.let { it.scope == scope && it.generation == generation }
    suspend fun reload() {
        repository.load(scope, ::current)?.let { if (current()) records = it }
    }
    fun run(block: suspend () -> Unit) {
        if (busy || !current()) return
        busy = true
        error = null
        coroutine.launch {
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (current()) error = R.string.people_storage_error }
            finally { if (current()) busy = false }
        }
    }
    fun resultError(result: PeopleResult): Int? = when (result) {
        PeopleResult.Saved -> null
        PeopleResult.Invalid -> R.string.people_invalid
        PeopleResult.Duplicate -> R.string.people_duplicate
        PeopleResult.Stale -> R.string.people_stale
        PeopleResult.Unavailable -> R.string.people_storage_error
        PeopleResult.InCustody -> R.string.people_in_custody
    }
    fun open(row: PersonRow?) {
        if (busy || !current()) return
        editing = row
        draft = row?.draft() ?: PersonDraft()
        error = null
        formOpen = true
    }
    LaunchedEffect(scope, generation) {
        try { reload() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { if (current()) error = R.string.people_storage_error }
        finally { if (current()) busy = false }
    }
    BackHandler(enabled = busy) { }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.people_title), fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = onBack, enabled = !busy) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.people_back))
                } },
                actions = { IconButton(onClick = { open(null) }, enabled = !busy && records != null,
                    modifier = Modifier.testTag("people_add")) {
                    Icon(Icons.Default.Add, stringResource(R.string.people_add))
                } }
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        val visible = records.orEmpty().filter { it.archived == archived && it.matches(query) }
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).testTag("people_screen"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text(stringResource(R.string.people_local_only), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(query, { query = it }, label = { Text(stringResource(R.string.people_search)) },
                    singleLine = true, modifier = Modifier.fillMaxWidth().testTag("people_search"))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!archived, { archived = false }, label = { Text(stringResource(R.string.people_active)) })
                    FilterChip(archived, { archived = true }, label = { Text(stringResource(R.string.people_archived)) },
                        modifier = Modifier.testTag("people_archived"))
                }
            }
            if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (!formOpen && error != null) item {
                Text(stringResource(error!!), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { run { reload() } }, enabled = !busy) { Text(stringResource(R.string.people_retry)) }
            }
            if (!busy && records != null && visible.isEmpty()) item {
                Text(stringResource(R.string.people_empty), style = MaterialTheme.typography.bodyMedium)
                if (query.isBlank() && !archived) Button(onClick = { open(null) }) { Text(stringResource(R.string.people_add)) }
            }
            items(visible, key = { it.id }) { person ->
                Card(
                    modifier = Modifier.fillMaxWidth().testTag("people_row_${person.id}"),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Default.Person, null, tint = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f)) {
                                Text(person.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                if (person.department.isNotBlank()) Text(person.department, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        if (person.employeeId.isNotBlank()) Text(stringResource(R.string.people_id_value, person.employeeId))
                        if (person.workEmail.isNotBlank()) Text(person.workEmail)
                        if (person.notes.isNotBlank()) Text(person.notes, style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!person.archived) TextButton(onClick = { open(person) }, enabled = !busy,
                                modifier = Modifier.testTag("people_edit_${person.id}")) { Text(stringResource(R.string.people_edit)) }
                            TextButton(onClick = { confirm = person }, enabled = !busy,
                                modifier = Modifier.testTag("people_archive_${person.id}")) {
                                Text(stringResource(if (person.archived) R.string.people_restore else R.string.people_archive))
                            }
                        }
                    }
                }
            }
        }
    }
    if (formOpen && current()) {
        AlertDialog(
            onDismissRequest = { if (!busy) { formOpen = false; error = null } },
            properties = DialogProperties(dismissOnClickOutside = false, dismissOnBackPress = !busy),
            title = { Text(stringResource(if (editing == null) R.string.people_add else R.string.people_edit)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    @Composable fun field(value: String, label: Int, tag: String, limit: Int, single: Boolean = true, change: (String) -> Unit) {
                        OutlinedTextField(value, { if (it.length <= limit) change(it) }, label = { Text(stringResource(label)) },
                            enabled = !busy, singleLine = single, modifier = Modifier.fillMaxWidth().testTag(tag))
                    }
                    field(draft.name, R.string.people_name, "people_name", 120) { draft = draft.copy(name = it) }
                    field(draft.employeeId, R.string.people_id, "people_id", 80) { draft = draft.copy(employeeId = it) }
                    field(draft.workEmail, R.string.people_email, "people_email", 254) { draft = draft.copy(workEmail = it) }
                    field(draft.department, R.string.people_department, "people_department", 120) { draft = draft.copy(department = it) }
                    field(draft.notes, R.string.people_notes, "people_notes", 1000, false) { draft = draft.copy(notes = it) }
                    error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = { Button(onClick = {
                run {
                    val result = repository.save(scope, editing, draft, System.currentTimeMillis(), ::current)
                    if (current()) {
                        error = resultError(result)
                        if (result == PeopleResult.Saved || result == PeopleResult.Stale) {
                            formOpen = false
                            if (result == PeopleResult.Saved) archived = false
                            reload()
                        }
                    }
                }
            }, enabled = !busy, modifier = Modifier.testTag("people_save")) { Text(stringResource(R.string.people_save)) } },
            dismissButton = { TextButton(onClick = { formOpen = false; error = null }, enabled = !busy) {
                Text(stringResource(R.string.people_cancel))
            } }
        )
    }
    confirm?.takeIf { current() }?.let { person ->
        AlertDialog(
            onDismissRequest = { if (!busy) confirm = null },
            title = { Text(stringResource(if (person.archived) R.string.people_restore else R.string.people_archive)) },
            text = { Text(stringResource(if (person.archived) R.string.people_restore_confirm else R.string.people_archive_confirm, person.name)) },
            confirmButton = { Button(onClick = {
                run {
                    val result = repository.setArchived(scope, person, !person.archived, System.currentTimeMillis(), ::current)
                    if (current()) { confirm = null; error = resultError(result); reload() }
                }
            }, enabled = !busy, modifier = Modifier.testTag("people_confirm")) {
                Text(stringResource(if (person.archived) R.string.people_restore else R.string.people_archive))
            } },
            dismissButton = { TextButton(onClick = { confirm = null }, enabled = !busy) { Text(stringResource(R.string.people_cancel)) } }
        )
    }
}
