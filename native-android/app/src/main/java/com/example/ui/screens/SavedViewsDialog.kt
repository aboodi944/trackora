package com.example.ui.screens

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
import com.example.R
import com.example.data.SavedAssetView
import com.example.data.SavedAssetViewStore
import com.example.data.ViewSaveResult
import com.example.ui.AssetViewModel
import com.example.ui.WorkspaceInventoryState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Production uses real IO; Compose tests can control coroutine scheduling while retaining the real store.
internal val LocalSavedViewsIoDispatcher = staticCompositionLocalOf<CoroutineDispatcher> { Dispatchers.IO }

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
    // Saved views are one small preferences entry, so the first read happens directly when the
    // dialog opens; background work is only used for writes. This avoids a stuck "Loading" state.
    val initial = remember(state.scope, state.generation) { runCatching { store.load(state.scope) } }
    var views by remember(state.scope, state.generation) { mutableStateOf(initial.getOrDefault(emptyList())) }
    var name by remember(state.scope, state.generation) { mutableStateOf("") }
    var error by remember(state.scope, state.generation) { mutableStateOf<Int?>(if (initial.isFailure) R.string.saved_views_storage_error else null) }
    var busy by remember(state.scope, state.generation) { mutableStateOf(false) }
    fun isCurrent(): Boolean {
        val current = viewModel.inventoryState.value
        return current.scope == state.scope && current.generation == state.generation
    }

    suspend fun reload() {
        val result = withContext(ioDispatcher) { runCatching { store.load(state.scope) } }
        if (!isCurrent()) return
        result.onSuccess { views = it }.onFailure { error = R.string.saved_views_storage_error }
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
                } else if (views.isEmpty() && error == null) {
                    Text(stringResource(R.string.saved_views_empty), style = MaterialTheme.typography.bodyMedium)
                }
                views.forEach { saved ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        TextButton(
                            onClick = {
                                if (viewModel.applySavedView(state.scope, state.generation, saved)) onDismiss()
                            },
                            enabled = !busy, modifier = Modifier.weight(1f).testTag("saved_view_apply_${saved.name}")
                        ) {
                            Text(saved.name, modifier = Modifier.fillMaxWidth(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(
                            onClick = {
                                if (busy || !isCurrent()) return@IconButton
                                busy = true
                                error = null
                                scope.launch {
                                    val removed = withContext(ioDispatcher) { store.remove(state.scope, saved.name) }
                                    if (!isCurrent()) return@launch
                                    if (removed) reload() else error = R.string.saved_views_storage_error
                                    busy = false
                                }
                            }, enabled = !busy, modifier = Modifier.testTag("saved_view_remove_${saved.name}")
                        ) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = stringResource(R.string.saved_views_remove, saved.name))
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        if (it.length <= SavedAssetView.MAX_NAME) name = it
                        error = null
                    },
                    label = { Text(stringResource(R.string.saved_views_name)) },
                    singleLine = true, enabled = !busy,
                    modifier = Modifier.fillMaxWidth().testTag("saved_view_name")
                )
                error?.let { message ->
                    Text(stringResource(message), color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("saved_view_error"))
                }
                Button(
                    onClick = {
                        val latest = viewModel.inventoryState.value
                        if (busy || !isCurrent()) return@Button
                        val saved = SavedAssetView(name, latest.searchQuery, latest.selectedCategory,
                            latest.selectedAvailability, latest.showArchived)
                        busy = true
                        error = null
                        scope.launch {
                            val result = withContext(ioDispatcher) { store.save(state.scope, saved) }
                            if (!isCurrent()) return@launch
                            when (result) {
                                ViewSaveResult.SAVED -> {
                                    reload()
                                    name = ""
                                }
                                ViewSaveResult.DUPLICATE -> error = R.string.saved_views_duplicate
                                ViewSaveResult.LIMIT -> error = R.string.saved_views_limit
                                ViewSaveResult.INVALID -> error = R.string.saved_views_invalid
                                ViewSaveResult.STORAGE_ERROR -> error = R.string.saved_views_storage_error
                            }
                            busy = false
                        }
                    },
                    enabled = !busy && name.isNotBlank(),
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
