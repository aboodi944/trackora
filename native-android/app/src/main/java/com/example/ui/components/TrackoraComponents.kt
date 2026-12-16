package com.example.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AssetAvailability
import com.example.data.AssetCategory
import com.example.data.WorkspaceScope
import com.example.ui.theme.StatusAssignedBgDark
import com.example.ui.theme.StatusAssignedBgLight
import com.example.ui.theme.StatusAssignedFgDark
import com.example.ui.theme.StatusAssignedFgLight
import com.example.ui.theme.StatusAvailableBgDark
import com.example.ui.theme.StatusAvailableBgLight
import com.example.ui.theme.StatusAvailableFgDark
import com.example.ui.theme.StatusAvailableFgLight
import com.example.ui.theme.StatusMaintenanceBgDark
import com.example.ui.theme.StatusMaintenanceBgLight
import com.example.ui.theme.StatusMaintenanceFgDark
import com.example.ui.theme.StatusMaintenanceFgLight
import com.example.ui.theme.StatusRetiredBgDark
import com.example.ui.theme.StatusRetiredBgLight
import com.example.ui.theme.StatusRetiredFgDark
import com.example.ui.theme.StatusRetiredFgLight
import com.example.ui.theme.TrackoraDarkBg
import com.example.ui.theme.StatusReservedBgDark
import com.example.ui.theme.StatusReservedBgLight
import com.example.ui.theme.StatusReservedFgDark
import com.example.ui.theme.StatusReservedFgLight
import com.example.ui.theme.StatusMissingBgDark
import com.example.ui.theme.StatusMissingBgLight
import com.example.ui.theme.StatusMissingFgDark
import com.example.ui.theme.StatusMissingFgLight
import com.example.ui.theme.TrackoraBlue
import com.example.ui.theme.TrackoraCyan

/**
 * Geometric Barcode "T" monogram drawn cleanly in Canvas using Trackora blue and cyan bars.
 */
@Composable
fun TrackoraBarcodeTLogo(
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    decorative: Boolean = false
) {
    val logoCd = stringResource(R.string.brand_logo_cd)
    val semanticsModifier = if (decorative) {
        modifier
    } else {
        modifier.semantics { contentDescription = logoCd }
    }

    Canvas(modifier = semanticsModifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val pad = w * 0.12f
        val innerW = w - pad * 2f
        val innerH = h - pad * 2f

        // Rounded dark badge backdrop for crisp contrast in both light and dark modes
        drawRoundRect(
            color = Color(0xFF08172C),
            topLeft = Offset.Zero,
            size = Size(w, h),
            cornerRadius = CornerRadius(w * 0.24f, w * 0.24f)
        )

        // Vertical barcode bars forming a bold geometric "T"
        // Pair(relativeX, relativeWidth), Pair(isStemBar, isCyan)
        data class BarSpec(val x: Float, val width: Float, val isStem: Boolean, val isCyan: Boolean)
        val bars = listOf(
            BarSpec(0.00f, 0.085f, false, false),
            BarSpec(0.125f, 0.055f, false, true),
            BarSpec(0.22f, 0.085f, false, false),
            BarSpec(0.35f, 0.085f, true, false),
            BarSpec(0.475f, 0.055f, true, true),
            BarSpec(0.57f, 0.085f, true, true),
            BarSpec(0.70f, 0.055f, false, false),
            BarSpec(0.795f, 0.085f, false, true),
            BarSpec(0.92f, 0.08f, false, true)
        )

        val topBarHeight = innerH * 0.30f
        val corner = CornerRadius(w * 0.025f, w * 0.025f)

        bars.forEach { bar ->
            val barH = if (bar.isStem) innerH else topBarHeight
            drawRoundRect(
                color = if (bar.isCyan) TrackoraCyan else TrackoraBlue,
                topLeft = Offset(pad + innerW * bar.x, pad),
                size = Size(innerW * bar.width, barH),
                cornerRadius = corner
            )
        }
    }
}

@StringRes
fun AssetCategory.labelRes(): Int = when (this) {
    AssetCategory.LAPTOP -> R.string.cat_laptop
    AssetCategory.DESKTOP -> R.string.cat_desktop
    AssetCategory.SERVER -> R.string.cat_server
    AssetCategory.MONITOR -> R.string.cat_monitor
    AssetCategory.MOBILE -> R.string.cat_mobile
    AssetCategory.NETWORK -> R.string.cat_network
    AssetCategory.PERIPHERAL -> R.string.cat_peripheral
    AssetCategory.OTHER -> R.string.cat_other
}

@StringRes
fun AssetAvailability.labelRes(): Int = when (this) {
    AssetAvailability.AVAILABLE -> R.string.status_available
    AssetAvailability.ASSIGNED -> R.string.status_assigned
    AssetAvailability.MAINTENANCE -> R.string.status_maintenance
    AssetAvailability.RESERVED -> R.string.status_reserved
    AssetAvailability.RETIRED -> R.string.status_retired
    AssetAvailability.MISSING -> R.string.status_missing
}

@StringRes
fun WorkspaceScope.nameRes(): Int = when (this) {
    is WorkspaceScope.Default -> R.string.workspace_default_name
    is WorkspaceScope.Guest -> R.string.workspace_guest_name
    is WorkspaceScope.Account -> R.string.account_workspace_name
}

@StringRes
fun WorkspaceScope.descRes(): Int = when (this) {
    is WorkspaceScope.Default -> R.string.workspace_default_desc
    is WorkspaceScope.Guest -> R.string.workspace_guest_desc
    is WorkspaceScope.Account -> R.string.account_workspace_desc
}

@Composable
fun AvailabilityBadge(
    availability: AssetAvailability,
    modifier: Modifier = Modifier
) {
    val isDark = MaterialTheme.colorScheme.background == TrackoraDarkBg
    val (bg, fg) = when (availability) {
        AssetAvailability.AVAILABLE -> if (isDark) StatusAvailableBgDark to StatusAvailableFgDark else StatusAvailableBgLight to StatusAvailableFgLight
        AssetAvailability.ASSIGNED -> if (isDark) StatusAssignedBgDark to StatusAssignedFgDark else StatusAssignedBgLight to StatusAssignedFgLight
        AssetAvailability.MAINTENANCE -> if (isDark) StatusMaintenanceBgDark to StatusMaintenanceFgDark else StatusMaintenanceBgLight to StatusMaintenanceFgLight
        AssetAvailability.RESERVED -> if (isDark) StatusAvailableBgDark to StatusAvailableFgDark else StatusAvailableBgLight to StatusAvailableFgLight
        AssetAvailability.RETIRED -> if (isDark) StatusRetiredBgDark to StatusRetiredFgDark else StatusRetiredBgLight to StatusRetiredFgLight
        AssetAvailability.MISSING -> if (isDark) StatusMaintenanceBgDark to StatusMaintenanceFgDark else StatusMaintenanceBgLight to StatusMaintenanceFgLight
    }

    Surface(
        modifier = modifier,
        color = bg,
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            text = stringResource(availability.labelRes()),
            color = fg,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
fun WorkspaceSwitcherDialog(
    currentWorkspace: WorkspaceScope,
    onSelectWorkspace: (WorkspaceScope) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.switch_workspace)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                WorkspaceScope.entries.forEach { scope ->
                    val selected = scope == currentWorkspace
                    Surface(
                        onClick = { onSelectWorkspace(scope) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        },
                        border = if (selected) {
                            BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                        } else {
                            null
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("workspace_option_${scope.id}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (selected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                contentDescription = null,
                                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = stringResource(scope.nameRes()),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = stringResource(scope.descRes()),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}
