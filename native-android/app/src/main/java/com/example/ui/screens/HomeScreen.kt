package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Laptop
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.WorkspaceScope
import com.example.data.AssetAvailability
import com.example.data.AssetCategory
import com.example.data.AssetEntity
import com.example.ui.components.AvailabilityBadge
import com.example.ui.theme.TrackoraDarkBg
import com.example.ui.theme.StatusAssignedFgLight
import com.example.ui.theme.StatusAssignedFgDark
import com.example.ui.theme.StatusAvailableFgLight
import com.example.ui.theme.StatusAvailableFgDark
import com.example.ui.theme.StatusMaintenanceFgLight
import com.example.ui.theme.StatusMaintenanceFgDark
import com.example.ui.theme.StatusMissingFgLight
import com.example.ui.theme.StatusMissingFgDark
import com.example.ui.theme.StatusReservedFgLight
import com.example.ui.theme.StatusReservedFgDark
import com.example.ui.theme.StatusRetiredFgLight
import com.example.ui.theme.StatusRetiredFgDark
import com.example.ui.AssetViewModel
import com.example.ui.components.TrackoraBarcodeTLogo
import com.example.ui.components.WorkspaceSwitcherDialog
import com.example.ui.components.nameRes
import com.example.ui.theme.TrackoraMonoFontFamily
import com.example.ui.theme.TrackoraDisplayFontFamily
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: AssetViewModel,
    onNavigateToAssets: () -> Unit,
    onNavigateToAdd: () -> Unit,
    onNavigateToScan: () -> Unit,
    onNavigateToDetail: (String) -> Unit,
    onNavigateToImport: (() -> Unit)? = null
) {
    val state by viewModel.inventoryState.collectAsStateWithLifecycle()
    val currentWorkspace = state.scope
    val summary = remember(state) { state.computeSummary() }
    val recentAssets = remember(state) { state.recentAssets() }
    val dark = MaterialTheme.colorScheme.background == TrackoraDarkBg
    fun showInventory(availability: AssetAvailability? = null, archived: Boolean = false) {
        if (viewModel.showDashboardInventory(state.scope, state.generation, availability, archived)) onNavigateToAssets()
    }
    fun scan() {
        if (viewModel.showDashboardInventory(state.scope, state.generation)) onNavigateToScan()
    }
    fun openRecent(asset: AssetEntity) {
        val latest = viewModel.inventoryState.value
        if (latest.scope == state.scope && latest.generation == state.generation &&
            latest.assets.any { it.workspaceId == latest.scope.id && it.id == asset.id && !it.isArchived }) {
            onNavigateToDetail(asset.id)
        }
    }
    var showWorkspaceDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            Column {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TrackoraBarcodeTLogo(size = 32.dp, decorative = true)
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = 18.sp,
                                letterSpacing = (-0.4).sp
                            ),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("home_brand_title")
                        )
                    }
                },
                actions = {
                    Surface(
                        onClick = { showWorkspaceDialog = true },
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .padding(end = 12.dp)
                            .testTag("workspace_switcher_button")
                    ) {
                        Row(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = stringResource(currentWorkspace.nameRes()),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(
                                imageVector = Icons.Default.SwapHoriz,
                                contentDescription = stringResource(R.string.cd_switch_workspace),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background)
                .testTag("home_dashboard_list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (currentWorkspace == WorkspaceScope.GUEST) {
                item(key = "guest_banner") {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 600.dp)
                            .testTag("guest_workspace_banner")
                    ) {
                        Text(
                            text = stringResource(R.string.workspace_guest_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                        )
                    }
                }
            }

            item(key = "main_state_card") {
                val isEmptyWorkspace = summary.activeCount == 0 && summary.archivedCount == 0
                AnimatedContent(
                    targetState = isEmptyWorkspace,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "home_empty_or_overview",
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 600.dp)
                ) { empty ->
                    if (empty) {
                        Card(
                            shape = RoundedCornerShape(32.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("home_empty_card")
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface) {
                                    Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
                                        TrackoraBarcodeTLogo(size = 40.dp, decorative = true)
                                    }
                                }
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = stringResource(R.string.home_empty_title),
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = stringResource(R.string.home_empty_body),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(14.dp))
                                HomeInventoryActions(onScan = ::scan, onAdd = onNavigateToAdd)
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Card(
                                shape = RoundedCornerShape(32.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                                modifier = Modifier.fillMaxWidth().testTag("home_overview_card")
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    ExpressiveInventoryHero(
                                        activeCount = summary.activeCount,
                                        assignedCount = summary.assignedCount,
                                        dark = dark,
                                        onClick = { showInventory() }
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        CompactMetricTile(
                                            stringResource(R.string.stat_assigned), summary.assignedCount,
                                            if (dark) StatusAssignedFgDark else StatusAssignedFgLight,
                                            { showInventory(AssetAvailability.ASSIGNED) },
                                            Modifier.weight(1f).testTag("home_metric_assigned"))
                                        CompactMetricTile(
                                            stringResource(R.string.stat_available), summary.availableCount,
                                            if (dark) StatusAvailableFgDark else StatusAvailableFgLight,
                                            { showInventory(AssetAvailability.AVAILABLE) },
                                            Modifier.weight(1f).testTag("home_metric_available"))
                                        CompactMetricTile(
                                            stringResource(R.string.stat_maintenance), summary.maintenanceCount,
                                            if (dark) StatusMaintenanceFgDark else StatusMaintenanceFgLight,
                                            { showInventory(AssetAvailability.MAINTENANCE) },
                                            Modifier.weight(1f).testTag("home_metric_maintenance"))
                                    }
                                    if (summary.reservedCount + summary.retiredCount + summary.missingCount > 0) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            CompactMetricTile(
                                                stringResource(R.string.status_reserved), summary.reservedCount,
                                                if (dark) StatusReservedFgDark else StatusReservedFgLight,
                                                { showInventory(AssetAvailability.RESERVED) },
                                                Modifier.weight(1f).testTag("home_metric_reserved"))
                                            CompactMetricTile(
                                                stringResource(R.string.status_missing), summary.missingCount,
                                                if (dark) StatusMissingFgDark else StatusMissingFgLight,
                                                { showInventory(AssetAvailability.MISSING) },
                                                Modifier.weight(1f).testTag("home_metric_missing"))
                                            CompactMetricTile(
                                                stringResource(R.string.status_retired), summary.retiredCount,
                                                if (dark) StatusRetiredFgDark else StatusRetiredFgLight,
                                                { showInventory(AssetAvailability.RETIRED) },
                                                Modifier.weight(1f).testTag("home_metric_retired"))
                                        }
                                    }
                                    if (summary.archivedCount > 0) {
                                        TextButton(
                                            onClick = { showInventory(archived = true) },
                                            modifier = Modifier.testTag("home_metric_archived")
                                        ) {
                                            Text(stringResource(R.string.home_archive_count, summary.archivedCount))
                                        }
                                    }
                                }
                            }
                            HomeInventoryActions(onScan = ::scan, onAdd = onNavigateToAdd)
                        }
                    }
                }
            }

            if (recentAssets.isNotEmpty()) {
                item(key = "home_value_card") {
                    HomeValueCard(viewModel)
                }
                item(key = "recent_assets") {
                    Column(
                        modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(stringResource(R.string.home_recent_assets), style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold)
                            TextButton(onClick = { showInventory() }, modifier = Modifier.testTag("home_recent_view_all")) {
                                Text(stringResource(R.string.home_view_all))
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                                    modifier = Modifier.size(18.dp))
                            }
                        }
                        Card(
                            modifier = Modifier.fillMaxWidth().testTag("home_recent_assets"),
                            shape = RoundedCornerShape(28.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                        ) {
                            recentAssets.forEachIndexed { index, asset ->
                                if (index != 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                RecentAssetRow(asset = asset, onClick = { openRecent(asset) })
                            }
                        }
                    }
                }
            }

            item(key = "offline_status_card") {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 600.dp)
                        .testTag("offline_status_card")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CloudOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(20.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val sync by viewModel.testSync.collectAsStateWithLifecycle()
                            val testing = currentWorkspace is WorkspaceScope.Account &&
                                androidx.compose.ui.platform.LocalContext.current.packageName == "com.trackora.itassets.debug"
                            val off = !testing || sync == AssetViewModel.TestSync.OFF
                            Text(
                                text = if (off) stringResource(R.string.offline_local_title)
                                    else stringResource(R.string.sync_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (off) stringResource(R.string.offline_local_desc) else when (sync) {
                                    AssetViewModel.TestSync.RUNNING -> stringResource(R.string.sync_running)
                                    AssetViewModel.TestSync.CONFLICT -> stringResource(R.string.sync_conflict)
                                    AssetViewModel.TestSync.LOCAL_ONLY -> stringResource(R.string.sync_local_only)
                                    AssetViewModel.TestSync.CHECKED -> if (state.pendingMutationCount > 0) {
                                        stringResource(R.string.sync_pending)
                                    } else stringResource(R.string.sync_checked)
                                    else -> stringResource(R.string.sync_incomplete)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (testing && currentWorkspace is WorkspaceScope.Account) {
                                Text(stringResource(R.string.sync_explainer), style = MaterialTheme.typography.bodySmall)
                                OutlinedButton(onClick = {
                                    if (off) viewModel.startTestSync(currentWorkspace, state.generation)
                                    else viewModel.stopTestSync()
                                }) {
                                    Text(stringResource(if (off) R.string.sync_resume else R.string.sync_pause))
                                }
                            }
                            AnimatedVisibility(visible = summary.pendingMutationCount > 0) {
                                Text(
                                    text = stringResource(R.string.pending_mutations_count, summary.pendingMutationCount),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = TrackoraMonoFontFamily,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .padding(top = 2.dp)
                                        .testTag("home_pending_mutations_text")
                                )
                            }
                        }
                    }
                }
            }
            if (summary.activeCount == 0 && summary.archivedCount == 0) item(key = "home_getting_started") {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp).testTag("home_getting_started"),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.guide_title), fontWeight = FontWeight.SemiBold)
                        listOf(R.string.guide_step_1, R.string.guide_step_2, R.string.guide_step_3, R.string.guide_step_4)
                            .forEach { Text(stringResource(it), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        if (onNavigateToImport != null) {
                            TextButton(onClick = onNavigateToImport, modifier = Modifier.testTag("home_import_button")) {
                                Text(stringResource(R.string.guide_import))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showWorkspaceDialog) {
        WorkspaceSwitcherDialog(
            currentWorkspace = currentWorkspace,
            onSelectWorkspace = { scope ->
                viewModel.setWorkspace(scope)
                showWorkspaceDialog = false
            },
            onDismiss = { showWorkspaceDialog = false }
        )
    }
}

/** The original dashboard's utilization is assigned / active; archives are never in this denominator. */
@Composable
private fun ExpressiveInventoryHero(
    activeCount: Int,
    assignedCount: Int,
    dark: Boolean,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val container = if (dark) scheme.primaryContainer else scheme.primary
    val content = if (dark) scheme.onPrimaryContainer else scheme.onPrimary
    val ratio = if (activeCount > 0) (assignedCount.toFloat() / activeCount).coerceIn(0f, 1f) else 0f
    val percent = (ratio * 100).roundToInt()
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(26.dp),
        color = container,
        contentColor = content,
        modifier = Modifier.fillMaxWidth().testTag("home_view_assets_button")
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    stringResource(R.string.home_overview_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = content,
                    modifier = Modifier.weight(1f)
                )
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                    tint = content, modifier = Modifier.size(24.dp))
            }
            Text(
                activeCount.toString(),
                style = MaterialTheme.typography.displayMedium.copy(
                    fontFamily = TrackoraDisplayFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 48.sp,
                    lineHeight = 52.sp
                ),
                color = content,
                modifier = Modifier.testTag("home_active_count")
            )
            Text(stringResource(R.string.home_active_assets),
                style = MaterialTheme.typography.bodyMedium, color = content)
            // Text remains the authoritative accessible number; the bar mirrors the same scoped ratio.
            Text(
                stringResource(R.string.home_assigned_share, percent),
                style = MaterialTheme.typography.titleMedium,
                color = content,
                modifier = Modifier.testTag("home_assigned_share")
            )
            LinearProgressIndicator(
                progress = { ratio },
                modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                color = content,
                trackColor = content.copy(alpha = 0.24f)
            )
        }
    }
}

@Composable
private fun HomeInventoryActions(onScan: () -> Unit, onAdd: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < 280.dp || LocalDensity.current.fontScale >= 1.3f
        if (stacked) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                HomeScanAction(onScan, Modifier.fillMaxWidth(), RoundedCornerShape(24.dp))
                HomeAddAction(onAdd, Modifier.fillMaxWidth(), RoundedCornerShape(24.dp))
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                HomeScanAction(onScan, Modifier.weight(1f),
                    RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp, topEnd = 12.dp, bottomEnd = 12.dp))
                HomeAddAction(onAdd, Modifier.weight(1f),
                    RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp, topEnd = 28.dp, bottomEnd = 28.dp))
            }
        }
    }
}

@Composable
private fun HomeScanAction(onClick: () -> Unit, modifier: Modifier, shape: RoundedCornerShape) {
    Button(onClick = onClick, shape = shape,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
        modifier = modifier.heightIn(min = 52.dp).testTag("home_scan_button")) {
        Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.scan_to_find), textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold))
    }
}

@Composable
private fun HomeAddAction(onClick: () -> Unit, modifier: Modifier, shape: RoundedCornerShape) {
    FilledTonalButton(onClick = onClick, shape = shape,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
        modifier = modifier.heightIn(min = 52.dp).testTag("home_add_asset_button")) {
        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.add_asset), textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold))
    }
}

@Composable
private fun CompactMetricTile(
    label: String,
    value: Int,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.heightIn(min = 76.dp),
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = accent.copy(alpha = 0.10f).compositeOver(MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.size(7.dp).background(accent, CircleShape))
                Text(label, style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            }
            Text(value.toString(), style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun RecentAssetRow(asset: AssetEntity, onClick: () -> Unit) {
    val icon = when (AssetCategory.fromStorageKey(asset.category)) {
        AssetCategory.LAPTOP -> Icons.Default.Laptop
        AssetCategory.DESKTOP -> Icons.Default.DesktopWindows
        AssetCategory.SERVER -> Icons.Default.Storage
        AssetCategory.MONITOR -> Icons.Default.Monitor
        AssetCategory.MOBILE -> Icons.Default.Smartphone
        AssetCategory.NETWORK -> Icons.Default.Router
        else -> Icons.Default.Inventory2
    }
    Surface(
        onClick = onClick, color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().heightIn(min = 68.dp).testTag("home_recent_${asset.assetTag}")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("${asset.manufacturer} ${asset.model}", maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text(asset.assetTag,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = TrackoraMonoFontFamily, textDirection = TextDirection.Ltr),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("home_recent_tag_${asset.assetTag}"))
                if (asset.location.isNotBlank()) {
                    Text(asset.location, style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                AvailabilityBadge(availability = AssetAvailability.fromStorageKey(asset.availability))
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
    }
}
