package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.DriveAuth
import com.example.data.DriveBackupClient
import com.example.data.DriveBackupRunner
import com.example.data.DriveBackupSettings
import com.example.data.DriveBackupStatus
import com.example.data.DriveBackupWorker
import com.example.data.DriveException
import com.example.data.DriveFile
import com.example.data.WorkspaceScope
import com.example.ui.AssetViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class DriveAction { BACKUP, ENABLE, LIST }

@Composable
internal fun DriveBackupPanel(
    viewModel: AssetViewModel,
    enabled: Boolean,
    onBusy: (Boolean) -> Unit,
    onMessage: (String?) -> Unit,
    onRestoreText: suspend (String?) -> Unit
) {
    val context = LocalContext.current
    val coroutine = rememberCoroutineScope()
    val auth by viewModel.authState.collectAsStateWithLifecycle()
    val inventory by viewModel.inventoryState.collectAsStateWithLifecycle()
    val signedIn = auth as? AssetViewModel.AuthState.SignedIn
    val scope = inventory.scope

    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
    Text(stringResource(R.string.drive_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    if (signedIn == null || scope !is WorkspaceScope.Account) {
        Text(stringResource(R.string.drive_sign_in), style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag("drive_sign_in"))
        return
    }
    Text(stringResource(R.string.drive_body), style = MaterialTheme.typography.bodySmall)

    val settings = remember { DriveBackupSettings(context) }
    var refresh by remember { mutableIntStateOf(0) }
    var files by remember(scope) { mutableStateOf<List<DriveFile>?>(null) }
    var pendingAction by remember { mutableStateOf<DriveAction?>(null) }
    val daily = remember(refresh, scope) { settings.enabled && settings.workspaceId == scope.id }

    fun failText(e: Exception): String = context.getString(
        if (e is DriveException && (e.status == 401 || e.status == 403)) R.string.drive_needs_permission else R.string.drive_error)

    fun perform(action: DriveAction, token: String) {
        val opened = viewModel.inventoryState.value
        onBusy(true); onMessage(null)
        coroutine.launch {
            try {
                when (action) {
                    DriveAction.ENABLE, DriveAction.BACKUP -> {
                        if (action == DriveAction.ENABLE) {
                            settings.enable(opened.scope.id, signedIn.email)
                            DriveBackupWorker.schedule(context)
                        }
                        DriveBackupRunner.run(context, opened.scope.id, token)
                        settings.record(DriveBackupStatus.OK)
                        onMessage(context.getString(R.string.drive_done))
                    }
                    DriveAction.LIST -> {
                        val list = withContext(Dispatchers.IO) { DriveBackupClient(token).list().take(DriveBackupClient.KEEP) }
                        files = list
                        if (list.isEmpty()) onMessage(context.getString(R.string.drive_restore_empty))
                    }
                }
            } catch (c: CancellationException) { throw c } catch (e: Exception) {
                if (action != DriveAction.LIST) settings.record(DriveBackupStatus.FAILED)
                onMessage(failText(e))
            } finally {
                refresh++
                onBusy(false)
            }
        }
    }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val action = pendingAction
        pendingAction = null
        val token = DriveAuth.tokenFrom(context, result.data)
        if (action != null && token != null) perform(action, token)
        else onMessage(context.getString(R.string.drive_permission_denied))
    }

    fun start(action: DriveAction) {
        onBusy(true); onMessage(null)
        coroutine.launch {
            when (val result = DriveAuth.authorize(context, signedIn.email)) {
                is DriveAuth.Result.Token -> { onBusy(false); perform(action, result.value) }
                is DriveAuth.Result.NeedsConsent -> {
                    onBusy(false)
                    pendingAction = action
                    try {
                        consent.launch(IntentSenderRequest.Builder(result.intent.intentSender).build())
                    } catch (_: Exception) {
                        pendingAction = null
                        onMessage(context.getString(R.string.drive_error))
                    }
                }
                DriveAuth.Result.Failed -> { onBusy(false); onMessage(context.getString(R.string.drive_error)) }
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = daily, enabled = enabled, role = Role.Switch) { on ->
                if (on) start(DriveAction.ENABLE) else {
                    settings.disable()
                    DriveBackupWorker.cancel(context)
                    refresh++
                }
            }
            .testTag("drive_daily"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(stringResource(R.string.drive_daily), modifier = Modifier.weight(1f))
        Switch(checked = daily, onCheckedChange = null, enabled = enabled)
    }
    val status = remember(refresh) { settings.status }
    val last = remember(refresh) { settings.lastSuccess }
    Text(
        when {
            daily && status == DriveBackupStatus.NEEDS_PERMISSION -> stringResource(R.string.drive_needs_permission)
            daily && status == DriveBackupStatus.FAILED -> stringResource(R.string.drive_failed)
            last > 0 -> stringResource(R.string.drive_last,
                java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(last)))
            else -> stringResource(R.string.drive_never)
        },
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.testTag("drive_status")
    )
    OutlinedButton(onClick = { start(DriveAction.BACKUP) }, enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("drive_backup_now")) {
        Text(stringResource(R.string.drive_now))
    }
    OutlinedButton(onClick = { start(DriveAction.LIST) }, enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("drive_restore")) {
        Text(stringResource(R.string.drive_restore))
    }
    files?.let { list ->
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            list.forEach { file ->
                TextButton(
                    onClick = {
                        onBusy(true); onMessage(null)
                        coroutine.launch {
                            try {
                                val token = (DriveAuth.authorize(context, signedIn.email) as? DriveAuth.Result.Token)?.value
                                if (token == null) { onMessage(context.getString(R.string.drive_needs_permission)); return@launch }
                                val text = withContext(Dispatchers.IO) { DriveBackupClient(token).download(file.id) }
                                files = null
                                onRestoreText(text)
                            } catch (c: CancellationException) { throw c } catch (e: Exception) {
                                onMessage(failText(e))
                            } finally { onBusy(false) }
                        }
                    },
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("drive_file_${file.id}")
                ) {
                    Text(file.name.removeSuffix(".json") + " · " + file.modifiedTime.take(10), modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}
