package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.window.Dialog
import com.example.R
import com.example.data.AppDatabase
import com.example.data.LicenseSeat
import com.example.data.LicenseSeatRepository
import com.example.data.PeopleDatabase
import com.example.data.PeopleRepository
import com.example.data.PersonRow
import com.example.data.SeatResult
import com.example.data.SoftwareLicense
import com.example.data.WorkspaceScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal val LocalLicenseSeatRepository = staticCompositionLocalOf<LicenseSeatRepository?> { null }

@Composable
internal fun rememberLicenseSeatRepository(): LicenseSeatRepository {
    val injected = LocalLicenseSeatRepository.current
    val context = LocalContext.current
    return remember(injected, context) { injected ?: LicenseSeatRepository(AppDatabase.getDatabase(context)) }
}

@Composable
internal fun LicenseSeatsDialog(
    repository: LicenseSeatRepository,
    license: SoftwareLicense,
    seats: List<LicenseSeat>,
    scope: WorkspaceScope,
    isCurrent: () -> Boolean,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val injectedPeople = LocalPeopleRepository.current
    val people = remember(injectedPeople, context) { injectedPeople ?: PeopleRepository(PeopleDatabase.get(context)) }
    var directory by remember(scope) { mutableStateOf<List<PersonRow>?>(null) }
    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val coroutine = rememberCoroutineScope()
    LaunchedEffect(scope) { directory = people.load(scope, isCurrent).orEmpty().filter { !it.archived } }
    val messages = mapOf(
        SeatResult.NoSeatsLeft to stringResource(R.string.seats_error_full),
        SeatResult.AlreadyAssigned to stringResource(R.string.seats_error_assigned),
        SeatResult.NotAssigned to stringResource(R.string.seats_error_stale),
        SeatResult.PersonUnavailable to stringResource(R.string.seats_error_person),
        SeatResult.NotFound to stringResource(R.string.seats_error_stale),
        SeatResult.Stale to stringResource(R.string.seats_error_stale),
        SeatResult.WorkspaceChanged to stringResource(R.string.seats_error_workspace)
    )
    val storage = stringResource(R.string.seats_error_storage)
    fun run(block: suspend () -> SeatResult) {
        if (busy || !isCurrent()) return
        busy = true; error = null
        coroutine.launch {
            try {
                val r = block()
                if (r !is SeatResult.Saved) error = messages[r] ?: storage
            } catch (c: CancellationException) { throw c } catch (_: Exception) { error = storage } finally { busy = false }
        }
    }
    val assignedIds = seats.map { it.personId }.toSet()
    val term = query.trim()
    val candidates = directory.orEmpty().filter { it.id !in assignedIds && (term.isEmpty() || it.matches(term)) }.take(30)
    val full = license.usedSeats >= license.totalSeats

    Dialog(onDismissRequest = { if (!busy) onClose() }) {
        Card(Modifier.fillMaxWidth().testTag("seats_dialog"), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(license.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.licenses_seats, license.usedSeats, license.totalSeats), modifier = Modifier.testTag("seats_count"))
                Text(stringResource(R.string.seats_hint), style = MaterialTheme.typography.bodySmall)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("seats_error")) }
                Text(stringResource(R.string.seats_assigned, seats.size), fontWeight = FontWeight.SemiBold)
                if (seats.isEmpty()) Text(stringResource(R.string.seats_none), style = MaterialTheme.typography.bodySmall)
                seats.forEach { seat ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(seat.personName, modifier = Modifier.weight(1f).testTag("seat_${seat.personId}"))
                        TextButton(onClick = { run { repository.unassign(scope, license.id, license.revision, seat.personId, isCurrent) } },
                            enabled = !busy, modifier = Modifier.heightIn(min = 48.dp).testTag("seat_remove_${seat.personId}")) {
                            Text(stringResource(R.string.seats_remove))
                        }
                    }
                }
                Text(stringResource(R.string.seats_add), fontWeight = FontWeight.SemiBold)
                OutlinedTextField(query, { query = it.take(80) }, singleLine = true,
                    label = { Text(stringResource(R.string.seats_search)) }, modifier = Modifier.fillMaxWidth().testTag("seats_search"))
                when {
                    directory == null -> Text(stringResource(R.string.repairs_loading))
                    full -> Text(stringResource(R.string.seats_error_full), color = MaterialTheme.colorScheme.error)
                    candidates.isEmpty() -> Text(stringResource(R.string.seats_no_people), style = MaterialTheme.typography.bodySmall)
                    else -> candidates.forEach { person ->
                        OutlinedButton(onClick = { run { repository.assign(scope, license.id, license.revision, person, isCurrent) } },
                            enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("seat_add_${person.id}")) {
                            Text(listOf(person.name, person.department).filter { it.isNotBlank() }.joinToString(" · "))
                        }
                    }
                }
                TextButton(onClick = onClose, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("seats_close")) {
                    Text(stringResource(R.string.seats_close))
                }
            }
        }
    }
}
