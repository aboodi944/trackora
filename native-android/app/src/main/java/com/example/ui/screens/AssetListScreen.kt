package com.example.ui.screens

import com.example.ui.SoundFeedback
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Laptop
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.AssetAvailability
import com.example.data.AssetCategory
import com.example.data.AssetEntity
import com.example.ui.AssetViewModel
import com.example.ui.components.AvailabilityBadge
import com.example.ui.components.labelRes
import com.example.ui.components.nameRes
import com.example.ui.theme.TrackoraMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssetListScreen(
    viewModel: AssetViewModel,
    onNavigateToAdd: () -> Unit,
    onNavigateToDetail: (String) -> Unit,
    scanOnOpen: Boolean = false,
    onScanConsumed: () -> Unit = {}
) {
    val state by viewModel.inventoryState.collectAsStateWithLifecycle()
    val currentWorkspace = state.scope
    val searchQuery = state.searchQuery
    val selectedCategory = state.selectedCategory
    val selectedAvailability = state.selectedAvailability
    val showArchived = state.showArchived
    val filteredAssets = remember(state) { state.computeFilteredAssets() }
    var warrantyOnly by remember(state.scope, state.generation) { mutableStateOf(false) }
    val financialsRepository = rememberFinancialsRepository()
    val financialsFlow = remember(financialsRepository, state.scope) { financialsRepository.all(state.scope) }
    val financialRecords by financialsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val warrantyToday = LocalLicenseToday.current?.invoke() ?: com.example.data.LicenseRules.today()
    val warrantyIds = financialRecords.filter {
        it.workspaceId == state.scope.id && com.example.data.FinancialRules.warrantyState(it, warrantyToday).let { w ->
            w == com.example.data.WarrantyState.EXPIRING || w == com.example.data.WarrantyState.EXPIRED
        }
    }.map { it.assetId }.toSet()
    val assets = if (warrantyOnly) filteredAssets.filter { it.id in warrantyIds } else filteredAssets
    val allWorkspaceAssets = state.assets

    var showFilters by remember { mutableStateOf(false) }
    var showSavedViews by remember(state.scope, state.generation) { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val hasAdvancedFilter = selectedCategory != null || selectedAvailability != null
    val hasActiveFilter = hasAdvancedFilter || showArchived || warrantyOnly
    val highlightFilters = showFilters || hasActiveFilter

    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val scanner = LocalAssetScanner.current
    var scanMessage by remember(state.generation) { mutableStateOf<String?>(null) }
    var matchingAssetsForSelection by remember(state.generation) { mutableStateOf<Pair<String, List<AssetEntity>>?>(null) }
    var scanAttemptCounter by remember { mutableIntStateOf(0) }
    var scanJob by remember { mutableStateOf<Job?>(null) }

    fun matchesCode(asset: AssetEntity, code: String): Boolean =
        (ScanField.TAG.accepts(code) && asset.assetTag.equals(code, ignoreCase = true)) ||
            (ScanField.SERIAL.accepts(code) && asset.serialNumber == code)


    fun startScan() {
        val captured = viewModel.inventoryState.value
        if (captured.scope != currentWorkspace || captured.generation != state.generation) return
        val attemptId = ++scanAttemptCounter
        scanJob?.cancel()
        scanMessage = null
        matchingAssetsForSelection = null
        focusManager.clearFocus()
        fun currentAttempt() = viewModel.inventoryState.value.takeIf {
            it.scope == captured.scope && it.generation == captured.generation && attemptId == scanAttemptCounter
        }
        scanJob = scope.launch {
            val rawValue = try {
                scanner(context)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (currentAttempt() != null) scanMessage = context.getString(R.string.scan_unavailable)
                return@launch
            }
            ensureActive()
            val latestState = currentAttempt() ?: return@launch
            if (rawValue == null) return@launch
            if (!ScanField.TAG.accepts(rawValue) && !ScanField.SERIAL.accepts(rawValue)) {
                scanMessage = context.getString(R.string.scan_invalid)
                SoundFeedback.play(context, SoundFeedback.Cue.WARNING)
                return@launch
            }
            val matches = latestState.assets.filter { it.workspaceId == captured.scope.id && matchesCode(it, rawValue) }
            when (matches.size) {
                0 -> {
                    scanMessage = context.getString(R.string.scan_no_match)
                    SoundFeedback.play(context, SoundFeedback.Cue.WARNING)
                }
                1 -> {
                    SoundFeedback.play(context, SoundFeedback.Cue.SCAN)
                    onNavigateToDetail(matches.single().id)
                }
                else -> {
                    SoundFeedback.play(context, SoundFeedback.Cue.SCAN)
                    matchingAssetsForSelection = rawValue to matches
                }
            }
        }
    }

    LaunchedEffect(scanOnOpen) {
        if (scanOnOpen) {
            onScanConsumed()
            startScan()
        }
    }
    LaunchedEffect(selectedCategory, selectedAvailability) {
        if (hasAdvancedFilter) showFilters = true
    }


    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.nav_assets),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(currentWorkspace.nameRes()),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                actions = {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (highlightFilters) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.background
                    ) {
                        IconButton(
                            onClick = { showFilters = !showFilters },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("toggle_filters_button")
                                .semantics { selected = hasActiveFilter }
                        ) {
                            Icon(
                                imageVector = Icons.Default.FilterList,
                                contentDescription = stringResource(R.string.cd_toggle_filters),
                                tint = if (highlightFilters) MaterialTheme.colorScheme.onPrimaryContainer
                                    else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onNavigateToAdd,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("fab_add_asset")
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = stringResource(R.string.add_asset)
                )
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth().testTag("asset_search_controls"),
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { viewModel.setSearchQuery(it) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("search_asset_input"),
                                placeholder = {
                                    Text(
                                        text = stringResource(R.string.search_hint),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                trailingIcon = {
                                    if (searchQuery.isNotEmpty()) {
                                        IconButton(
                                            onClick = { viewModel.setSearchQuery("") },
                                            modifier = Modifier.size(48.dp).testTag("clear_search_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Clear,
                                                contentDescription = stringResource(R.string.cd_clear_search)
                                            )
                                        }
                                    }
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(20.dp),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() })
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            IconButton(
                                onClick = ::startScan,
                                modifier = Modifier.size(48.dp).testTag("scan_to_find_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.QrCodeScanner,
                                    contentDescription = stringResource(R.string.scan_to_find),
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }
                }

                scanMessage?.let { message ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("scan_message_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("scan_message_text")
                            )
                            IconButton(
                                onClick = { scanMessage = null },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Clear,
                                    contentDescription = stringResource(R.string.scan_cancel),
                                    tint = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                }

                matchingAssetsForSelection?.let { selection ->
                    val generation = state.generation
                    val workspace = state.scope
                    val attempt = scanAttemptCounter
                    val currentMatches = selection.second
                    AlertDialog(
                        onDismissRequest = { matchingAssetsForSelection = null },
                        title = { Text(stringResource(R.string.scan_multiple_matches)) },
                        text = {
                            Column(modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                currentMatches.forEach { asset ->
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                val latest = viewModel.inventoryState.value
                                                matchingAssetsForSelection = null
                                                if (latest.scope == workspace && latest.generation == generation &&
                                                    attempt == scanAttemptCounter && latest.assets.any { it.id == asset.id && matchesCode(it, selection.first) }) {
                                                    onNavigateToDetail(asset.id)
                                                } else if (latest.scope == workspace && latest.generation == generation) {
                                                    scanMessage = context.getString(R.string.scan_no_match)
                                                }
                                            }
                                            .testTag("scan_match_item_${asset.assetTag}")
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            Text(text = asset.assetTag, fontWeight = FontWeight.Bold, fontFamily = TrackoraMonoFontFamily)
                                            Text(text = "${asset.manufacturer} ${asset.model}", style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                        },
                        confirmButton = {},
                        dismissButton = {
                            OutlinedButton(onClick = { matchingAssetsForSelection = null }) {
                                Text(stringResource(R.string.scan_cancel))
                            }
                        },
                        modifier = Modifier.testTag("scan_multiple_dialog")
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = !showArchived,
                        onClick = { viewModel.setShowArchived(false) },
                        label = { Text(stringResource(R.string.filter_active)) },
                        modifier = Modifier.testTag("filter_active_chip")
                    )
                    FilterChip(
                        selected = showArchived,
                        onClick = { viewModel.setShowArchived(true) },
                        label = { Text(stringResource(R.string.filter_archived)) },
                        modifier = Modifier.testTag("filter_archived_chip")
                    )
                    FilterChip(
                        selected = warrantyOnly,
                        onClick = { warrantyOnly = !warrantyOnly },
                        label = { Text(stringResource(R.string.filter_warranty, warrantyIds.size)) },
                        modifier = Modifier.testTag("filter_warranty_chip")
                    )
                    TextButton(
                        onClick = { showSavedViews = true },
                        modifier = Modifier.testTag("saved_views_button")
                    ) {
                        Text(stringResource(R.string.saved_views_title))
                    }
                }

                if (showSavedViews) {
                    SavedViewsDialog(state, viewModel) { showSavedViews = false }
                }

                AnimatedVisibility(
                    visible = showFilters,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .testTag("asset_advanced_filters")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.filter_category_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                FilterChip(
                                    selected = selectedCategory == null,
                                    onClick = { viewModel.setCategoryFilter(null) },
                                    label = { Text(stringResource(R.string.filter_all)) },
                                    modifier = Modifier.testTag("filter_category_all")
                                )
                                AssetCategory.entries.forEach { cat ->
                                    FilterChip(
                                        selected = selectedCategory == cat,
                                        onClick = { viewModel.setCategoryFilter(cat) },
                                        label = { Text(stringResource(cat.labelRes())) },
                                        modifier = Modifier.testTag("filter_category_${cat.name}")
                                    )
                                }
                            }

                            Text(
                                text = stringResource(R.string.filter_availability_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                FilterChip(
                                    selected = selectedAvailability == null,
                                    onClick = { viewModel.setAvailabilityFilter(null) },
                                    label = { Text(stringResource(R.string.filter_all)) },
                                    modifier = Modifier.testTag("filter_availability_all")
                                )
                                AssetAvailability.entries.forEach { avail ->
                                    FilterChip(
                                        selected = selectedAvailability == avail,
                                        onClick = { viewModel.setAvailabilityFilter(avail) },
                                        label = { Text(stringResource(avail.labelRes())) },
                                        modifier = Modifier.testTag("filter_availability_${avail.name}")
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (assets.isEmpty()) {
                val hasScopedRecords = allWorkspaceAssets.any { it.isArchived == showArchived }
                val emptyTextRes = when {
                    hasScopedRecords -> R.string.empty_search_assets
                    showArchived -> R.string.empty_archived_assets
                    else -> R.string.empty_assets
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Inventory2,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                        )
                        Text(
                            text = stringResource(emptyTextRes),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.testTag("empty_assets_text")
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .widthIn(max = 600.dp)
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("asset_list"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 88.dp)
                ) {
                    items(items = assets, key = { it.id }) { asset ->
                        AssetListItemCard(
                            asset = asset,
                            onClick = { onNavigateToDetail(asset.id) },
                            modifier = Modifier.animateItem()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AssetListItemCard(
    asset: AssetEntity,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val category = AssetCategory.fromStorageKey(asset.category)
    val availability = AssetAvailability.fromStorageKey(asset.availability)
    val categoryIcon = when (category) {
        AssetCategory.LAPTOP -> Icons.Default.Laptop
        AssetCategory.DESKTOP -> Icons.Default.DesktopWindows
        AssetCategory.SERVER -> Icons.Default.Storage
        AssetCategory.MONITOR -> Icons.Default.Monitor
        AssetCategory.MOBILE -> Icons.Default.Smartphone
        AssetCategory.NETWORK -> Icons.Default.Router
        else -> Icons.Default.Inventory2
    }

    Card(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .testTag("asset_item_${asset.assetTag}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 76.dp)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    Icon(categoryIcon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "${asset.manufacturer} ${asset.model}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = asset.assetTag,
                    style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                    fontFamily = TrackoraMonoFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("asset_card_tag")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(category.labelRes()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    AvailabilityBadge(availability = availability, modifier = Modifier.testTag("asset_card_status"))
                }
                if (asset.isArchived) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.archived_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                if (asset.serialNumber.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = stringResource(R.string.serial_prefix),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = asset.serialNumber,
                            style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Ltr),
                            fontFamily = TrackoraMonoFontFamily,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f).testTag("asset_card_serial"),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (asset.location.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.LocationOn,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = asset.location,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("asset_card_location")
                        )
                    }
                }
            }
        }
    }
}
