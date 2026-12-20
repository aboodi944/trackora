package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.R
import com.example.data.AppDatabase
import com.example.data.AuditDatabase
import com.example.data.LicenseRules
import com.example.data.PeopleDatabase
import com.example.data.WorkspaceBackup
import com.example.data.RestoreCheck
import com.example.data.BackupRestoreResult
import com.example.ui.AssetViewModel
import com.example.ui.WorkspaceInventoryState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class PendingBackup(
    val opened: WorkspaceInventoryState,
    val document: org.json.JSONObject,
    val counts: Map<String, Int>
)

@Composable
fun BackupSection(viewModel: AssetViewModel) {
    val context = LocalContext.current
    val state by viewModel.inventoryState.collectAsStateWithLifecycle()
    val coroutine = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val opened = viewModel.inventoryState.value
        busy = true
        coroutine.launch {
            try {
                val total = withContext(Dispatchers.IO) {
                    val id = opened.scope.id
                    val doc = WorkspaceBackup.document(id, System.currentTimeMillis(), BuildConfig.VERSION_NAME, mapOf(
                        "inventory" to WorkspaceBackup.dump(AppDatabase.getDatabase(context).openHelper.readableDatabase, id),
                        "people" to WorkspaceBackup.dump(PeopleDatabase.get(context).openHelper.readableDatabase, id),
                        "audits" to WorkspaceBackup.dump(AuditDatabase.get(context).openHelper.readableDatabase, id)
                    ))
                    writeText(context, uri, doc.toString())
                    WorkspaceBackup.counts(doc).values.sum()
                }
                message = context.getString(R.string.backup_saved, total)
            } catch (c: CancellationException) { throw c } catch (_: Exception) {
                message = context.getString(R.string.data_file_failed)
            } finally { busy = false }
        }
    }
    var pending by remember(state.scope, state.generation) { mutableStateOf<PendingBackup?>(null) }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val opened = viewModel.inventoryState.value
        busy = true; message = null; pending = null
        coroutine.launch {
            try {
                val check = withContext(Dispatchers.IO) {
                    val text = readLimitedText(context, uri, 64 * 1024 * 1024) ?: return@withContext null
                    restorer(context, viewModel).check(text, opened.scope.id)
                }
                when (check) {
                    null -> message = context.getString(R.string.data_file_too_big)
                    is RestoreCheck.Ready -> if (viewModel.isStillOpen(opened)) pending = PendingBackup(opened, check.document, check.counts)
                    RestoreCheck.NotBackup -> message = context.getString(R.string.restore_not_backup)
                    RestoreCheck.NewerVersion -> message = context.getString(R.string.restore_newer)
                    RestoreCheck.WorkspaceNotEmpty -> message = context.getString(R.string.restore_not_empty)
                }
            } catch (c: CancellationException) { throw c } catch (_: Exception) {
                message = context.getString(R.string.data_file_failed)
            } finally { busy = false }
        }
    }
    SectionCard(stringResource(R.string.backup_title), stringResource(R.string.backup_body)) {
        Button(onClick = { launcher.launch("trackora-backup-${LicenseRules.today()}.json") }, enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("backup_create")) {
            Text(stringResource(R.string.backup_create))
        }
        androidx.compose.material3.OutlinedButton(onClick = { restoreLauncher.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) },
            enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("backup_restore")) {
            Text(stringResource(R.string.restore_choose))
        }
        Text(stringResource(R.string.restore_body), style = MaterialTheme.typography.bodySmall)
        pending?.let { (opened, doc, counts) ->
            Text(stringResource(R.string.restore_summary, counts.values.sum(), counts["assets"] ?: 0),
                modifier = Modifier.testTag("restore_summary"))
            Button(onClick = {
                if (!viewModel.isStillOpen(opened)) {
                    pending = null
                    message = context.getString(R.string.restore_workspace_changed)
                    return@Button
                }
                busy = true
                coroutine.launch {
                    try {
                        val result = withContext(Dispatchers.IO) {
                            restorer(context, viewModel).restore(doc, opened.scope) { viewModel.isStillOpen(opened) }
                        }
                        message = when (result) {
                            is BackupRestoreResult.Restored -> context.getString(R.string.restore_done, result.records)
                            BackupRestoreResult.WorkspaceChanged -> context.getString(R.string.restore_workspace_changed)
                            BackupRestoreResult.WorkspaceNotEmpty -> context.getString(R.string.restore_not_empty)
                            is BackupRestoreResult.Partial -> context.getString(R.string.restore_partial, result.records)
                            BackupRestoreResult.Failed -> context.getString(R.string.restore_failed)
                        }
                        pending = null
                    } finally { busy = false }
                }
            }, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("restore_confirm")) {
                Text(stringResource(R.string.restore_confirm))
            }
            androidx.compose.material3.TextButton(onClick = { pending = null }, enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.data_import_cancel)) }
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("backup_message")) }
    }
}

private fun restorer(context: android.content.Context, viewModel: AssetViewModel) = viewModel.workspaceRestorer(
    AppDatabase.getDatabase(context),
    mapOf(
        "people" to PeopleDatabase.get(context).openHelper.writableDatabase,
        "audits" to AuditDatabase.get(context).openHelper.writableDatabase
    )
)
