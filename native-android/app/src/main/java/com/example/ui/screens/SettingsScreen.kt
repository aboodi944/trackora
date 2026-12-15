package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.example.data.Build43GuestBridge
import com.example.data.UpgradeResult
import com.example.data.RestoreResult
import com.example.BuildConfig
import com.example.R
import com.example.data.WorkspaceScope
import com.example.ui.AssetViewModel
import com.example.ui.components.descRes
import com.example.ui.components.nameRes
import com.example.ui.theme.TrackoraMonoFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: AssetViewModel) {
    val state by viewModel.inventoryState.collectAsStateWithLifecycle()
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val currentWorkspace = state.scope
    val pendingMutations = state.pendingMutationCount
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
                        text = stringResource(R.string.settings_title),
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
                if (authState is AssetViewModel.AuthState.SignedOut &&
                    currentWorkspace == WorkspaceScope.DEFAULT && isGoogleSignInConfigured &&
                    Build43GuestBridge.allowed(context.packageName, context.applicationInfo.flags)) {
                    androidx.compose.runtime.key(state.generation) { GuestRecovery(viewModel) }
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
                                if (currentWorkspace is WorkspaceScope.Account && isGoogleSignInConfigured &&
                                    com.example.data.LegacyFirestoreSource.releaseEligible(
                                        context.packageName, context.applicationInfo.flags, BuildConfig.LEGACY_CONFIGURED)) {
                                    androidx.compose.runtime.key(state.generation) {
                                        AccountRecovery(viewModel, currentWorkspace, state.generation)
                                    }
                                }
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
                            value = stringResource(R.string.settings_cloud_status_value)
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
private fun GuestRecovery(viewModel: AssetViewModel) {
    val context = LocalContext.current
    val release = context.packageName == BuildConfig.TARGET_PRODUCTION_APP_ID
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<UpgradeResult?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(if (release) R.string.guest_restore_scope else R.string.debug_guest_scope), style = MaterialTheme.typography.bodySmall)
        OutlinedButton(enabled = !running, onClick = {
            if (!running) {
                running = true
                result = null
                scope.launch {
                    try {
                        result = viewModel.importGuestAssets(context)
                    } finally {
                        running = false
                    }
                }
            }
        }) {
            Text(stringResource(when {
                running -> R.string.debug_guest_running
                release -> R.string.guest_restore_action
                else -> R.string.debug_guest_import
            }))
        }
        val status = when (val outcome = result) {
            is UpgradeResult.Success -> stringResource(R.string.debug_guest_count, outcome.inserted, outcome.unchanged)
            UpgradeResult.ReviewRequired -> stringResource(R.string.debug_guest_review)
            is UpgradeResult.Failed -> stringResource(when (outcome) {
                UpgradeResult.Failed.CONFLICT -> R.string.debug_guest_conflict
                UpgradeResult.Failed.SESSION -> R.string.debug_guest_session
                UpgradeResult.Failed.STORAGE, UpgradeResult.Failed.INVALID -> R.string.debug_guest_error
            })
            null -> null
        }
        if (status != null) Text(status, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

@Composable
private fun AccountRecovery(viewModel: AssetViewModel, account: WorkspaceScope.Account, generation: Long) {
    val scope = rememberCoroutineScope()
    val ar = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "ar"
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<RestoreResult?>(null) }
    Text(if (ar) "استرجع بيانات الأصول الأساسية من حسابك. لن تُرفع التعديلات المحلية."
        else "Recover basic asset details from this account. Local changes stay on this device.",
        style = MaterialTheme.typography.bodySmall)
    OutlinedButton(enabled = !running, modifier = Modifier.fillMaxWidth().testTag("restore_account_assets"),
        onClick = {
            if (!running) {
                running = true
                result = null
                scope.launch {
                    try { result = viewModel.restoreAccountAssets(account, generation) }
                    finally { running = false }
                }
            }
        }) {
        Text(if (running) { if (ar) "جارٍ الاسترجاع…" else "Restoring…" }
            else if (ar) "استرجاع أصول الحساب" else "Restore account assets")
    }
    val message = when (val status = result) {
        is RestoreResult.Success -> if (ar)
            "تمت إضافة ${status.inserted} وتحديث ${status.updated} دون تغيير ${status.unchanged}."
            else "Added ${status.inserted}, updated ${status.updated}, unchanged ${status.unchanged}."
        is RestoreResult.NeedsReview -> if (ar)
            "تم استرجاع الأصول المتاحة. راجع السجلات المحلية قبل المتابعة."
            else "Recovered available assets. Review local records before continuing."
        RestoreResult.Failed.CONFLICT -> if (ar) "تعارض في البيانات. تم الاحتفاظ بالتعديلات المحلية."
            else "Records conflict. Your local changes are safe."
        RestoreResult.Failed.SESSION -> if (ar) "تحقق من حساب Google وحاول مجددًا."
            else "Check your Google account and try again."
        is RestoreResult.Failed -> if (ar) "تعذّر التحقق من بيانات الحساب. حاول مجددًا."
            else "Could not verify the account inventory. Try again."
        null -> null
    }
    if (message != null) Text(message, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}
