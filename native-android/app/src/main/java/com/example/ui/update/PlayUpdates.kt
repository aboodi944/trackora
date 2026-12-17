package com.example.ui.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.BuildConfig
import com.example.R
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.install.model.UpdateAvailability
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

internal object PlayUpdates {
    private const val PACKAGE = "com.trackora.itassets"
    private const val STORE = "com.android.vending"

    // Never check for production updates from development previews, debug APKs or test fixtures.
    val enabled: Boolean
        get() = !BuildConfig.DEBUG && BuildConfig.APPLICATION_ID == PACKAGE

    suspend fun eligibleVersion(context: Context): Int? {
        if (!enabled) return null
        return withTimeoutOrNull(8_000L) {
            suspendCancellableCoroutine<Int?> { continuation ->
                try {
                    AppUpdateManagerFactory.create(context.applicationContext).appUpdateInfo
                        .addOnCompleteListener { task ->
                            val code = runCatching {
                                if (task.isSuccessful) task.result?.let { info ->
                                    if (info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE)
                                        info.availableVersionCode() else null
                                } else null
                            }.getOrNull()
                            if (continuation.isActive) continuation.resume(code)
                        }
                } catch (_: RuntimeException) {
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }
    }

    /** Only open the official fixed Play listing; no APK download or install permissions. */
    fun openListing(context: Context): Boolean {
        fun launch(intent: Intent): Boolean = try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: RuntimeException) {
            false
        }
        return launch(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$PACKAGE")).setPackage(STORE)) ||
            launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$PACKAGE")))
    }
}

/** Checks while the Activity is resumed, not on a background timer. Failures are silent. */
@Composable
internal fun PlayUpdateReminder() {
    if (!PlayUpdates.enabled) return
    val context = LocalContext.current
    val appContext = context.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val preferences = remember(appContext) {
        appContext.getSharedPreferences("trackora2_update_reminder", Context.MODE_PRIVATE)
    }
    var pendingCode by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(lifecycle, appContext) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            pendingCode = null
            val available = PlayUpdates.eligibleVersion(appContext)
            if (UpdateReminderPolicy.shouldPrompt(
                    BuildConfig.VERSION_CODE, available,
                    preferences.getInt("snoozed_version", 0),
                    preferences.getLong("snoozed_at", 0L),
                    System.currentTimeMillis()
                )) pendingCode = available
        }
    }

    pendingCode?.let { version ->
        fun snooze() {
            preferences.edit().putInt("snoozed_version", version)
                .putLong("snoozed_at", System.currentTimeMillis()).apply()
            pendingCode = null
        }
        UpdateAvailableDialog(
            availableCode = version,
            onLater = { snooze() },
            onOpenStore = {
                val opened = PlayUpdates.openListing(context)
                if (opened) snooze()
                opened
            }
        )
    }
}

@Composable
internal fun UpdateAvailableDialog(
    availableCode: Int,
    onLater: () -> Unit,
    onOpenStore: () -> Boolean
) {
    var launchFailed by remember(availableCode) { mutableStateOf(false) }
    AlertDialog(
        modifier = Modifier.testTag("update_available_dialog"),
        onDismissRequest = onLater,
        title = { Text(stringResource(R.string.update_available_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.update_available_message, availableCode))
                if (launchFailed) Text(
                    stringResource(R.string.update_open_failed),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("update_open_failed").semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { launchFailed = !onOpenStore() },
                modifier = Modifier.testTag("update_open_play")
            ) { Text(stringResource(R.string.update_open_play)) }
        },
        dismissButton = {
            TextButton(onClick = onLater, modifier = Modifier.testTag("update_later")) {
                Text(stringResource(R.string.update_later))
            }
        }
    )
}

@Composable
internal fun AppUpdatesCard(
    versionName: String,
    versionCode: Int,
    onOpenStore: () -> Boolean
) {
    var launchFailed by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth().testTag("app_updates_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.update_section), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.update_installed_version, versionName, versionCode),
                modifier = Modifier.testTag("installed_version"))
            OutlinedButton(
                onClick = { launchFailed = !onOpenStore() },
                modifier = Modifier.fillMaxWidth().testTag("check_updates")
            ) { Text(stringResource(R.string.update_check_action)) }
            if (launchFailed) Text(
                stringResource(R.string.update_open_failed),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("update_open_failed").semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
    }
}
