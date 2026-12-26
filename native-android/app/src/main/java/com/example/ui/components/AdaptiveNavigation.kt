package com.example.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Laptop
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Laptop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ROUTE_ASSETS
import com.example.ROUTE_AUDITS
import com.example.ROUTE_HOME
import com.example.ROUTE_SETTINGS

/** The original Trackora 1.x navigation breakpoints in logical display units. */
internal enum class PrimaryNavigationLayout {
    BOTTOM_BAR, COMPACT_RAIL, EXPANDED_RAIL
}

internal fun primaryNavigationLayout(widthDp: Float): PrimaryNavigationLayout = when {
    widthDp >= 1024f -> PrimaryNavigationLayout.EXPANDED_RAIL
    widthDp >= 768f -> PrimaryNavigationLayout.COMPACT_RAIL
    else -> PrimaryNavigationLayout.BOTTOM_BAR
}

private data class RailDestination(
    val route: String,
    @StringRes val label: Int,
    val tag: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

private val railDestinations = listOf(
    RailDestination(ROUTE_HOME, R.string.nav_home, "nav_home", Icons.Filled.Home, Icons.Outlined.Home),
    RailDestination(ROUTE_ASSETS, R.string.nav_assets, "nav_assets", Icons.Filled.Laptop, Icons.Outlined.Laptop),
    RailDestination(ROUTE_AUDITS, R.string.nav_audits, "nav_audits", Icons.AutoMirrored.Filled.FactCheck, Icons.AutoMirrored.Outlined.FactCheck),
    RailDestination(ROUTE_SETTINGS, R.string.nav_settings, "nav_settings", Icons.Filled.GridView, Icons.Outlined.GridView)
)

/** A native rail that mirrors the owner’s original compact/expanded navigation visuals. */
@Composable
internal fun TrackoraNavigationRail(
    layout: PrimaryNavigationLayout,
    currentRoute: String?,
    onSelect: (String) -> Unit
) {
    require(layout != PrimaryNavigationLayout.BOTTOM_BAR)
    val expanded = layout == PrimaryNavigationLayout.EXPANDED_RAIL
    // Keep the original width at normal text size, but give longer unbroken
    // localized labels enough room when the user increases accessibility text.
    val railWidth = if (expanded) 224.dp else (88f * LocalDensity.current.fontScale.coerceIn(1f, 2f)).dp
    val background = MaterialTheme.colorScheme.surfaceContainerLow
    val border = MaterialTheme.colorScheme.outlineVariant
    Row(modifier = Modifier.fillMaxHeight()) {
        Surface(
            color = background,
            modifier = Modifier.width(railWidth)
                .fillMaxHeight()
                .testTag(if (expanded) "primary_navigation_expanded" else "primary_navigation_compact")
        ) {
            Column(
                modifier = Modifier.fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Vertical))
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = if (expanded) 14.dp else 10.dp, vertical = 16.dp)
                    .selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                railDestinations.forEach { destination ->
                    val selected = currentRoute == destination.route
                    val icon = if (selected) destination.selectedIcon else destination.unselectedIcon
                    val foreground = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    Surface(
                        shape = RoundedCornerShape(if (expanded) 999.dp else 18.dp),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        contentColor = foreground,
                        modifier = Modifier.fillMaxWidth()
                            .heightIn(min = if (expanded) 52.dp else 56.dp)
                            .testTag(destination.tag)
                            .selectable(selected = selected, role = Role.Tab,
                                onClick = { onSelect(destination.route) })
                    ) {
                        if (expanded) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
                                RailLabel(destination.label, selected, expanded = true, modifier = Modifier.weight(1f))
                            }
                        } else {
                            Column(
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
                                // Give centered labels the full bounded tile width rather than
                                // relying on the paragraph's intrinsic width for localized text.
                                RailLabel(destination.label, selected, expanded = false,
                                    modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }
        }
        VerticalDivider(modifier = Modifier.fillMaxHeight(), color = border)
    }
}

@Composable
private fun RailLabel(
    @StringRes label: Int,
    selected: Boolean,
    expanded: Boolean,
    modifier: Modifier = Modifier
) {
    Text(
        stringResource(label),
        modifier = modifier,
        style = if (expanded) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium,
        fontSize = if (expanded) 13.sp else 12.sp,
        lineHeight = if (expanded) 18.sp else 16.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        textAlign = if (expanded) TextAlign.Start else TextAlign.Center
    )
}
