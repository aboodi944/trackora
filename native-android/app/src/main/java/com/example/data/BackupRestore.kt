package com.example.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import org.json.JSONObject

sealed interface RestoreCheck {
    data class Ready(val document: JSONObject, val counts: Map<String, Int>) : RestoreCheck
    data object NotBackup : RestoreCheck
    data object NewerVersion : RestoreCheck
    data object WorkspaceNotEmpty : RestoreCheck
}

sealed interface BackupRestoreResult {
    data class Restored(val records: Int) : BackupRestoreResult
    data object WorkspaceChanged : BackupRestoreResult
    data object WorkspaceNotEmpty : BackupRestoreResult
    /** Earlier database transactions committed before a later database could be restored. */
    data class Partial(val records: Int) : BackupRestoreResult
    data object Failed : BackupRestoreResult
}

/**
 * Restores a workspace backup into the current workspace, only when that workspace is empty.
 * Devices go through [AssetRepository.restoreAsset] (sync outbox included); every other table is
 * inserted column by column, limited to columns this app version has, with the workspace id
 * rewritten to the current workspace. Nothing is ever overwritten.
 */
class WorkspaceRestorer(
    private val inventory: AppDatabase,
    private val assets: AssetRepository,
    private val others: Map<String, SupportSQLiteDatabase>
) {
    fun parse(text: String): JSONObject? = try {
        JSONObject(text).takeIf { it.optString("format") == WorkspaceBackup.FORMAT }
    } catch (_: Exception) { null }

    private fun count(db: SupportSQLiteDatabase, table: String, workspaceId: String): Int =
        db.query("SELECT COUNT(*) FROM `$table` WHERE workspaceId = ?", arrayOf(workspaceId)).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }

    private fun columns(db: SupportSQLiteDatabase, table: String): Set<String> =
        db.query("PRAGMA table_info(`$table`)").use { c ->
            val i = c.getColumnIndexOrThrow("name")
            buildSet { while (c.moveToNext()) add(c.getString(i)) }
        }

    private fun empty(db: SupportSQLiteDatabase, workspaceId: String): Boolean =
        WorkspaceBackup.tables(db).none { count(db, it, workspaceId) > 0 }

    private fun inventoryEmpty(workspaceId: String): Boolean {
        val db = inventory.openHelper.writableDatabase
        // Sync history may represent prior remote records even if visible tables are empty.
        return empty(db, workspaceId) && count(db, "pending_mutations", workspaceId) == 0 &&
            count(db, "record_sync_state", workspaceId) == 0
    }

    /** Check every target database, including those omitted by an older or incomplete backup. */
    private fun targetEmpty(workspaceId: String): Boolean =
        inventoryEmpty(workspaceId) && others.values.all { empty(it, workspaceId) }

    fun check(text: String, workspaceId: String): RestoreCheck {
        val doc = parse(text) ?: return RestoreCheck.NotBackup
        if (doc.optInt("version", -1) > WorkspaceBackup.VERSION) return RestoreCheck.NewerVersion
        if (doc.optInt("version", -1) != WorkspaceBackup.VERSION ||
            doc.optJSONObject("databases") == null) return RestoreCheck.NotBackup
        val counts = try { WorkspaceBackup.counts(doc) }
            catch (_: Exception) { return RestoreCheck.NotBackup }
        if (!targetEmpty(workspaceId)) return RestoreCheck.WorkspaceNotEmpty
        return RestoreCheck.Ready(doc, counts)
    }

    private fun put(values: ContentValues, key: String, value: Any?) {
        when (value) {
            null, JSONObject.NULL -> values.putNull(key)
            is Int -> values.put(key, value.toLong())
            is Long -> values.put(key, value)
            is Double -> values.put(key, value)
            is Boolean -> values.put(key, if (value) 1L else 0L)
            else -> values.put(key, value.toString())
        }
    }

    private fun asset(row: JSONObject) = AssetEntity(
        id = row.getString("id"), workspaceId = row.getString("workspaceId"), assetTag = row.getString("assetTag"),
        normalizedTag = row.getString("normalizedTag"), manufacturer = row.getString("manufacturer"),
        model = row.getString("model"), serialNumber = row.optString("serialNumber"), location = row.optString("location"),
        category = row.getString("category"), availability = row.getString("availability"),
        isArchived = row.optLong("isArchived", 0L) != 0L,
        archivedAt = if (row.isNull("archivedAt")) null else row.optLong("archivedAt"),
        version = 1L, createdAt = row.optLong("createdAt"), updatedAt = row.optLong("updatedAt")
    )

    private fun insertTables(db: SupportSQLiteDatabase, tables: JSONObject, workspaceId: String, skip: Set<String>): Int {
        var inserted = 0
        val known = WorkspaceBackup.tables(db).toSet()
        tables.keys().forEach { table ->
            if (table in skip || table !in known) return@forEach
            val cols = columns(db, table)
            val rows = tables.getJSONArray(table)
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val values = ContentValues()
                row.keys().forEach { k -> if (k in cols) put(values, k, row.opt(k)) }
                values.put("workspaceId", workspaceId)
                check(db.insert("`$table`", SQLiteDatabase.CONFLICT_ABORT, values) != -1L)
                inserted++
            }
        }
        return inserted
    }

    suspend fun restore(document: JSONObject, scope: WorkspaceScope, isCurrent: () -> Boolean): BackupRestoreResult {
        val dbs = document.optJSONObject("databases") ?: return BackupRestoreResult.Failed
        if (!isCurrent()) return BackupRestoreResult.WorkspaceChanged
        var total = 0
        return try {
            if (document.optString("format") != WorkspaceBackup.FORMAT ||
                document.optInt("version", -1) != WorkspaceBackup.VERSION) return BackupRestoreResult.Failed
            WorkspaceBackup.counts(document) // Reject malformed table arrays before any writes.
            if (!targetEmpty(scope.id)) return BackupRestoreResult.WorkspaceNotEmpty
            if (!isCurrent()) return BackupRestoreResult.WorkspaceChanged
            dbs.optJSONObject("inventory")?.let { tables ->
                total += inventory.withTransaction {
                    if (!isCurrent()) throw Abort(BackupRestoreResult.WorkspaceChanged)
                    if (!targetEmpty(scope.id)) throw Abort(BackupRestoreResult.WorkspaceNotEmpty)
                    var n = 0
                    tables.optJSONArray("assets")?.let { rows ->
                        for (i in 0 until rows.length()) {
                            if (assets.restoreAsset(scope.id, asset(rows.getJSONObject(i))) !is AssetWriteResult.Success)
                                throw Abort(BackupRestoreResult.Failed)
                            n++
                        }
                    }
                    n += insertTables(inventory.openHelper.writableDatabase, tables, scope.id, setOf("assets"))
                    if (!isCurrent()) throw Abort(BackupRestoreResult.WorkspaceChanged)
                    n
                }
            }
            dbs.keys().forEach { name ->
                if (name == "inventory") return@forEach
                val db = others[name] ?: return@forEach
                db.beginTransaction()
                val inserted = try {
                    if (!isCurrent()) throw Abort(BackupRestoreResult.WorkspaceChanged)
                    if (!empty(db, scope.id)) throw Abort(BackupRestoreResult.WorkspaceNotEmpty)
                    val n = insertTables(db, dbs.getJSONObject(name), scope.id, emptySet())
                    if (!isCurrent()) throw Abort(BackupRestoreResult.WorkspaceChanged)
                    db.setTransactionSuccessful()
                    n
                } finally { db.endTransaction() }
                total += inserted
            }
            BackupRestoreResult.Restored(total)
        } catch (abort: Abort) {
            if (total > 0) BackupRestoreResult.Partial(total) else abort.result
        } catch (_: Exception) {
            if (total > 0) BackupRestoreResult.Partial(total) else BackupRestoreResult.Failed
        }
    }

    private class Abort(val result: BackupRestoreResult) : RuntimeException()
}
