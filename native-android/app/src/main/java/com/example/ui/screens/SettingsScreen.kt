package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.AssignmentTurnedIn
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material.icons.outlined.WorkspacePremium
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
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
    dynamicColor: Boolean = false,
    onDynamicColorChange: (Boolean) -> Unit = {},
    onPeople: (() -> Unit)? = null,
    onCustody: (() -> Unit)? = null,
    onLocations: (() -> Unit)? = null,
    onRepairs: (() -> Unit)? = null,
    onLicenses: (() -> Unit)? = null,
    onReservations: (() -> Unit)? = null,
    onLoans: (() -> Unit)? = null,
    onConsumables: (() -> Unit)? = null,
    onReminders: (() -> Unit)? = null,
    onData: (() -> Unit)? = null,
    onPlans: (() -> Unit)? = null
) {
    val state by viewModel.inventoryState.collectAsStateWithLifecycle()
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val currentWorkspace = state.scope
    val pendingMutations = state.pendingMutationCount
    val sync by viewModel.testSync.collectAsStateWithLifecycle()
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
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 800.dp)
                    .fillMaxWidth(),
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
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text(
                            text = stringResource(R.string.settings_storage_section),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.semantics { heading() }
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        DetailRow(
                            label = stringResource(R.string.settings_cloud_status),
                            value = when (accountSync) {
                                AssetViewModel.TestSync.OFF -> stringResource(R.string.settings_cloud_status_value)
                                AssetViewModel.TestSync.RUNNING -> stringResource(R.string.sync_running)
                                AssetViewModel.TestSync.CONFLICT -> stringResource(R.string.sync_status_conflict)
                                AssetViewModel.TestSync.LOCAL_ONLY -> stringResource(R.string.sync_status_local)
                                AssetViewModel.TestSync.PENDING -> stringResource(R.string.sync_status_retry)
                                AssetViewModel.TestSync.CHECKED -> if (pendingMutations > 0) {
                                    stringResource(R.string.sync_status_pending)
                                } else stringResource(R.string.sync_status_checked)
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

                onPlans?.let {
                    MenuGroup(stringResource(R.string.plans_menu_group), listOf(Triple("open_plans", R.string.plans_title to R.string.plans_menu_sub, it)))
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
                        modifier = Modifier.padding(16.dp).selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.appearance_section),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.semantics { heading() }
                        )
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.dynamic_color_title), modifier = Modifier.weight(1f))
                                androidx.compose.material3.Switch(checked = dynamicColor, onCheckedChange = onDynamicColorChange,
                                    modifier = Modifier.testTag("settings_dynamic_color"))
                            }
                        }
                        com.example.ui.SoundFeedbackSettingRow()
                        SettingsGrid(ThemeMode.entries, compactChoices = true) { mode, modifier, _ ->
                            val selected = mode == themeMode
                            val label = when (mode) {
                                ThemeMode.SYSTEM -> R.string.theme_system
                                ThemeMode.LIGHT -> R.string.theme_light
                                ThemeMode.DARK -> R.string.theme_dark
                            }
                            Row(
                                modifier = modifier.heightIn(min = 48.dp)
                                    .selectable(selected, role = Role.RadioButton) { onThemeModeChange(mode) }
                                    .testTag("theme_${mode.name.lowercase(java.util.Locale.ROOT)}")
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = selected, onClick = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(label), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                LanguageCard()

                PrivacyAndAccountCard { page -> TrackoraPublicLinks.open(context, page) }
                if (PlayUpdates.enabled) {
                    AppUpdatesCard(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE) {
                        PlayUpdates.openListing(context)
                    }
                }

                if (BuildConfig.DEBUG) {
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


// Base density on the actual content width after the adaptive app navigation takes its space.
internal fun settingsColumnCount(widthDp: Float, fontScale: Float): Int = when {
    fontScale >= 1.3f || widthDp < 320f -> 1
    widthDp >= 620f -> 3
    else -> 2
}

@Composable
private fun <T> SettingsGrid(
    items: List<T>,
    modifier: Modifier = Modifier,
    compactChoices: Boolean = false,
    item: @Composable (T, Modifier, Boolean) -> Unit
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val fontScale = LocalDensity.current.fontScale
        val columns = (if (compactChoices && maxWidth.value >= 280f && fontScale < 1.3f)
            maxOf(2, settingsColumnCount(maxWidth.value, fontScale))
        else settingsColumnCount(maxWidth.value, fontScale))
            .coerceAtMost(items.size.coerceAtLeast(1))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items.chunked(columns).forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    row.forEach { entry ->
                        item(entry, Modifier.weight(1f).fillMaxHeight(), columns == 1)
                    }
                    repeat(columns - row.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuGroup(title: String, rows: List<Triple<String, Pair<Int, Int>, () -> Unit>>) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp).semantics { heading() })
        SettingsGrid(rows) { (tag, labels, onClick), modifier, singleColumn ->
            val description = stringResource(labels.second)
            val icon = when (tag) {
                "open_people" -> Icons.Outlined.People
                "open_custody" -> Icons.Outlined.AssignmentTurnedIn
                "open_reminders" -> Icons.Outlined.Notifications
                "open_loans" -> Icons.Outlined.EventAvailable
                "open_reservations" -> Icons.Outlined.Event
                "open_repairs" -> Icons.Outlined.Build
                "open_locations" -> Icons.Outlined.Place
                "open_consumables" -> Icons.Outlined.Inventory2
                "open_licenses" -> Icons.Outlined.VpnKey
                "open_plans" -> Icons.Outlined.WorkspacePremium
                else -> Icons.Outlined.Storage
            }
            Card(
                modifier = modifier.heightIn(min = 64.dp).testTag(tag)
                    .then(if (singleColumn) Modifier else Modifier.semantics {
                        contentDescription = description
                    }),
                onClick = onClick,
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().fillMaxHeight()
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        modifier = Modifier.size(32.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(labels.first), style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold)
                        if (singleColumn) Text(description, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun LanguageCard() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    var current by remember(context, configuration) { mutableStateOf(com.example.ui.AppLanguage.current(context)) }
    Card(
        modifier = Modifier.fillMaxWidth().testTag("language_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp).selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = stringResource(R.string.language_section),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
            val options = listOf("" to stringResource(R.string.language_system)) + com.example.ui.AppLanguage.supported
            SettingsGrid(options, compactChoices = true) { (tag, label), modifier, _ ->
                val selected = tag == current
                Row(
                    modifier = modifier.heightIn(min = 48.dp)
                        .selectable(selected, role = Role.RadioButton) {
                            if (!selected && com.example.ui.AppLanguage.set(context, tag)) {
                                current = tag
                                // On Android 13+ LocaleManager performs the configuration update.
                                if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) {
                                    var c = context
                                    while (c is android.content.ContextWrapper && c !is android.app.Activity) c = c.baseContext
                                    (c as? android.app.Activity)?.recreate()
                                }
                            }
                        }
                        .testTag("language_${tag.ifEmpty { "system" }}")
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = selected, onClick = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}
