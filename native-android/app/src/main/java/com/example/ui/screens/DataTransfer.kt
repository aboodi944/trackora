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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Clear local data" stays hidden until signing in restores assets from the cloud.
 * Without that restore, clearing this device would leave an empty workspace.
 */
internal const val LOCAL_CLEAR_ENABLED = false

internal fun readLimitedBytes(context: Context, uri: Uri, limit: Int): ByteArray? {
    context.contentResolver.openInputStream(uri)?.use { input ->
        val bytes = input.readNBytesCompat(limit + 1)
        return if (bytes.size > limit) null else bytes
    }
    throw java.io.IOException("No input stream")
}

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

internal fun writeBytes(context: Context, uri: Uri, bytes: ByteArray) {
    context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DataTransferScreen(viewModel: AssetViewModel, onBack: () -> Unit, backupSection: @Composable () -> Unit = {}) {
    val state by viewModel.inventoryState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val coroutine = rememberCoroutineScope()
    val financials = rememberFinancialsRepository()
    var notice by remember(state.scope, state.generation) { mutableStateOf<String?>(null) }
    var error by remember(state.scope, state.generation) { mutableStateOf<String?>(null) }
    var preview by remember(state.scope, state.generation) { mutableStateOf<ImportPreview?>(null) }
    var previewState by remember(state.scope, state.generation) { mutableStateOf(state) }
    var progress by remember(state.scope, state.generation) { mutableStateOf<Int?>(null) }
    val tooBig = stringResource(R.string.data_file_too_big)
    val failed = stringResource(R.string.data_file_failed)
    val active = state.assets.filter { it.workspaceId == state.scope.id && !it.isArchived }
    val today = LicenseRules.today()
    var exportCount by remember { mutableStateOf(0) }
    val exportedMessage = stringResource(R.string.data_exported, exportCount)
    var clearStep by remember { mutableIntStateOf(0) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val opened = viewModel.inventoryState.value
        coroutine.launch {
            try {
                val rows = opened.assets.filter { it.workspaceId == opened.scope.id && !it.isArchived }
                val fin = financials.all(opened.scope).first()
                val specs = com.example.data.SpecsRepository(com.example.data.AppDatabase.getDatabase(context)).all(opened.scope).first()
                withContext(Dispatchers.IO) { writeText(context, uri, AssetCsv.export(rows, fin, specs)) }
                exportCount = rows.size
                notice = null; error = null
                notice = "export:${rows.size}"
            } catch (c: CancellationException) { throw c } catch (_: Exception) { error = failed }
        }
    }
    val xlsxLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val opened = viewModel.inventoryState.value
        coroutine.launch {
            try {
                val db = com.example.data.AppDatabase.getDatabase(context)
                val rows = opened.assets.filter { it.workspaceId == opened.scope.id && !it.isArchived }
                val fin = financials.all(opened.scope).first()
                val specs = com.example.data.SpecsRepository(db).all(opened.scope).first()
                val licenses = com.example.data.LicenseRepository(db).licenses(opened.scope).first()
                val custody = com.example.data.LoanRepository(db).loans(opened.scope).first()
                val audits = com.example.data.AuditDatabase.get(context).dao().history(opened.scope.id)
                val bytes = com.example.data.AssetXlsx.buildWorkbook(rows, fin, specs, licenses, custody, audits)
                withContext(Dispatchers.IO) { writeBytes(context, uri, bytes) }
                exportCount = rows.size
                notice = null; error = null
                notice = "export:${rows.size}"
            } catch (c: CancellationException) { throw c } catch (_: Exception) { error = failed }
        }
    }
    val templateLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        coroutine.launch {
            try { withContext(Dispatchers.IO) { writeText(context, uri, AssetCsv.template()) } }
            catch (c: CancellationException) { throw c } catch (_: Exception) { error = failed }
        }
    }
    val templateXlsxLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        coroutine.launch {
            try { withContext(Dispatchers.IO) { writeBytes(context, uri, com.example.data.AssetXlsx.template()) } }
            catch (c: CancellationException) { throw c } catch (_: Exception) { error = failed }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val opened = viewModel.inventoryState.value
        coroutine.launch {
            try {
                val bytes = withContext(Dispatchers.IO) { readLimitedBytes(context, uri, AssetCsv.MAX_BYTES) }
                if (bytes == null) { error = tooBig; return@launch }
                val text = if (com.example.data.XlsxReader.isXlsx(bytes)) {
                    com.example.data.CsvCodec.write(com.example.data.XlsxReader.firstSheetRows(bytes))
                } else String(bytes, Charsets.UTF_8)
                val tags = opened.assets.filter { it.workspaceId == opened.scope.id }.map { it.assetTag }.toSet()
                val result = withContext(Dispatchers.Default) { AssetCsv.preview(text, tags) }
                if (viewModel.isStillOpen(opened)) { preview = result; previewState = opened; notice = null; error = null }
            } catch (c: CancellationException) { throw c } catch (_: Exception) { error = failed }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.data_title), fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = progress == null, modifier = Modifier.testTag("data_back")) {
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
            val shownNotice = notice?.let { if (it.startsWith("export:")) exportedMessage else it }
            shownNotice?.let { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("data_notice")) }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("data_error")) }
            SectionCard(stringResource(R.string.data_export_title), stringResource(R.string.data_export_body)) {
                Button(onClick = { exportLauncher.launch("trackora-devices-$today.csv") }, enabled = progress == null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("data_export")) {
                    Text(stringResource(R.string.data_export) + " · " + active.size)
                }
                OutlinedButton(onClick = { xlsxLauncher.launch("trackora-workbook-$today.xlsx") }, enabled = progress == null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("data_export_xlsx")) {
                    Text(stringResource(R.string.data_export_xlsx) + " · " + active.size)
                }
            }
            SectionCard(stringResource(R.string.data_import_title), stringResource(R.string.data_import_body)) {
                OutlinedButton(onClick = { templateLauncher.launch("trackora-template.csv") }, enabled = progress == null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("data_template")) {
                    Text(stringResource(R.string.data_template))
                }
                OutlinedButton(onClick = { templateXlsxLauncher.launch("trackora-template.xlsx") }, enabled = progress == null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("data_template_xlsx")) {
                    Text(stringResource(R.string.data_template_xlsx))
                }
                Button(onClick = { importLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "application/csv", "application/octet-stream", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) },
                    enabled = progress == null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("data_choose_file")) {
                    Text(stringResource(R.string.data_choose_file))
                }
                preview?.let { p ->
                    val limit = viewModel.planLimit()
                    ImportPreviewPanel(
                        preview = p, progress = progress,
                        planLimit = limit,
                        planRemaining = limit?.let { (it - viewModel.activeDeviceCount()).coerceAtLeast(0) },
                        onCancel = { preview = null },
                        onConfirm = {
                            val opened = previewState
                            if (!viewModel.isStillOpen(opened)) { preview = null; return@ImportPreviewPanel }
                            progress = 0
                            coroutine.launch {
                                try {
                                    val outcome = DeviceImporter(
                                        create = { draft -> viewModel.createImported(opened, draft) },
                                        financials = financials, scope = opened.scope,
                                        isCurrent = { viewModel.isStillOpen(opened) },
                                        specs = com.example.data.SpecsRepository(com.example.data.AppDatabase.getDatabase(context))
                                    ).run(p) { progress = it }
                                    preview = null
                                    notice = if (outcome.interrupted) context.getString(R.string.data_import_interrupted, outcome.created)
                                    else context.getString(R.string.data_imported, outcome.created, outcome.skipped, outcome.failed)
                                } catch (c: CancellationException) { throw c } catch (_: Exception) { error = failed } finally { progress = null }
                            }
                        }
                    )
                }
            }
            backupSection()
            if (LOCAL_CLEAR_ENABLED) SectionCard(stringResource(R.string.clear_title), stringResource(R.string.clear_body)) {
                OutlinedButton(
                    onClick = {
                        coroutine.launch {
                            val db = com.example.data.AppDatabase.getDatabase(context)
                            val check = withContext(Dispatchers.IO) { com.example.data.LocalDataReset.check(db) }
                            if (check.allowed) { error = null; clearStep = 1 }
                            else { notice = null; error = context.getString(R.string.clear_blocked, check.total) }
                        }
                    },
                    enabled = progress == null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("data_clear_local")
                ) { Text(stringResource(R.string.clear_button)) }
            }
            if (clearStep == 1) AlertDialog(
                onDismissRequest = { clearStep = 0 },
                title = { Text(stringResource(R.string.clear_confirm1_title)) },
                text = { Text(stringResource(R.string.clear_confirm1_body)) },
                confirmButton = { TextButton(onClick = { clearStep = 2 }) { Text(stringResource(R.string.clear_continue)) } },
                dismissButton = { TextButton(onClick = { clearStep = 0 }) { Text(stringResource(R.string.cancel)) } }
            )
            if (clearStep == 2) AlertDialog(
                onDismissRequest = { clearStep = 0 },
                title = { Text(stringResource(R.string.clear_confirm2_title)) },
                text = { Text(stringResource(R.string.clear_confirm2_body)) },
                confirmButton = {
                    TextButton(onClick = {
                        clearStep = 0
                        coroutine.launch {
                            val db = com.example.data.AppDatabase.getDatabase(context)
                            when (val outcome = com.example.data.LocalDataReset.clear(db)) {
                                is com.example.data.LocalDataReset.Outcome.Cleared -> { error = null; notice = context.getString(R.string.clear_done) }
                                is com.example.data.LocalDataReset.Outcome.Blocked -> { notice = null; error = context.getString(R.string.clear_blocked, outcome.check.total) }
                                com.example.data.LocalDataReset.Outcome.Failed -> { notice = null; error = context.getString(R.string.clear_failed) }
                            }
                        }
                    }) { Text(stringResource(R.string.clear_button)) }
                },
                dismissButton = { TextButton(onClick = { clearStep = 0 }) { Text(stringResource(R.string.cancel)) } }
            )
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
private fun ImportPreviewPanel(preview: ImportPreview, progress: Int?, onCancel: () -> Unit, onConfirm: () -> Unit,
    planRemaining: Int? = null, planLimit: Int? = null) {
    Column(Modifier.fillMaxWidth().testTag("data_preview"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.data_preview, preview.rows.size, preview.duplicates.size, preview.errors.size),
            fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("data_preview_summary"))
        preview.errors.take(20).forEach { e ->
            Text(stringResource(R.string.data_problem_line, e.line, problemText(e.problem), e.detail),
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (preview.errors.size > 20) Text(stringResource(R.string.data_more_problems, preview.errors.size - 20),
            style = MaterialTheme.typography.bodySmall)
        if (planRemaining != null && planLimit != null && preview.rows.size > planRemaining) {
            Text(stringResource(R.string.plans_import_over, planLimit, planRemaining),
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("data_plan_limit"))
        }
        if (progress != null) {
            Text(stringResource(R.string.data_importing, progress, preview.rows.size), modifier = Modifier.testTag("data_progress"))
        } else {
            Button(onClick = onConfirm, enabled = preview.canImport,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("data_import_confirm")) {
                Text(stringResource(R.string.data_import_confirm, preview.rows.size))
            }
            TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.data_import_cancel))
            }
        }
    }
}
