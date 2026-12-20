package com.example.ui.screens

import android.os.Looper
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.data.SavedAssetView
import com.example.data.SavedAssetViewStore
import com.example.data.ViewSaveResult
import com.example.ui.AssetViewModel
import com.example.ui.WorkspaceInventoryState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

// Production uses real IO; Compose tests can control coroutine scheduling while retaining the real store.
internal val LocalSavedViewsIoDispatcher = staticCompositionLocalOf<CoroutineDispatcher> { Dispatchers.IO }

// Debug-only phase trace: no workspace, view name, query, exception message or user data.
private val savedViewTraceSequence = AtomicInteger()

private fun savedViewUiPhase(operation: String, phase: String) {
    if (BuildConfig.DEBUG) {
        Log.d("TrackoraSavedViews", "$operation:$phase:main_thread=${Looper.myLooper() == Looper.getMainLooper()}")
    }
}
private suspend fun <T> savedViewIo(
    dispatcher: CoroutineDispatcher,
    operation: String,
    block: () -> T
): T {
    val traceId = if (BuildConfig.DEBUG) savedViewTraceSequence.incrementAndGet() else 0
    fun phase(value: String) {
        if (BuildConfig.DEBUG) Log.d("TrackoraSavedViews", "$traceId:$operation:$value")
    }
    phase("request")
    try {
        val value = withContext(dispatcher) {
            phase("io_start")
            try {
                block()
            } finally {
                phase("io_end")
            }
        }
        phase("ui_resume")
        return value
    } catch (cancelled: CancellationException) {
        phase("cancelled")
        throw cancelled
    } catch (failure: Exception) {
        phase("failed")
        throw failure
    }
}

@Composable
internal fun SavedViewsDialog(
    state: WorkspaceInventoryState,
    viewModel: AssetViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val store = remember(context) { SavedAssetViewStore(context) }
    val ioDispatcher = LocalSavedViewsIoDispatcher.current
    val scope = rememberCoroutineScope()
    var views by remember(state.scope, state.generation) { mutableStateOf<List<SavedAssetView>>(emptyList()) }
    var name by remember(state.scope, state.generation) { mutableStateOf("") }
    var error by remember(state.scope, state.generation) { mutableStateOf<Int?>(null) }
    var busy by remember(state.scope, state.generation) { mutableStateOf(true) }
    var loaded by remember(state.scope, state.generation) { mutableStateOf(false) }
    var loadAttempt by remember(state.scope, state.generation) { mutableStateOf(0) }
    fun isCurrent(): Boolean {
        val current = viewModel.inventoryState.value
        return current.scope == state.scope && current.generation == state.generation
    }

    fun storageFailed() {
        if (!isCurrent()) return
        loaded = false
        views = emptyList()
        error = R.string.saved_views_storage_error
    }

    suspend fun reload() {
        try {
            val result = savedViewIo(ioDispatcher, "load") { store.load(state.scope) }
            val current = isCurrent()
            savedViewUiPhase("load", "current=$current")
            if (!current) return
            views = result
            loaded = true
            error = null
            savedViewUiPhase("load", "state_committed")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            storageFailed()
        }
    }

    LaunchedEffect(state.scope, state.generation, loadAttempt) {
        // Explicit Android UI boundary: the store still runs on IO, and all
        // post-IO Compose state writes (including finally) resume on main.
        // The enclosing effect's cancellation and workspace guard remain intact.
        withContext(Dispatchers.Main.immediate) {
            busy = true
            loaded = false
            error = null
            try {
                reload()
            } finally {
                if (isCurrent()) {
                    busy = false
                    savedViewUiPhase("load", "busy_cleared")
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("saved_views_dialog"),
        title = { Text(stringResource(R.string.saved_views_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(stringResource(R.string.saved_views_device_hint), style = MaterialTheme.typography.bodySmall)
                if (busy) {
                    Text(stringResource(R.string.saved_views_loading))
                } else if (loaded && views.isEmpty() && error == null) {
                    Text(stringResource(R.string.saved_views_empty), style = MaterialTheme.typography.bodyMedium)
                }
                views.forEach { saved ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        TextButton(
                            onClick = {
                                if (!busy && loaded && isCurrent() && viewModel.applySavedView(state.scope, state.generation, saved)) onDismiss()
                            },
                            enabled = !busy && loaded, modifier = Modifier.weight(1f).testTag("saved_view_apply_${saved.name}")
                        ) {
                            Text(saved.name, modifier = Modifier.fillMaxWidth(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(
                            onClick = {
                                if (busy || !loaded || !isCurrent()) return@IconButton
                                busy = true
                                error = null
                                scope.launch(Dispatchers.Main.immediate) {
                                    try {
                                        val removed = savedViewIo(ioDispatcher, "remove") { store.remove(state.scope, saved.name) }
                                        val current = isCurrent()
                                        savedViewUiPhase("remove", "current=$current")
                                        if (!current) return@launch
                                        if (removed) reload() else storageFailed()
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        storageFailed()
                                    } finally {
                                        if (isCurrent()) {
                                            busy = false
                                            savedViewUiPhase("remove", "busy_cleared")
                                        }
                                    }
                                }
                            }, enabled = !busy && loaded, modifier = Modifier.testTag("saved_view_remove_${saved.name}")
                        ) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = stringResource(R.string.saved_views_remove, saved.name))
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        if (!busy && loaded && isCurrent()) {
                            if (it.length <= SavedAssetView.MAX_NAME) name = it
                            error = null
                        }
                    },
                    label = { Text(stringResource(R.string.saved_views_name)) },
                    singleLine = true, enabled = !busy && loaded,
                    modifier = Modifier.fillMaxWidth().testTag("saved_view_name")
                )
                error?.let { message ->
                    Text(stringResource(message), color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("saved_view_error"))
                }
                if (!busy && !loaded && error == R.string.saved_views_storage_error) {
                    TextButton(
                        onClick = {
                            if (busy || !isCurrent()) return@TextButton
                            busy = true
                            loadAttempt++
                        },
                        modifier = Modifier.testTag("saved_view_retry")
                    ) {
                        Text(stringResource(R.string.saved_views_retry))
                    }
                }
                Button(
                    onClick = {
                        val latest = viewModel.inventoryState.value
                        if (busy || !loaded || !isCurrent()) return@Button
                        val saved = SavedAssetView(name, latest.searchQuery, latest.selectedCategory,
                            latest.selectedAvailability, latest.showArchived)
                        busy = true
                        error = null
                        scope.launch(Dispatchers.Main.immediate) {
                            try {
                                val result = savedViewIo(ioDispatcher, "save") { store.save(state.scope, saved) }
                                val current = isCurrent()
                                savedViewUiPhase("save", "current=$current")
                                if (!current) return@launch
                                when (result) {
                                    ViewSaveResult.SAVED -> {
                                        reload()
                                        if (isCurrent()) name = ""
                                    }
                                    ViewSaveResult.DUPLICATE -> error = R.string.saved_views_duplicate
                                    ViewSaveResult.LIMIT -> error = R.string.saved_views_limit
                                    ViewSaveResult.INVALID -> error = R.string.saved_views_invalid
                                    ViewSaveResult.STORAGE_ERROR -> storageFailed()
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                storageFailed()
                            } finally {
                                if (isCurrent()) {
                                    busy = false
                                    savedViewUiPhase("save", "busy_cleared")
                                }
                            }
                        }
                    },
                    enabled = !busy && loaded && name.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().testTag("saved_view_save")
                ) {
                    Text(stringResource(R.string.saved_views_save))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.saved_views_close)) }
        }
    )
}
