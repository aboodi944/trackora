package com.example.ui.screens

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.AssetCsv
import com.example.data.DeviceImporter
import com.example.data.ImportPreview
import com.example.data.ImportProblem
import com.example.data.LicenseRules
import com.example.ui.AssetViewModel
import com.example.ui.WorkspaceInventoryState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun readLimitedText(context: Context, uri: Uri, limit: Int): String? {
    context.contentResolver.openInputStream(uri)?.use { input ->
        val bytes = input.readNBytesCompat(limit + 1)
        if (bytes.size > limit) return null
        return String(bytes, Charsets.UTF_8)
    }
    throw java.io.IOException("No input stream")
}

private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (out.size() < max) {
        val read = read(buffer, 0, minOf(buffer.size, max - out.size()))
        if (read < 0) break
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

internal fun writeText(context: Context, uri: Uri, text: String) {
    context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
        ?: throw java.io.IOException("No output stream")
}

@Composable
internal fun problemText(problem: ImportProblem): String = stringResource(when (problem) {
    ImportProblem.FILE_EMPTY -> R.string.data_problem_file_empty
    ImportProblem.TOO_MANY_ROWS -> R.string.data_problem_too_many
    ImportProblem.MISSING_COLUMNS -> R.string.data_problem_columns
    ImportProblem.EXTRA_COLUMNS -> R.string.data_problem_extra
    ImportProblem.UNREADABLE -> R.string.data_problem_unreadable
    ImportProblem.TAG_REQUIRED -> R.string.data_problem_tag
    ImportProblem.MANUFACTURER_REQUIRED -> R.string.data_problem_manufacturer
    ImportProblem.MODEL_REQUIRED -> R.string.data_problem_model
    ImportProblem.TOO_LONG -> R.string.data_problem_long
    ImportProblem.BAD_STATUS -> R.string.data_problem_status
    ImportProblem.ASSIGNED_NEEDS_CUSTODY -> R.string.data_problem_assigned
    ImportProblem.BAD_DATE -> R.string.data_problem_date
    ImportProblem.BAD_NUMBER -> R.string.data_problem_number
    ImportProblem.DUPLICATE_IN_FILE -> R.string.data_problem_duplicate
    ImportProblem.BAD_SPEC -> R.string.data_problem_spec
})

private data class PendingImport(val opened: WorkspaceInventoryState, val preview: ImportPreview)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DataTransferScreen(viewModel: AssetViewModel, onBack: () -> Unit, backupSection: @Composable () -> Unit = {}) {
    val state by viewModel.inventoryState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val coroutine = rememberCoroutineScope()
    val financials = rememberFinancialsRepository()
    var notice by remember(state.scope, state.generation) { mutableStateOf<String?>(null) }
    var error by remember(state.scope, state.generation) { mutableStateOf<String?>(null) }
    var pendingImport by remember(state.scope, state.generation) { mutableStateOf<PendingImport?>(null) }
    var progress by remember { mutableStateOf<Int?>(null) }
    var fileBusy by remember { mutableStateOf(false) }
    val exportPicker = remember { ScopedDocumentPicker() }
    val importPicker = remember { ScopedDocumentPicker() }
    val fileIdle = progress == null && !fileBusy && !exportPicker.isPending && !importPicker.isPending
    val expired = stringResource(R.string.data_request_expired)
    val tooBig = stringResource(R.string.data_file_too_big)
    val failed = stringResource(R.string.data_file_failed)
    val active = state.assets.filter { it.workspaceId == state.scope.id && !it.isArchived }
    val today = LicenseRules.today()
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val opened = exportPicker.consume(uri != null, viewModel::isStillOpen)
        if (uri == null) return@rememberLauncherForActivityResult
        if (opened == null) { error = expired; return@rememberLauncherForActivityResult }
        fileBusy = true
        coroutine.launch {
            try {
                if (!viewModel.isStillOpen(opened)) { error = expired; return@launch }
                val rows = opened.assets.filter { it.workspaceId == opened.scope.id && !it.isArchived }
                val fin = financials.all(opened.scope).first()
                val specs = com.example.data.SpecsRepository(com.example.data.AppDatabase.getDatabase(context)).all(opened.scope).first()
                val saved = withContext(Dispatchers.IO) {
                    val csv = AssetCsv.export(rows, fin, specs)
                    if (!viewModel.isStillOpen(opened)) false else { writeText(context, uri, csv); true }
                }
                if (saved && viewModel.isStillOpen(opened)) {
                    error = null
                    notice = context.getString(R.string.data_exported, rows.size)
                } else error = expired
            } catch (c: CancellationException) { throw c } catch (_: Exception) { error = failed }
            finally { fileBusy = false }
        }
    }
    val templateLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        coroutine.launch {
            try { withContext(Dispatchers.IO) { writeText(context, uri, AssetCsv.template()) } }
            catch (c: CancellationException) { throw c } catch (_: Exception) { error = failed }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val opened = importPicker.consume(uri != null, viewModel::isStillOpen)
        if (uri == null) return@rememberLauncherForActivityResult
        if (opened == null) { error = expired; return@rememberLauncherForActivityResult }
        fileBusy = true
        coroutine.launch {
            try {
                if (!viewModel.isStillOpen(opened)) { error = expired; return@launch }
                val text = withContext(Dispatchers.IO) {
                    if (!viewModel.isStillOpen(opened)) null else readLimitedText(context, uri, AssetCsv.MAX_BYTES)
                }
                if (!viewModel.isStillOpen(opened)) { error = expired; return@launch }
                if (text == null) { error = tooBig; return@launch }
                val tags = opened.assets.filter { it.workspaceId == opened.scope.id }.map { it.assetTag }.toSet()
                val result = withContext(Dispatchers.Default) { AssetCsv.preview(text, tags) }
                if (viewModel.isStillOpen(opened)) { pendingImport = PendingImport(opened, result); notice = null; error = null }
                else error = expired
            } catch (c: CancellationException) { throw c } catch (_: Exception) { error = failed }
            finally { fileBusy = false }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.data_title), fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = fileIdle, modifier = Modifier.testTag("data_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.data_back))
                    }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).verticalScroll(rememberScrollState())
                .testTag("data_screen"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            notice?.let { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("data_notice")) }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("data_error")) }
            SectionCard(stringResource(R.string.data_export_title), stringResource(R.string.data_export_body)) {
                Button(onClick = {
                    if (!viewModel.isStillOpen(state)) error = expired
                    else if (!exportPicker.launch(state) { exportLauncher.launch("trackora-devices-$today.csv") }) error = failed
                }, enabled = fileIdle,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("data_export")) {
                    Text(stringResource(R.string.data_export) + " · " + active.size)
                }
            }
            SectionCard(stringResource(R.string.data_import_title), stringResource(R.string.data_import_body)) {
                OutlinedButton(onClick = { templateLauncher.launch("trackora-template.csv") }, enabled = fileIdle,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("data_template")) {
                    Text(stringResource(R.string.data_template))
                }
                Button(onClick = {
                    pendingImport = null
                    if (!viewModel.isStillOpen(state)) error = expired
                    else if (!importPicker.launch(state) {
                        importLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "application/csv", "application/octet-stream"))
                    }) error = failed
                }, enabled = fileIdle, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("data_choose_file")) {
                    Text(stringResource(R.string.data_choose_file))
                }
                pendingImport?.let { (opened, p) ->
                    ImportPreviewPanel(
                        preview = p, progress = progress, idle = fileIdle,
                        onCancel = { pendingImport = null },
                        onConfirm = {
                            if (!viewModel.isStillOpen(opened)) { pendingImport = null; error = expired; return@ImportPreviewPanel }
                            progress = 0
                            coroutine.launch {
                                try {
                                    val outcome = DeviceImporter(
                                        create = { draft -> viewModel.createImported(opened, draft) },
                                        financials = financials, scope = opened.scope,
                                        isCurrent = { viewModel.isStillOpen(opened) },
                                        specs = com.example.data.SpecsRepository(com.example.data.AppDatabase.getDatabase(context))
                                    ).run(p) { progress = it }
                                    pendingImport = null
                                    notice = if (outcome.interrupted) context.getString(R.string.data_import_interrupted, outcome.created)
                                    else context.getString(R.string.data_imported, outcome.created, outcome.skipped, outcome.failed)
                                } catch (c: CancellationException) { throw c } catch (_: Exception) { error = failed } finally { progress = null }
                            }
                        }
                    )
                }
            }
            backupSection()
        }
    }
}

@Composable
internal fun SectionCard(title: String, body: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.Bold)
            Text(body, style = MaterialTheme.typography.bodySmall)
            content()
        }
    }
}

@Composable
private fun ImportPreviewPanel(preview: ImportPreview, progress: Int?, idle: Boolean, onCancel: () -> Unit, onConfirm: () -> Unit) {
    Column(Modifier.fillMaxWidth().testTag("data_preview"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.data_preview, preview.rows.size, preview.duplicates.size, preview.errors.size),
            fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("data_preview_summary"))
        preview.errors.take(20).forEach { e ->
            Text(stringResource(R.string.data_problem_line, e.line, problemText(e.problem), e.detail),
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (preview.errors.size > 20) Text(stringResource(R.string.data_more_problems, preview.errors.size - 20),
            style = MaterialTheme.typography.bodySmall)
        if (progress != null) {
            Text(stringResource(R.string.data_importing, progress, preview.rows.size), modifier = Modifier.testTag("data_progress"))
        } else {
            Button(onClick = onConfirm, enabled = idle && preview.canImport,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("data_import_confirm")) {
                Text(stringResource(R.string.data_import_confirm, preview.rows.size))
            }
            TextButton(onClick = onCancel, enabled = idle, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.data_import_cancel))
            }
        }
    }
}
