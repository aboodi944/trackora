package com.example.data

import android.database.sqlite.SQLiteException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * "Clear local data" for this device. The cloud copy is untouched. Clearing only runs when nothing
 * is waiting to reach the cloud: asset changes in the outbox, and any feature-table row, because the
 * feature sync is not running yet, so no feature row has been recorded as synced.
 */
object LocalDataReset {
    sealed interface Outcome {
        data class Cleared(val check: LocalClearGuard.Check) : Outcome
        data class Blocked(val check: LocalClearGuard.Check) : Outcome
        data object Failed : Outcome
    }

    /** Asset changes not yet sent, across all workspaces. */
    internal fun assetPending(db: AppDatabase): Int = count(db, "SELECT COUNT(*) FROM pending_mutations WHERE status = 'PENDING'")

    /** Feature rows across all workspaces. Each one is unsynced until the feature sync records it. */
    internal fun featureRows(db: AppDatabase): Int = (FeatureSync.TABLES + "custody_loan_extensions").sumOf { table ->
        try { count(db, "SELECT COUNT(*) FROM `$table`") } catch (_: SQLiteException) { 0 }
    }

    /** What a clear would find, without changing anything. */
    fun check(db: AppDatabase): LocalClearGuard.Check = LocalClearGuard.check(assetPending(db), featureRows(db))

    suspend fun clear(db: AppDatabase): Outcome {
        val check = check(db)
        if (!check.allowed) return Outcome.Blocked(check)
        return try {
            withContext(Dispatchers.IO) { db.clearAllTables() }
            Outcome.Cleared(check)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            Outcome.Failed
        }
    }

    private fun count(db: AppDatabase, sql: String): Int =
        db.openHelper.readableDatabase.query(sql).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
}
