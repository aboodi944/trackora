package com.example.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.automirrored.outlined.FactCheck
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ROUTE_ASSETS
import com.example.ROUTE_AUDITS
import com.example.ROUTE_HOME
import com.example.ROUTE_SETTINGS
import com.example.ui.theme.TrackoraDarkBg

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
    val icon: ImageVector
)

private val railDestinations = listOf(
    RailDestination(ROUTE_HOME, R.string.nav_home, "nav_home", Icons.Outlined.Home),
    RailDestination(ROUTE_ASSETS, R.string.nav_assets, "nav_assets", Icons.Outlined.Laptop),
    RailDestination(ROUTE_AUDITS, R.string.nav_audits, "nav_audits", Icons.AutoMirrored.Outlined.FactCheck),
    RailDestination(ROUTE_SETTINGS, R.string.nav_settings, "nav_settings", Icons.Outlined.GridView)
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
    val dark = MaterialTheme.colorScheme.background == TrackoraDarkBg
    val background = if (dark) Color(0xFF171A21) else Color.White
    val border = if (dark) Color(0x1AFFFFFF) else Color(0x1A0F172A)
    Row(modifier = Modifier.fillMaxHeight()) {
        Surface(
            color = background,
            modifier = Modifier.width(if (expanded) 224.dp else 88.dp)
                .fillMaxHeight()
                .testTag(if (expanded) "primary_navigation_expanded" else "primary_navigation_compact")
        ) {
            Column(
                modifier = Modifier.fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Vertical))
                    .padding(horizontal = if (expanded) 14.dp else 10.dp, vertical = 16.dp)
                    .selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                railDestinations.forEach { destination ->
                    val selected = currentRoute == destination.route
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
                                Icon(destination.icon, contentDescription = null, modifier = Modifier.size(20.dp))
                                RailLabel(destination.label, selected, modifier = Modifier.weight(1f))
                            }
                        } else {
                            Column(
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(destination.icon, contentDescription = null, modifier = Modifier.size(20.dp))
                                RailLabel(destination.label, selected)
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
private fun RailLabel(@StringRes label: Int, selected: Boolean, modifier: Modifier = Modifier) {
    Text(
        stringResource(label),
        modifier = modifier,
        style = MaterialTheme.typography.labelMedium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}
