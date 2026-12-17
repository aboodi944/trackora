package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.AssetAvailability
import com.example.data.AssetCategory
import com.example.data.AssetWriteResult
import com.example.data.WorkspaceScope
import com.example.ui.AssetViewModel
import com.example.ui.components.AvailabilityBadge
import com.example.ui.components.TrackoraBarcodeTLogo
import com.example.ui.components.labelRes
import com.example.ui.components.nameRes
import com.example.ui.theme.TrackoraMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssetDetailScreen(
    viewModel: AssetViewModel,
    assetId: String,
    onNavigateBack: () -> Unit,
    onNavigateToEdit: (String) -> Unit
) {
    val assetFlow = remember(assetId) { viewModel.observeAsset(assetId) }
    val asset by assetFlow.collectAsStateWithLifecycle(initialValue = null)

    var showArchiveDialog by remember { mutableStateOf(false) }
    var conflictVersion by remember { mutableStateOf<Long?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = asset?.assetTag ?: stringResource(R.string.asset_details),
                        style = MaterialTheme.typography.titleLarge,
                        fontFamily = if (asset != null) TrackoraMonoFontFamily else null,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_navigate_back)
                        )
                    }
                },
                actions = {
                    if (asset != null) {
                        IconButton(
                            onClick = { onNavigateToEdit(assetId) },
                            modifier = Modifier.testTag("edit_asset_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = stringResource(R.string.edit_asset)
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
        val currentAsset = asset
        if (currentAsset == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.error_asset_not_found),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            val category = AssetCategory.fromStorageKey(currentAsset.category)
            val availability = AssetAvailability.fromStorageKey(currentAsset.availability)
            val workspace = WorkspaceScope.fromId(currentAsset.workspaceId)

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .testTag("asset_detail_scroll")
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 600.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AnimatedVisibility(visible = conflictVersion != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = stringResource(R.string.error_stale_version, conflictVersion ?: 0L),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    TrackoraBarcodeTLogo(size = 34.dp, decorative = true)
                                    Column {
                                        Text(
                                            text = currentAsset.assetTag,
                                            modifier = Modifier.testTag("detail_asset_tag_value"),
                                            style = MaterialTheme.typography.headlineSmall,
                                            fontFamily = TrackoraMonoFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = "${currentAsset.manufacturer} ${currentAsset.model}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                AvailabilityBadge(availability = availability)
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                            DetailRow(
                                label = stringResource(R.string.manufacturer),
                                value = currentAsset.manufacturer
                            )
                            DetailRow(
                                label = stringResource(R.string.model),
                                value = currentAsset.model
                            )
                            DetailRow(
                                label = stringResource(R.string.serial_number),
                                value = currentAsset.serialNumber.ifEmpty { stringResource(R.string.not_specified) },
                                valueFontFamily = if (currentAsset.serialNumber.isNotEmpty()) TrackoraMonoFontFamily else null,
                                valueTag = "detail_serial_value"
                            )
                            DetailRow(
                                label = stringResource(R.string.location),
                                value = currentAsset.location.ifEmpty { stringResource(R.string.not_specified) }
                            )
                            DetailRow(
                                label = stringResource(R.string.category),
                                value = stringResource(category.labelRes())
                            )
                        }
                    }

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.detail_record_metadata),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.semantics { heading() }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            DetailRow(
                                label = stringResource(R.string.workspace),
                                value = stringResource(workspace.nameRes())
                            )
                            DetailRow(
                                label = stringResource(R.string.detail_status_state),
                                value = stringResource(
                                    if (currentAsset.isArchived) R.string.state_archived_tombstone else R.string.state_active
                                ),
                                valueTag = "detail_archive_state"
                            )
                            DetailRow(
                                label = stringResource(R.string.detail_version),
                                value = stringResource(R.string.version_badge, currentAsset.version),
                                valueFontFamily = TrackoraMonoFontFamily,
                                valueTag = "detail_version_value"
                            )
                            DetailRow(
                                label = stringResource(R.string.detail_uuid),
                                value = currentAsset.id.take(18) + "…",
                                valueFontFamily = TrackoraMonoFontFamily
                            )
                        }
                    }

                    LabelButton(currentAsset)
                    AssetTransferHistoryButton(viewModel, currentAsset)
                    OutlinedButton(
                        onClick = { showArchiveDialog = true },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = if (currentAsset.isArchived) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        ),
                        border = BorderStroke(
                            1.dp,
                            if (currentAsset.isArchived) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("archive_asset_button")
                    ) {
                        Icon(
                            imageVector = if (currentAsset.isArchived) Icons.Default.Restore else Icons.Default.Archive,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(
                                if (currentAsset.isArchived) R.string.unarchive else R.string.archive
                            ),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }

    val formSessionGeneration = remember { viewModel.inventoryState.value.generation }

    val dialogAsset = asset
    if (showArchiveDialog && dialogAsset != null) {
        val archiving = !dialogAsset.isArchived
        AlertDialog(
            onDismissRequest = { showArchiveDialog = false },
            title = {
                Text(
                    text = stringResource(
                        if (archiving) R.string.confirm_archive_title else R.string.confirm_restore_title
                    )
                )
            },
            text = {
                Text(
                    text = stringResource(
                        if (archiving) R.string.confirm_archive_message else R.string.confirm_restore_message,
                        dialogAsset.assetTag
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.setArchived(
                            assetId = dialogAsset.id,
                            expectedVersion = dialogAsset.version,
                            formSessionGeneration = formSessionGeneration,
                            archive = archiving
                        ) { result ->
                            showArchiveDialog = false
                            when (result) {
                                is AssetWriteResult.Success -> {
                                    conflictVersion = null
                                    onNavigateBack()
                                }
                                is AssetWriteResult.StaleVersion -> {
                                    conflictVersion = result.currentVersion
                                }
                                else -> Unit
                            }
                        }
                    },
                    modifier = Modifier.testTag("confirm_archive_button")
                ) {
                    Text(
                        text = stringResource(
                            if (archiving) R.string.confirm_archive_action else R.string.confirm_restore_action
                        ),
                        color = if (archiving) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showArchiveDialog = false },
                    modifier = Modifier.testTag("cancel_archive_button")
                ) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

@Composable
fun DetailRow(
    label: String,
    value: String,
    valueFontFamily: FontFamily? = null,
    valueTag: String? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = valueFontFamily,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            modifier = if (valueTag != null) Modifier.testTag(valueTag) else Modifier
        )
    }
}
