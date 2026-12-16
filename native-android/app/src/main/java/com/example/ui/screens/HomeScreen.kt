package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.WorkspaceScope
import com.example.ui.AssetViewModel
import com.example.ui.components.TrackoraBarcodeTLogo
import com.example.ui.components.WorkspaceSwitcherDialog
import com.example.ui.components.nameRes
import com.example.ui.theme.TrackoraMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: AssetViewModel,
    onNavigateToAssets: () -> Unit,
    onNavigateToAdd: () -> Unit
) {
    val state by viewModel.inventoryState.collectAsStateWithLifecycle()
    val currentWorkspace = state.scope
    val summary = remember(state) { state.computeSummary() }
    var showWorkspaceDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TrackoraBarcodeTLogo(size = 32.dp)
                        Column {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = stringResource(R.string.app_tagline),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    Surface(
                        onClick = { showWorkspaceDialog = true },
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .padding(end = 12.dp)
                            .testTag("workspace_switcher_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = stringResource(currentWorkspace.nameRes()),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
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
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background),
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
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("home_empty_card")
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                TrackoraBarcodeTLogo(size = 48.dp, decorative = true)
                                Spacer(modifier = Modifier.height(14.dp))
                                Text(
                                    text = stringResource(R.string.home_empty_title),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = stringResource(R.string.home_empty_body),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(20.dp))
                                Button(
                                    onClick = onNavigateToAdd,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("home_add_asset_button")
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(stringResource(R.string.add_asset))
                                }
                            }
                        }
                    } else {
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("home_overview_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.home_overview_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    CompactMetricTile(
                                        label = stringResource(R.string.stat_active),
                                        value = summary.activeCount,
                                        modifier = Modifier.weight(1f)
                                    )
                                    CompactMetricTile(
                                        label = stringResource(R.string.stat_available),
                                        value = summary.availableCount,
                                        modifier = Modifier.weight(1f)
                                    )
                                    CompactMetricTile(
                                        label = stringResource(R.string.stat_assigned),
                                        value = summary.assignedCount,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    CompactMetricTile(
                                        label = stringResource(R.string.stat_maintenance),
                                        value = summary.maintenanceCount,
                                        modifier = Modifier.weight(1f)
                                    )
                                    CompactMetricTile(
                                        label = stringResource(R.string.stat_archived),
                                        value = summary.archivedCount,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = onNavigateToAdd,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("home_add_asset_button")
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(stringResource(R.string.add_asset))
                                    }
                                    OutlinedButton(
                                        onClick = onNavigateToAssets,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("home_view_assets_button")
                                    ) {
                                        Icon(Icons.Default.Inventory2, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(stringResource(R.string.nav_assets))
                                    }
                                }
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
                            val ar = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "ar"
                            val off = !testing || sync == AssetViewModel.TestSync.OFF
                            Text(
                                text = if (off) stringResource(R.string.offline_local_title)
                                    else if (ar) "مزامنة حساب الاختبار" else "Test account sync",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (off) stringResource(R.string.offline_local_desc) else when (sync) {
                                    AssetViewModel.TestSync.RUNNING -> if (ar) "جارٍ التحقق…" else "Syncing assets…"
                                    AssetViewModel.TestSync.CONFLICT -> if (ar) "تعارض في المزامنة. احتفظنا بتعديلاتك على هذا الجهاز." else "Sync conflict. Your edits are safe on this device."
                                    AssetViewModel.TestSync.LOCAL_ONLY -> if (ar) "بعض الأصول محفوظة على هذا الجهاز فقط. راجعها قبل إعادة التثبيت." else "Some assets are only on this device. Review them before reinstalling."
                                    AssetViewModel.TestSync.CHECKED -> if (state.pendingMutationCount > 0) {
                                        if (ar) "تغييرات معلّقة" else "Changes pending"
                                    } else if (ar) "اكتمل فحص الأصول الموجودة" else "Asset sync checked"
                                    else -> if (ar) "تعذرت المزامنة الكاملة. التغييرات محفوظة محليًا." else "Sync incomplete. Local changes are saved."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (testing && currentWorkspace is WorkspaceScope.Account) {
                                Text(if (ar) "لحسابات الاختبار فقط. تُرفع الأصول المتاحة الجديدة وتعديلات الأصول، وتُستعاد الأصول الناقصة. تبقى الأرشفة محلية."
                                    else "Test accounts only. Uploads new available assets and edits, and restores missing assets. Archiving stays local.")
                                OutlinedButton(onClick = {
                                    if (off) viewModel.startTestSync(currentWorkspace, state.generation)
                                    else viewModel.stopTestSync()
                                }) {
                                    Text(if (off) { if (ar) "تشغيل المزامنة" else "Start test sync" }
                                        else if (ar) "إيقاف المزامنة" else "Stop test sync")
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

@Composable
private fun CompactMetricTile(
    label: String,
    value: Int,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = value.toString(),
                style = MaterialTheme.typography.headlineSmall,
                fontFamily = TrackoraMonoFontFamily,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
