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
import com.example.BuildConfig
import com.example.R
import com.example.data.AppDatabase
import com.example.data.AuditDatabase
import com.example.data.LicenseRules
import com.example.data.PeopleDatabase
import com.example.data.WorkspaceBackup
import com.example.ui.AssetViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BackupSection(viewModel: AssetViewModel) {
    val context = LocalContext.current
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
    SectionCard(stringResource(R.string.backup_title), stringResource(R.string.backup_body)) {
        Button(onClick = { launcher.launch("trackora-backup-${LicenseRules.today()}.json") }, enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("backup_create")) {
            Text(stringResource(R.string.backup_create))
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("backup_message")) }
    }
}
