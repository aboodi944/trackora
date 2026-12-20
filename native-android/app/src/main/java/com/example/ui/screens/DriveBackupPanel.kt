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
import com.example.ui.WorkspaceInventoryState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class DriveAction { BACKUP, ENABLE, LIST }

internal data class DriveRequest(
    val action: DriveAction,
    val opened: WorkspaceInventoryState,
    val identity: AssetViewModel.AuthState.SignedIn
) {
    fun isCurrent(auth: AssetViewModel.AuthState, isStillOpen: (WorkspaceInventoryState) -> Boolean): Boolean =
        isStillOpen(opened) && (opened.scope as? WorkspaceScope.Account)?.uid == identity.uid && auth == identity
}

@Composable
internal fun DriveBackupPanel(
    viewModel: AssetViewModel,
    enabled: Boolean,
    onBusy: (Boolean) -> Unit,
    onMessage: (String?) -> Unit,
    onRestoreText: suspend (String?, WorkspaceInventoryState) -> Unit
) {
    val context = LocalContext.current
    val coroutine = rememberCoroutineScope()
    val auth by viewModel.authState.collectAsStateWithLifecycle()
    val inventory by viewModel.inventoryState.collectAsStateWithLifecycle()
    val signedIn = auth as? AssetViewModel.AuthState.SignedIn
    val scope = inventory.scope

    val settings = remember { DriveBackupSettings(context) }
    var refresh by remember { mutableIntStateOf(0) }
    var files by remember(scope, inventory.generation, signedIn) { mutableStateOf<List<DriveFile>?>(null) }
    var pendingAction by remember { mutableStateOf<DriveRequest?>(null) }
    val daily = remember(refresh, scope) { settings.enabled && settings.workspaceId == scope.id }

    fun failText(e: Exception): String = context.getString(
        if (e is DriveException && (e.status == 401 || e.status == 403)) R.string.drive_needs_permission else R.string.drive_error)

    fun isCurrent(request: DriveRequest): Boolean =
        request.isCurrent(viewModel.authState.value, viewModel::isStillOpen)

    fun expired() = onMessage(context.getString(R.string.restore_workspace_changed))

    fun perform(request: DriveRequest, token: String) {
        if (!isCurrent(request)) { onBusy(false); expired(); return }
        val opened = request.opened
        val action = request.action
        onBusy(true); onMessage(null)
        coroutine.launch {
            try {
                if (!isCurrent(request)) { expired(); return@launch }
                when (action) {
                    DriveAction.ENABLE, DriveAction.BACKUP -> {
                        if (action == DriveAction.ENABLE) {
                            settings.enable(opened.scope.id, request.identity.email)
                            DriveBackupWorker.schedule(context)
                        }
                        DriveBackupRunner.run(context, opened.scope.id, token)
                        if (!isCurrent(request)) { expired(); return@launch }
                        settings.record(DriveBackupStatus.OK)
                        onMessage(context.getString(R.string.drive_done))
                    }
                    DriveAction.LIST -> {
                        val list = withContext(Dispatchers.IO) {
                            if (!isCurrent(request)) return@withContext null
                            DriveBackupClient(token).list().take(DriveBackupClient.KEEP)
                        }
                        if (list == null || !isCurrent(request)) { expired(); return@launch }
                        files = list
                        if (list.isEmpty()) onMessage(context.getString(R.string.drive_restore_empty))
                    }
                }
            } catch (c: CancellationException) { throw c } catch (e: Exception) {
                if (isCurrent(request)) {
                    if (action != DriveAction.LIST) settings.record(DriveBackupStatus.FAILED)
                    onMessage(failText(e))
                } else expired()
            } finally {
                refresh++
                onBusy(false)
            }
        }
    }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val request = pendingAction
        pendingAction = null
        if (request == null || !isCurrent(request)) { onBusy(false); expired(); return@rememberLauncherForActivityResult }
        val token = DriveAuth.tokenFrom(context, result.data)
        if (token != null) perform(request, token)
        else { onBusy(false); onMessage(context.getString(R.string.drive_permission_denied)) }
    }

    fun start(action: DriveAction) {
        // Bind to the displayed scope and identity, not a state re-read after authorization.
        if (pendingAction != null || signedIn == null) return
        val request = DriveRequest(action, inventory, signedIn)
        if (!isCurrent(request)) { expired(); return }
        onBusy(true); onMessage(null)
        coroutine.launch {
            var waitingForConsent = false
            var handedToPerform = false
            try {
                val result = DriveAuth.authorize(context, request.identity.email)
                if (!isCurrent(request)) { expired(); return@launch }
                when (result) {
                    is DriveAuth.Result.Token -> { handedToPerform = true; perform(request, result.value) }
                    is DriveAuth.Result.NeedsConsent -> {
                        pendingAction = request
                        try {
                            consent.launch(IntentSenderRequest.Builder(result.intent.intentSender).build())
                            waitingForConsent = true
                        } catch (_: Exception) {
                            pendingAction = null
                            onMessage(context.getString(R.string.drive_error))
                        }
                    }
                    DriveAuth.Result.Failed -> onMessage(context.getString(R.string.drive_error))
                }
            } catch (c: CancellationException) { throw c } catch (e: Exception) {
                if (isCurrent(request)) onMessage(failText(e)) else expired()
            } finally {
                if (!waitingForConsent && !handedToPerform) onBusy(false)
            }
        }
    }

    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
    Text(stringResource(R.string.drive_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    if (signedIn == null || scope !is WorkspaceScope.Account) {
        Text(stringResource(R.string.drive_sign_in), style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag("drive_sign_in"))
        return
    }
    Text(stringResource(R.string.drive_body), style = MaterialTheme.typography.bodySmall)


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
                        val request = DriveRequest(DriveAction.LIST, inventory, signedIn)
                        if (!isCurrent(request)) { expired(); return@TextButton }
                        onBusy(true); onMessage(null)
                        coroutine.launch {
                            try {
                                val token = (DriveAuth.authorize(context, request.identity.email) as? DriveAuth.Result.Token)?.value
                                if (!isCurrent(request)) { expired(); return@launch }
                                if (token == null) { onMessage(context.getString(R.string.drive_needs_permission)); return@launch }
                                val text = withContext(Dispatchers.IO) {
                                    if (!isCurrent(request)) return@withContext null
                                    DriveBackupClient(token).download(file.id)
                                }
                                if (!isCurrent(request)) { expired(); return@launch }
                                files = null
                                onRestoreText(text, request.opened)
                            } catch (c: CancellationException) { throw c } catch (e: Exception) {
                                if (isCurrent(request)) onMessage(failText(e)) else expired()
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
