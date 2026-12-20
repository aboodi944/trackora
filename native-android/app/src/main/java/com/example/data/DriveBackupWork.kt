package com.example.data

import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** Asks Google for a Drive access token limited to files Trackora creates. */
object DriveAuth {
    sealed interface Result {
        data class Token(val value: String) : Result
        data class NeedsConsent(val intent: PendingIntent) : Result
        data object Failed : Result
    }

    suspend fun authorize(context: Context, email: String?): Result = suspendCancellableCoroutine { cont ->
        val builder = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(DriveBackupClient.SCOPE)))
        if (!email.isNullOrBlank()) builder.setAccount(Account(email, "com.google"))
        try {
            Identity.getAuthorizationClient(context).authorize(builder.build())
                .addOnSuccessListener { result ->
                    val pending = result.pendingIntent
                    val token = result.accessToken
                    when {
                        result.hasResolution() && pending != null -> cont.resume(Result.NeedsConsent(pending))
                        !token.isNullOrBlank() -> cont.resume(Result.Token(token))
                        else -> cont.resume(Result.Failed)
                    }
                }
                .addOnFailureListener { if (cont.isActive) cont.resume(Result.Failed) }
        } catch (_: Exception) {
            if (cont.isActive) cont.resume(Result.Failed)
        }
    }

    fun tokenFrom(context: Context, data: Intent?): String? = try {
        Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data).accessToken
    } catch (_: Exception) { null }
}

/** Runs one backup of [workspaceId] to Drive with [token] and trims old backups. */
object DriveBackupRunner {
    suspend fun run(context: Context, workspaceId: String, token: String): DriveFile = withContext(Dispatchers.IO) {
        val document = WorkspaceBackupFile.build(context, workspaceId)
        val client = DriveBackupClient(token)
        val file = client.upload(DriveBackupClient.fileName(LicenseRules.today(), workspaceId), document.toString())
        runCatching { client.prune() }
        file
    }
}

class DriveBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val settings = DriveBackupSettings(applicationContext)
        val workspace = settings.workspaceId
        if (!settings.enabled || workspace.isNullOrBlank()) return Result.success()
        return when (val auth = DriveAuth.authorize(applicationContext, settings.email)) {
            is DriveAuth.Result.Token -> try {
                DriveBackupRunner.run(applicationContext, workspace, auth.value)
                settings.record(DriveBackupStatus.OK)
                Result.success()
            } catch (e: DriveException) {
                if (e.status == 401 || e.status == 403) { settings.record(DriveBackupStatus.NEEDS_PERMISSION); Result.success() }
                else { settings.record(DriveBackupStatus.FAILED); if (runAttemptCount < 3) Result.retry() else Result.success() }
            } catch (_: Exception) {
                settings.record(DriveBackupStatus.FAILED)
                if (runAttemptCount < 3) Result.retry() else Result.success()
            }
            is DriveAuth.Result.NeedsConsent -> { settings.record(DriveBackupStatus.NEEDS_PERMISSION); Result.success() }
            DriveAuth.Result.Failed -> { settings.record(DriveBackupStatus.FAILED); if (runAttemptCount < 3) Result.retry() else Result.success() }
        }
    }

    companion object {
        private const val DAILY = "trackora_drive_backup_daily"
        private const val NOW = "trackora_drive_backup_now"
        private val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<DriveBackupWorker>(24, TimeUnit.HOURS)
                .setConstraints(constraints)
                .setInitialDelay(12, TimeUnit.HOURS)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(DAILY)
            WorkManager.getInstance(context).cancelUniqueWork(NOW)
        }
    }
}
