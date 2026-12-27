package com.example.ui.screens

import android.content.Context
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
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
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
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
import androidx.compose.ui.graphics.luminance
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AssetAvailability
import com.example.data.AssetCategory
import com.example.data.AssetDraft
import com.example.data.AssetEntity
import com.example.data.WorkspaceScope
import com.example.data.AssetValidationError
import com.example.data.AssetValidator
import com.example.data.AssetWriteResult
import com.example.ui.AssetViewModel
import com.example.ui.WorkspaceInventoryState
import kotlin.random.Random
import com.example.ui.components.labelRes
import com.example.ui.theme.TrackoraMonoFontFamily
import com.example.ui.theme.StatusMaintenanceFgDark
import com.example.ui.theme.StatusMaintenanceFgLight
import java.util.Locale

// Keep the raw text (including leading zeros). Never act on a QR payload as a URI.
internal val LocalAssetScanner = staticCompositionLocalOf<suspend (Context) -> String?> {
    { context ->
        suspendCancellableCoroutine { continuation ->
            GmsBarcodeScanning.getClient(context).startScan().addOnCompleteListener { result ->
                if (continuation.isActive) {
                    when {
                        result.isCanceled -> continuation.resume(null)
                        result.isSuccessful -> continuation.resume(result.result.rawValue.orEmpty())
                        else -> continuation.resumeWithException(IllegalStateException("Scan unavailable"))
                    }
                }
            }
        }
    }
}

internal enum class ScanField(val label: Int, val limit: Int, val id: String) {
    TAG(R.string.scan_asset_tag, AssetValidationError.TAG_TOO_LONG.limit, "scan_tag"),
    SERIAL(R.string.scan_serial, AssetValidationError.SERIAL_TOO_LONG.limit, "scan_serial");

    fun accepts(value: String): Boolean = value.length in 1..limit && value == value.trim() &&
        value.none { it.isISOControl() || it.category == CharCategory.FORMAT ||
            it.category == CharCategory.LINE_SEPARATOR || it.category == CharCategory.PARAGRAPH_SEPARATOR }
}

// Keep the original Trackora 1.x TAG-xxxxx format. This is only a suggestion:
// the scoped database's atomic unique-tag check remains authoritative at Save.
internal fun suggestAssetTag(
    inventory: WorkspaceInventoryState,
    startOffset: Int = Random.nextInt(90_000)
): String? {
    require(startOffset in 0 until 90_000)
    val occupied = BooleanArray(90_000)
    for (asset in inventory.assets) {
        if (asset.workspaceId != inventory.scope.id) continue
        // The stored normalized key is the same key used by the unique index.
        val key = asset.normalizedTag
        if (key.length != 9 || !key.startsWith("tag-")) continue
        val suffix = key.substring(4)
        if (suffix.any { it !in '0'..'9' }) continue
        val number = suffix.toInt()
        if (number in 10_000..99_999) occupied[number - 10_000] = true
    }
    for (i in occupied.indices) {
        val offset = (startOffset + i) % occupied.size
        if (!occupied[offset]) return "TAG-${10_000 + offset}"
    }
    return null
}

// Original 1.x serial advisory considered visible (non-deleted) assets only.
// This is a read-only hint; serials are not unique keys and never get rewritten.
internal fun duplicateSerialAssetTag(
    inventory: WorkspaceInventoryState,
    sessionScope: WorkspaceScope,
    sessionGeneration: Long,
    editingId: String?,
    serialNumber: String
): String? {
    if (inventory.scope != sessionScope || inventory.generation != sessionGeneration) return null
    val key = serialNumber.trim().lowercase(Locale.ROOT)
    if (key.isEmpty()) return null
    return inventory.assets.asSequence()
        .filter { it.workspaceId == sessionScope.id && !it.isArchived && it.id != editingId }
        .filter { it.serialNumber.trim().lowercase(Locale.ROOT) == key }
        .minWithOrNull(compareBy<AssetEntity> { it.normalizedTag }.thenBy { it.id })
        ?.assetTag
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddEditAssetScreen(
    viewModel: AssetViewModel,
    assetId: String?,
    onNavigateBack: () -> Unit,
    onOpenPlans: (() -> Unit)? = null
) {
    var draft by remember { mutableStateOf(AssetDraft()) }
    var initialDraft by remember { mutableStateOf(AssetDraft()) }
    var expectedVersion by remember { mutableStateOf<Long?>(null) }
    var isLoaded by remember { mutableStateOf(assetId == null) }
    var isSaving by remember { mutableStateOf(false) }
    var reloadNonce by remember { mutableIntStateOf(0) }

    var fieldErrors by remember { mutableStateOf<Set<AssetValidationError>>(emptySet()) }
    var duplicateTagError by remember { mutableStateOf(false) }
    var autoTagExhausted by remember { mutableStateOf(false) }
    var staleVersionConflict by remember { mutableStateOf<Long?>(null) }
    var notFoundError by remember { mutableStateOf(false) }
    var custodyError by remember { mutableStateOf<Int?>(null) }
    var planLimitError by remember { mutableStateOf<Int?>(null) }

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
    val formSessionScope = remember { viewModel.inventoryState.value.scope }
    val inventory by viewModel.inventoryState.collectAsStateWithLifecycle()
    val duplicateSerialTag = remember(inventory.scope, inventory.generation, inventory.assets, assetId, draft.serialNumber) {
        duplicateSerialAssetTag(inventory, formSessionScope, formSessionGeneration, assetId, draft.serialNumber)
    }

    val context = LocalContext.current
    val scanner = LocalAssetScanner.current
    val scope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(false) }
    var scanError by remember { mutableStateOf<Pair<ScanField, Int>?>(null) }
    var review by remember { mutableStateOf<Pair<ScanField, String>?>(null) }
    fun activeForm() = viewModel.inventoryState.value.generation == formSessionGeneration &&
        viewModel.inventoryState.value.scope == formSessionScope &&
        isLoaded && !isSaving && !notFoundError && staleVersionConflict == null

    @Composable fun ScanButton(field: ScanField) {
        IconButton(
            enabled = activeForm() && !scanning && review == null,
            modifier = Modifier.size(48.dp).testTag(field.id),
            colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.primary),
            onClick = {
                if (!scanning && review == null && activeForm()) {
                    focusManager.clearFocus()
                    scanning = true
                    scanError = null
                    scope.launch {
                        try {
                            val value = scanner(context) ?: return@launch
                            ensureActive()
                            if (activeForm()) {
                                if (field.accepts(value)) review = field to value
                                else scanError = field to R.string.scan_invalid
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            if (activeForm()) scanError = field to R.string.scan_unavailable
                        } finally {
                            scanning = false
                        }
                    }
                }
            }
        ) { Icon(Icons.Outlined.QrCodeScanner, stringResource(field.label)) }
    }

    review?.let { (field, value) ->
        AlertDialog(
            onDismissRequest = { review = null },
            title = { Text(stringResource(field.label)) },
            text = { Text(value, fontFamily = TrackoraMonoFontFamily) },
            confirmButton = {
                TextButton(modifier = Modifier.testTag("scan_use"), onClick = {
                    if (activeForm()) {
                        when (field) {
                            ScanField.TAG -> {
                                draft = draft.copy(assetTag = value)
                                fieldErrors = fieldErrors - AssetValidationError.TAG_REQUIRED
                                duplicateTagError = false
                                autoTagExhausted = false
                            }
                            ScanField.SERIAL -> draft = draft.copy(serialNumber = value)
                        }
                    }
                    review = null
                }) { Text(stringResource(R.string.scan_use)) }
            },
            dismissButton = {
                TextButton(modifier = Modifier.testTag("scan_cancel"), onClick = { review = null }) {
                    Text(stringResource(R.string.scan_cancel))
                }
            }
        )
    }

    val lengthErrors = remember(draft) { AssetValidator.validate(draft).filter { it.limit > 0 } }
    @Composable fun limitMessage(error: AssetValidationError) =
        stringResource(R.string.asset_length_limit, error.limit)

    val attemptSave: () -> Unit = {
        if (!isSaving && !scanning && review == null && lengthErrors.isEmpty()) {
            isSaving = true
            fieldErrors = emptySet()
            duplicateTagError = false
            staleVersionConflict = null
            notFoundError = false
            custodyError = null
            planLimitError = null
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
                    AssetWriteResult.CustodyRequired -> custodyError = R.string.error_custody_required
                    AssetWriteResult.CustodyLocked -> custodyError = R.string.error_custody_locked
                    is AssetWriteResult.PlanLimit -> planLimitError = result.limit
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
                        modifier = Modifier.size(48.dp).testTag("back_button")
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
                        .widthIn(max = 600.dp)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AnimatedVisibility(visible = staleVersionConflict != null || notFoundError || custodyError != null || planLimitError != null) {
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
                                    text = when {
                                        staleVersionConflict != null -> stringResource(
                                            R.string.error_stale_version, staleVersionConflict ?: 0L)
                                        custodyError != null -> stringResource(custodyError!!)
                                        planLimitError != null -> stringResource(R.string.plans_limit_reached, planLimitError ?: 0)
                                        else -> stringResource(R.string.error_asset_not_found)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                if (planLimitError != null && onOpenPlans != null) {
                                    TextButton(onClick = onOpenPlans, modifier = Modifier.testTag("plan_limit_open_plans")) {
                                        Text(stringResource(R.string.plans_see))
                                    }
                                }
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

                    AssetFormSection(R.string.asset_form_identity, "asset_form_identity_section") {
                        // Keep this before the field, so the existing Tag -> Manufacturer
                        // IME Next path never lands on the new action.
                        if (assetId == null) {
                            FilledTonalButton(
                                enabled = draft.assetTag.isBlank() && activeForm() && !scanning && review == null,
                                onClick = {
                                    val inventory = viewModel.inventoryState.value
                                    if (inventory.scope == formSessionScope &&
                                        inventory.generation == formSessionGeneration &&
                                        activeForm() && draft.assetTag.isBlank() && !scanning && review == null
                                    ) {
                                        val suggestion = suggestAssetTag(inventory)
                                        autoTagExhausted = suggestion == null
                                        if (suggestion != null) {
                                            draft = draft.copy(assetTag = suggestion)
                                            fieldErrors = fieldErrors - AssetValidationError.TAG_REQUIRED
                                            duplicateTagError = false
                                            scanError = null
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .testTag("auto_asset_tag"),
                                // Give the localized label more room on narrow cards, without
                                // limiting its natural height at larger accessibility font scales.
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.asset_auto_tag),
                                    modifier = Modifier.fillMaxWidth(),
                                    textAlign = TextAlign.Center,
                                    softWrap = true,
                                    maxLines = Int.MAX_VALUE
                                )
                            }
                        }
                        val tagHasError = AssetValidationError.TAG_TOO_LONG in lengthErrors || duplicateTagError ||
                            AssetValidationError.TAG_REQUIRED in fieldErrors || autoTagExhausted
                        OutlinedTextField(
                            value = draft.assetTag,
                            onValueChange = {
                                scanError = null
                                draft = draft.copy(assetTag = it)
                                autoTagExhausted = false
                                fieldErrors = fieldErrors - AssetValidationError.TAG_REQUIRED
                                duplicateTagError = false
                            },
                            label = { Text(stringResource(R.string.asset_tag_required)) },
                            trailingIcon = { ScanButton(ScanField.TAG) },
                            isError = tagHasError || scanError?.first == ScanField.TAG,
                            supportingText = {
                                val text = when {
                                    scanError?.first == ScanField.TAG -> stringResource(scanError?.second ?: R.string.scan_invalid)
                                    AssetValidationError.TAG_TOO_LONG in lengthErrors -> limitMessage(AssetValidationError.TAG_TOO_LONG)
                                    autoTagExhausted -> stringResource(R.string.asset_auto_tag_exhausted)
                                    AssetValidationError.TAG_REQUIRED in fieldErrors -> stringResource(R.string.error_tag_required)
                                    duplicateTagError -> stringResource(R.string.error_tag_unique)
                                    else -> stringResource(R.string.asset_tag_supporting)
                                }
                                Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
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

                        val manufacturerHasError = AssetValidationError.MANUFACTURER_TOO_LONG in lengthErrors || AssetValidationError.MANUFACTURER_REQUIRED in fieldErrors
                        OutlinedTextField(
                            value = draft.manufacturer,
                            onValueChange = {
                                draft = draft.copy(manufacturer = it)
                                fieldErrors = fieldErrors - AssetValidationError.MANUFACTURER_REQUIRED
                            },
                            label = { Text(stringResource(R.string.manufacturer_required)) },
                            isError = manufacturerHasError,
                            supportingText = if (manufacturerHasError) {
                                { Text(if (AssetValidationError.MANUFACTURER_TOO_LONG in lengthErrors) limitMessage(AssetValidationError.MANUFACTURER_TOO_LONG)
                                    else stringResource(R.string.error_manufacturer_required)) }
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

                        val modelHasError = AssetValidationError.MODEL_TOO_LONG in lengthErrors || AssetValidationError.MODEL_REQUIRED in fieldErrors
                        OutlinedTextField(
                            value = draft.model,
                            onValueChange = {
                                draft = draft.copy(model = it)
                                fieldErrors = fieldErrors - AssetValidationError.MODEL_REQUIRED
                            },
                            label = { Text(stringResource(R.string.model_required)) },
                            isError = modelHasError,
                            supportingText = if (modelHasError) {
                                { Text(if (AssetValidationError.MODEL_TOO_LONG in lengthErrors) limitMessage(AssetValidationError.MODEL_TOO_LONG)
                                    else stringResource(R.string.error_model_required)) }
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
                            onValueChange = {
                                scanError = null
                                draft = draft.copy(serialNumber = it)
                            },
                            trailingIcon = { ScanButton(ScanField.SERIAL) },
                            isError = scanError?.first == ScanField.SERIAL || AssetValidationError.SERIAL_TOO_LONG in lengthErrors,
                            label = { Text(stringResource(R.string.serial_number)) },
                            supportingText = {
                                val message = scanError?.takeIf { it.first == ScanField.SERIAL }?.second
                                val serialTooLong = AssetValidationError.SERIAL_TOO_LONG in lengthErrors
                                if (message == null && !serialTooLong && duplicateSerialTag != null) {
                                    // Isolate the identifier within localized RTL/LTR prose.
                                    Text(
                                        text = stringResource(R.string.asset_duplicate_serial_warning, "\u2068$duplicateSerialTag\u2069"),
                                        modifier = Modifier.fillMaxWidth()
                                            .testTag("duplicate_serial_warning")
                                            .semantics { liveRegion = LiveRegionMode.Polite },
                                        color = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f)
                                            StatusMaintenanceFgDark else StatusMaintenanceFgLight,
                                        softWrap = true,
                                        maxLines = Int.MAX_VALUE
                                    )
                                } else {
                                    Text(when {
                                        message != null -> stringResource(message)
                                        serialTooLong -> limitMessage(AssetValidationError.SERIAL_TOO_LONG)
                                        else -> stringResource(R.string.serial_number_supporting)
                                    },
                                        Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                                }
                            },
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
                    }

                    AssetFormSection(R.string.asset_form_organization, "asset_form_organization_section") {
                        OutlinedTextField(
                            value = draft.location,
                            onValueChange = { draft = draft.copy(location = it) },
                            label = { Text(stringResource(R.string.location)) },
                            isError = AssetValidationError.LOCATION_TOO_LONG in lengthErrors,
                            supportingText = {
                                Text(if (AssetValidationError.LOCATION_TOO_LONG in lengthErrors)
                                    limitMessage(AssetValidationError.LOCATION_TOO_LONG)
                                else stringResource(R.string.location_supporting))
                            },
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
                            onExpandedChange = { if (draft.availability != AssetAvailability.ASSIGNED) availabilityExpanded = it },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedTextField(
                                value = stringResource(draft.availability.labelRes()),
                                onValueChange = {},
                                readOnly = true,
                                enabled = draft.availability != AssetAvailability.ASSIGNED,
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
                                AssetAvailability.entries.filter { it != AssetAvailability.ASSIGNED }.forEach { availabilityOption ->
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
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TextButton(
                            onClick = requestExit,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("cancel_asset_button")
                        ) {
                            Text(stringResource(R.string.cancel))
                        }
                        Button(
                            onClick = attemptSave,
                            enabled = !isSaving && !notFoundError && !scanning && review == null && lengthErrors.isEmpty(),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(2f)
                                .heightIn(min = 48.dp)
                                .testTag("save_asset_button")
                        ) {
                            Text(
                                text = stringResource(if (assetId == null) R.string.save else R.string.save_changes),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    Spacer(modifier = Modifier.heightIn(min = 8.dp))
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

@Composable
private fun AssetFormSection(title: Int, tag: String, content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().testTag(tag),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() }
            )
            content()
        }
    }
}
