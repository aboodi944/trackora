package com.example.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AssignmentInd
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.R
import com.example.data.WorkspaceScope
import com.example.ui.AssetViewModel
import com.example.ui.components.descRes
import com.example.ui.components.nameRes
import com.example.ui.theme.TrackoraMonoFontFamily
import com.example.ui.theme.ThemeMode
import com.example.ui.update.AppUpdatesCard
import com.example.ui.update.PlayUpdates

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: AssetViewModel,
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    onThemeModeChange: (ThemeMode) -> Unit = {},
    onPeople: (() -> Unit)? = null,
    onCustody: (() -> Unit)? = null,
    onLocations: (() -> Unit)? = null,
    onRepairs: (() -> Unit)? = null,
    onLicenses: (() -> Unit)? = null,
    onReservations: (() -> Unit)? = null,
    onLoans: (() -> Unit)? = null,
    onConsumables: (() -> Unit)? = null,
    onReminders: (() -> Unit)? = null,
    onData: (() -> Unit)? = null
) {
    val state by viewModel.inventoryState.collectAsStateWithLifecycle()
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val currentWorkspace = state.scope
    val pendingMutations = state.pendingMutationCount
    val sync by viewModel.testSync.collectAsStateWithLifecycle()
    val ar = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "ar"
    val accountSync = if (currentWorkspace is WorkspaceScope.Account) sync else AssetViewModel.TestSync.OFF
    val context = LocalContext.current
    val isGoogleSignInConfigured = remember {
        try {
            val resId = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
            val id = if (resId != 0) context.getString(resId) else ""
            id.isNotEmpty() && com.google.firebase.FirebaseApp.getApps(context).isNotEmpty()
        } catch (e: Exception) {
            false
        }
    }

    var signInFailed by remember { mutableStateOf(false) }
    LaunchedEffect(authState) {
        if (authState !is AssetViewModel.AuthState.SignedOut) {
            signInFailed = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.nav_settings),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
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
                val operations = listOfNotNull(
                    onPeople?.let { Triple("open_people", R.string.people_title to R.string.menu_people_sub, it) },
                    onCustody?.let { Triple("open_custody", R.string.custody_title to R.string.menu_custody_sub, it) },
                    onReminders?.let { Triple("open_reminders", R.string.reminders_title to R.string.menu_reminders_sub, it) },
                    onLoans?.let { Triple("open_loans", R.string.loans_title to R.string.menu_loans_sub, it) },
                    onReservations?.let { Triple("open_reservations", R.string.reservations_title to R.string.menu_reservations_sub, it) },
                    onRepairs?.let { Triple("open_repairs", R.string.repairs_report_title to R.string.menu_repairs_sub, it) },
                    onLocations?.let { Triple("open_locations", R.string.locations_title to R.string.menu_locations_sub, it) },
                    onConsumables?.let { Triple("open_consumables", R.string.stock_title to R.string.menu_stock_sub, it) },
                    onLicenses?.let { Triple("open_licenses", R.string.licenses_title to R.string.menu_licenses_sub, it) }
                )
                if (operations.isNotEmpty()) MenuGroup(stringResource(R.string.menu_operations), operations)
                onData?.let {
                    MenuGroup(stringResource(R.string.menu_data), listOf(Triple("open_data", R.string.data_title to R.string.menu_data_sub, it)))
                }
                CompanyBrandingCard(currentWorkspace, isCurrent = {
                    viewModel.inventoryState.value.scope == currentWorkspace
                })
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
                            text = stringResource(R.string.auth_section),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.semantics { heading() }
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        when (val currentAuth = authState) {
                            is AssetViewModel.AuthState.SignedIn -> {
                                Text(
                                    text = stringResource(R.string.auth_status_signed_in, currentAuth.email),
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.testTag("auth_status_text")
                                )
                                androidx.compose.foundation.layout.Spacer(modifier = Modifier.height(4.dp))
                                OutlinedButton(
                                    onClick = { viewModel.signOut(context) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("sign_out_button")
                                ) {
                                    Text(stringResource(R.string.sign_out))
                                }
                            }
                            is AssetViewModel.AuthState.SigningIn -> {
                                Text(
                                    text = stringResource(R.string.signing_in),
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.testTag("auth_status_text")
                                )
                            }
                            is AssetViewModel.AuthState.SignedOut -> {
                                if (isGoogleSignInConfigured) {
                                    Text(
                                        text = stringResource(R.string.auth_status_signed_out),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.testTag("auth_status_text")
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    if (signInFailed) {
                                        Text(
                                            text = stringResource(R.string.auth_retry_prompt),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.testTag("auth_error_text")
                                                .semantics { liveRegion = LiveRegionMode.Polite }
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                    }
                                    Button(
                                        onClick = {
                                            signInFailed = false
                                            viewModel.signInWithGoogle(context) { success, _ ->
                                                signInFailed = !success
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth().testTag(
                                            if (signInFailed) "retry_sign_in_button" else "google_sign_in_button"
                                        )
                                    ) {
                                        Text(stringResource(if (signInFailed) R.string.auth_retry_action else R.string.sign_in_google))
                                    }
                                } else {
                                    Text(
                                        text = stringResource(R.string.auth_unavailable),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.testTag("auth_status_text")
                                    )
                                }
                            }
                        }
                    }
                }

                PrivacyAndAccountCard { page -> TrackoraPublicLinks.open(context, page) }
                if (PlayUpdates.enabled) {
                    AppUpdatesCard(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE) {
                        PlayUpdates.openListing(context)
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
                            text = stringResource(R.string.settings_workspaces_section),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.semantics { heading() }
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        WorkspaceScope.entries.forEach { scope ->
                            val selected = scope == currentWorkspace
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(
                                        role = Role.RadioButton,
                                        onClick = { viewModel.setWorkspace(scope) }
                                    )
                                    .padding(vertical = 4.dp)
                                    .testTag("settings_ws_${scope.id}"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = selected,
                                    onClick = null
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(scope.nameRes()),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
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
                            text = stringResource(R.string.settings_storage_section),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.semantics { heading() }
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        DetailRow(
                            label = stringResource(R.string.settings_storage_engine),
                            value = stringResource(R.string.settings_storage_engine_value)
                        )
                        DetailRow(
                            label = stringResource(R.string.settings_cloud_status),
                            value = when (accountSync) {
                                AssetViewModel.TestSync.OFF -> stringResource(R.string.settings_cloud_status_value)
                                AssetViewModel.TestSync.RUNNING -> if (ar) "جارٍ المزامنة…" else "Syncing…"
                                AssetViewModel.TestSync.CONFLICT -> if (ar) "تعارض في المزامنة" else "Sync conflict"
                                AssetViewModel.TestSync.LOCAL_ONLY -> if (ar) "أصول محلية فقط" else "Local-only assets"
                                AssetViewModel.TestSync.PENDING -> if (ar) "بانتظار إعادة المحاولة" else "Retry pending"
                                AssetViewModel.TestSync.CHECKED -> if (pendingMutations > 0) {
                                    if (ar) "تغييرات معلّقة" else "Changes pending"
                                } else if (ar) "تم فحص الأصول" else "Assets checked"
                            },
                            valueTag = "settings_sync_status"
                        )
                        DetailRow(
                            label = stringResource(R.string.settings_pending_queue),
                            value = pendingMutations.toString(),
                            valueFontFamily = TrackoraMonoFontFamily,
                            valueTag = "settings_pending_mutations"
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
                        modifier = Modifier.padding(16.dp).selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.appearance_section),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.semantics { heading() }
                        )
                        ThemeMode.entries.forEach { mode ->
                            val selected = mode == themeMode
                            val label = when (mode) {
                                ThemeMode.SYSTEM -> R.string.theme_system
                                ThemeMode.LIGHT -> R.string.theme_light
                                ThemeMode.DARK -> R.string.theme_dark
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .selectable(selected, role = Role.RadioButton) { onThemeModeChange(mode) }
                                    .testTag("theme_${mode.name.lowercase(java.util.Locale.ROOT)}")
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = selected, onClick = null)
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(stringResource(label), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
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
                            text = stringResource(R.string.settings_identity_section),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.semantics { heading() }
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        DetailRow(
                            label = stringResource(R.string.settings_current_id),
                            value = BuildConfig.APPLICATION_ID,
                            valueFontFamily = TrackoraMonoFontFamily
                        )
                        DetailRow(
                            label = stringResource(R.string.settings_prod_id),
                            value = BuildConfig.TARGET_PRODUCTION_APP_ID,
                            valueFontFamily = TrackoraMonoFontFamily
                        )
                        DetailRow(
                            label = stringResource(R.string.settings_debug_id),
                            value = BuildConfig.TARGET_DEBUG_APP_ID,
                            valueFontFamily = TrackoraMonoFontFamily
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun PrivacyAndAccountCard(
    openPage: (TrackoraPublicPage) -> Boolean
) {
    var linkError by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth().testTag("privacy_account_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.privacy_account_section),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(
                text = stringResource(R.string.privacy_account_description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(
                onClick = {
                    linkError = !openPage(TrackoraPublicPage.PRIVACY_POLICY)
                },
                modifier = Modifier.fillMaxWidth().testTag("open_privacy_policy")
            ) {
                Text(stringResource(R.string.privacy_policy_action))
            }
            OutlinedButton(
                onClick = {
                    linkError = !openPage(TrackoraPublicPage.ACCOUNT_DELETION)
                },
                modifier = Modifier.fillMaxWidth().testTag("open_account_deletion")
            ) {
                Text(stringResource(R.string.account_deletion_action))
            }
            Text(
                text = stringResource(R.string.account_deletion_notice),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (linkError) {
                Text(
                    text = stringResource(R.string.privacy_link_error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("privacy_link_error")
                        .semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
        }
    }
}


@Composable
private fun MenuGroup(title: String, rows: List<Triple<String, Pair<Int, Int>, () -> Unit>>) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp).semantics { heading() }
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            rows.forEachIndexed { index, (tag, labels, onClick) ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                val icon = when (tag) {
                    "open_people" -> Icons.Default.People
                    "open_custody" -> Icons.Default.AssignmentInd
                    "open_reminders" -> Icons.Default.Notifications
                    "open_loans" -> Icons.Default.CalendarToday
                    "open_reservations" -> Icons.Default.Event
                    "open_repairs" -> Icons.Default.Build
                    "open_locations" -> Icons.Default.LocationOn
                    "open_consumables" -> Icons.Default.Inventory2
                    "open_licenses" -> Icons.Default.VpnKey
                    else -> Icons.Default.Storage
                }
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp)
                        .clickable(role = Role.Button, onClick = onClick).testTag(tag)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        modifier = Modifier.size(40.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(labels.first),
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            stringResource(labels.second),
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
