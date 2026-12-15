package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AssetAvailability
import com.example.data.AssetCategory
import com.example.data.AssetDraft
import com.example.data.AssetValidationError
import com.example.data.AssetWriteResult
import com.example.ui.AssetViewModel
import com.example.ui.components.labelRes
import com.example.ui.theme.TrackoraMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddEditAssetScreen(
    viewModel: AssetViewModel,
    assetId: String?,
    onNavigateBack: () -> Unit
) {
    var draft by remember { mutableStateOf(AssetDraft()) }
    var initialDraft by remember { mutableStateOf(AssetDraft()) }
    var expectedVersion by remember { mutableStateOf<Long?>(null) }
    var isLoaded by remember { mutableStateOf(assetId == null) }
    var isSaving by remember { mutableStateOf(false) }
    var reloadNonce by remember { mutableIntStateOf(0) }

    var fieldErrors by remember { mutableStateOf<Set<AssetValidationError>>(emptySet()) }
    var duplicateTagError by remember { mutableStateOf(false) }
    var staleVersionConflict by remember { mutableStateOf<Long?>(null) }
    var notFoundError by remember { mutableStateOf(false) }

    var categoryExpanded by remember { mutableStateOf(false) }
    var availabilityExpanded by remember { mutableStateOf(false) }
    var showUnsavedDialog by remember { mutableStateOf(false) }

    val focusManager = LocalFocusManager.current

    LaunchedEffect(assetId, reloadNonce) {
        if (assetId != null) {
            isLoaded = false
            val existing = viewModel.loadAsset(assetId)
            if (existing != null) {
                val loadedDraft = AssetDraft(
                    assetTag = existing.assetTag,
                    manufacturer = existing.manufacturer,
                    model = existing.model,
                    serialNumber = existing.serialNumber,
                    location = existing.location,
                    category = AssetCategory.fromStorageKey(existing.category),
                    availability = AssetAvailability.fromStorageKey(existing.availability)
                )
                draft = loadedDraft
                initialDraft = loadedDraft
                expectedVersion = existing.version
                staleVersionConflict = null
                notFoundError = false
            } else {
                notFoundError = true
            }
            isLoaded = true
        }
    }

    val hasUnsavedChanges = isLoaded && draft != initialDraft

    val requestExit: () -> Unit = {
        if (hasUnsavedChanges) {
            showUnsavedDialog = true
        } else {
            onNavigateBack()
        }
    }

    BackHandler(enabled = hasUnsavedChanges) {
        showUnsavedDialog = true
    }

    val formSessionGeneration = remember { viewModel.inventoryState.value.generation }

    val attemptSave: () -> Unit = {
        if (!isSaving) {
            isSaving = true
            fieldErrors = emptySet()
            duplicateTagError = false
            staleVersionConflict = null
            notFoundError = false
            viewModel.saveAsset(
                assetId = assetId,
                expectedVersion = expectedVersion,
                formSessionGeneration = formSessionGeneration,
                draft = draft
            ) { result ->
                isSaving = false
                when (result) {
                    is AssetWriteResult.Success -> onNavigateBack()
                    is AssetWriteResult.ValidationFailed -> fieldErrors = result.errors
                    AssetWriteResult.DuplicateTag -> duplicateTagError = true
                    is AssetWriteResult.StaleVersion -> staleVersionConflict = result.currentVersion
                    AssetWriteResult.NotFound -> notFoundError = true
                    AssetWriteResult.WorkspaceSessionMismatch -> notFoundError = true
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(if (assetId == null) R.string.add_asset else R.string.edit_asset),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = requestExit,
                        modifier = Modifier.testTag("back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_navigate_back)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        if (!isLoaded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .imePadding()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 600.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AnimatedVisibility(visible = staleVersionConflict != null || notFoundError) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("conflict_banner")
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = if (staleVersionConflict != null) {
                                        stringResource(R.string.error_stale_version, staleVersionConflict ?: 0L)
                                    } else {
                                        stringResource(R.string.error_asset_not_found)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                if (staleVersionConflict != null && assetId != null) {
                                    TextButton(
                                        onClick = { reloadNonce++ },
                                        modifier = Modifier.testTag("reload_latest_button")
                                    ) {
                                        Text(stringResource(R.string.reload_latest))
                                    }
                                }
                            }
                        }
                    }

                    val tagHasError = duplicateTagError || AssetValidationError.TAG_REQUIRED in fieldErrors
                    OutlinedTextField(
                        value = draft.assetTag,
                        onValueChange = {
                            draft = draft.copy(assetTag = it)
                            fieldErrors = fieldErrors - AssetValidationError.TAG_REQUIRED
                            duplicateTagError = false
                        },
                        label = { Text(stringResource(R.string.asset_tag_required)) },
                        isError = tagHasError,
                        supportingText = {
                            val text = when {
                                AssetValidationError.TAG_REQUIRED in fieldErrors -> stringResource(R.string.error_tag_required)
                                duplicateTagError -> stringResource(R.string.error_tag_unique)
                                else -> stringResource(R.string.asset_tag_supporting)
                            }
                            Text(text)
                        },
                        textStyle = TextStyle(fontFamily = TrackoraMonoFontFamily),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Characters,
                            imeAction = ImeAction.Next
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = { focusManager.moveFocus(FocusDirection.Down) }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_asset_tag")
                    )

                    val manufacturerHasError = AssetValidationError.MANUFACTURER_REQUIRED in fieldErrors
                    OutlinedTextField(
                        value = draft.manufacturer,
                        onValueChange = {
                            draft = draft.copy(manufacturer = it)
                            fieldErrors = fieldErrors - AssetValidationError.MANUFACTURER_REQUIRED
                        },
                        label = { Text(stringResource(R.string.manufacturer_required)) },
                        isError = manufacturerHasError,
                        supportingText = if (manufacturerHasError) {
                            { Text(stringResource(R.string.error_manufacturer_required)) }
                        } else {
                            null
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Words,
                            imeAction = ImeAction.Next
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = { focusManager.moveFocus(FocusDirection.Down) }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_manufacturer")
                    )

                    val modelHasError = AssetValidationError.MODEL_REQUIRED in fieldErrors
                    OutlinedTextField(
                        value = draft.model,
                        onValueChange = {
                            draft = draft.copy(model = it)
                            fieldErrors = fieldErrors - AssetValidationError.MODEL_REQUIRED
                        },
                        label = { Text(stringResource(R.string.model_required)) },
                        isError = modelHasError,
                        supportingText = if (modelHasError) {
                            { Text(stringResource(R.string.error_model_required)) }
                        } else {
                            null
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Words,
                            imeAction = ImeAction.Next
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = { focusManager.moveFocus(FocusDirection.Down) }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_model")
                    )

                    OutlinedTextField(
                        value = draft.serialNumber,
                        onValueChange = { draft = draft.copy(serialNumber = it) },
                        label = { Text(stringResource(R.string.serial_number)) },
                        supportingText = { Text(stringResource(R.string.serial_number_supporting)) },
                        textStyle = TextStyle(fontFamily = TrackoraMonoFontFamily),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Ascii,
                            imeAction = ImeAction.Next
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = { focusManager.moveFocus(FocusDirection.Down) }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_serial")
                    )

                    OutlinedTextField(
                        value = draft.location,
                        onValueChange = { draft = draft.copy(location = it) },
                        label = { Text(stringResource(R.string.location)) },
                        supportingText = { Text(stringResource(R.string.location_supporting)) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { focusManager.clearFocus() }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_location")
                    )

                    ExposedDropdownMenuBox(
                        expanded = categoryExpanded,
                        onExpandedChange = { categoryExpanded = it },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = stringResource(draft.category.labelRes()),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.category)) },
                            trailingIcon = {
                                ExposedDropdownMenuDefaults.TrailingIcon(expanded = categoryExpanded)
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                .fillMaxWidth()
                                .testTag("picker_category")
                        )
                        ExposedDropdownMenu(
                            expanded = categoryExpanded,
                            onDismissRequest = { categoryExpanded = false }
                        ) {
                            AssetCategory.entries.forEach { categoryOption ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(categoryOption.labelRes())) },
                                    onClick = {
                                        draft = draft.copy(category = categoryOption)
                                        categoryExpanded = false
                                    },
                                    modifier = Modifier.testTag("category_option_${categoryOption.storageKey}")
                                )
                            }
                        }
                    }

                    ExposedDropdownMenuBox(
                        expanded = availabilityExpanded,
                        onExpandedChange = { availabilityExpanded = it },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = stringResource(draft.availability.labelRes()),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.availability)) },
                            trailingIcon = {
                                ExposedDropdownMenuDefaults.TrailingIcon(expanded = availabilityExpanded)
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                .fillMaxWidth()
                                .testTag("picker_availability")
                        )
                        ExposedDropdownMenu(
                            expanded = availabilityExpanded,
                            onDismissRequest = { availabilityExpanded = false }
                        ) {
                            AssetAvailability.entries.forEach { availabilityOption ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(availabilityOption.labelRes())) },
                                    onClick = {
                                        draft = draft.copy(availability = availabilityOption)
                                        availabilityExpanded = false
                                    },
                                    modifier = Modifier.testTag("availability_option_${availabilityOption.storageKey}")
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TextButton(
                            onClick = requestExit,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("cancel_asset_button")
                        ) {
                            Text(stringResource(R.string.cancel))
                        }
                        Button(
                            onClick = attemptSave,
                            enabled = !isSaving && !notFoundError,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(2f)
                                .height(48.dp)
                                .testTag("save_asset_button")
                        ) {
                            Text(
                                text = stringResource(if (assetId == null) R.string.save else R.string.save_changes),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }
            }
        }
    }

    if (showUnsavedDialog) {
        AlertDialog(
            onDismissRequest = { showUnsavedDialog = false },
            title = { Text(stringResource(R.string.unsaved_changes_title)) },
            text = { Text(stringResource(R.string.unsaved_changes_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showUnsavedDialog = false
                        onNavigateBack()
                    },
                    modifier = Modifier.testTag("dialog_discard_button")
                ) {
                    Text(
                        text = stringResource(R.string.discard),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showUnsavedDialog = false },
                    modifier = Modifier.testTag("dialog_keep_editing_button")
                ) {
                    Text(stringResource(R.string.keep_editing))
                }
            }
        )
    }
}
