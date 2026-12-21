package com.example.data

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.sqlite.db.SupportSQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Cloud sync for the 2.0 feature tables (everything except the device records, which keep their
 * own versioned outbox). Each local row is one `trackoraV2/{uid}/records/{table}-{sha256(key)}`
 * document holding the row as JSON; removals are tombstones.
 *
 * Three-way merge per row against the last synced hash:
 * - only the cloud changed: apply it locally;
 * - only this device changed: upload it;
 * - both changed: this device wins, except on a first sync, where the cloud copy wins.
 * A failed upload or download is retried on the next pass and never touches device sync.
 */
@Entity(tableName = "record_sync_state", primaryKeys = ["workspaceId", "recordId"])
data class RecordSyncState(
    val workspaceId: String,
    val recordId: String,
    val tableName: String,
    val hash: String,
    val syncedAt: Long
)

@Dao
interface RecordSyncDao {
    @Query("SELECT * FROM record_sync_state WHERE workspaceId = :workspace")
    suspend fun all(workspace: String): List<RecordSyncState>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(state: RecordSyncState)

    @Query("DELETE FROM record_sync_state WHERE workspaceId = :workspace AND recordId = :id")
    suspend fun remove(workspace: String, id: String)
}

data class RemoteRecord(val id: String, val table: String, val json: String, val deleted: Boolean, val updatedAt: Long)

interface RemoteRecordStore {
    /** Every record of the account from the server, or null when the server could not be read. */
    suspend fun list(uid: String): List<RemoteRecord>?
    suspend fun put(uid: String, record: RemoteRecord): Boolean
}

data class FeatureSyncReport(val uploaded: Int, val applied: Int, val failed: Boolean)

class FeatureSync(
    private val stateDb: AppDatabase,
    /** Table name to the database that holds it. */
    private val databases: Map<String, SupportSQLiteDatabase>,
    private val remote: RemoteRecordStore,
    private val clock: () -> Long = { System.currentTimeMillis() },
    /** Raw writes bypass Room's change tracking; this refreshes observers of other databases. */
    private val onApplied: () -> Unit = {}
) {
    companion object {
        val TABLES = listOf(
            "people", "locations", "asset_transfer_events", "custody_events", "active_custody", "company_branding",
            "repair_tickets", "repair_events", "software_licenses", "license_seats", "asset_reservations",
            "custody_loans", "consumables", "stock_movements", "asset_financials", "asset_specs"
        )
        private const val DELETED = "deleted"

        fun sha256(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

        fun recordId(table: String, key: String) = "$table-${sha256(key)}"
    }

    private data class LocalRow(val table: String, val id: String, val json: String, val hash: String, val key: JSONObject)

    private fun primaryKey(db: SupportSQLiteDatabase, table: String): List<String> =
        db.query("PRAGMA table_info(`$table`)").use { c ->
            val name = c.getColumnIndexOrThrow("name"); val pk = c.getColumnIndexOrThrow("pk")
            buildList { while (c.moveToNext()) if (c.getInt(pk) > 0) add(c.getInt(pk) to c.getString(name)) }
        }.sortedBy { it.first }.map { it.second }

    private fun columns(db: SupportSQLiteDatabase, table: String): Set<String> =
        db.query("PRAGMA table_info(`$table`)").use { c ->
            val i = c.getColumnIndexOrThrow("name")
            buildSet { while (c.moveToNext()) add(c.getString(i)) }
        }

    private fun value(c: Cursor, i: Int): Any = when (c.getType(i)) {
        Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
        Cursor.FIELD_TYPE_BLOB -> android.util.Base64.encodeToString(c.getBlob(i), android.util.Base64.NO_WRAP)
        else -> c.getString(i)
    }

    /** Canonical JSON: sorted keys, workspace id removed, so equal rows hash equally on every device. */
    private fun canonical(values: Map<String, Any>): String {
        val obj = JSONObject()
        values.keys.sorted().forEach { obj.put(it, values.getValue(it)) }
        return obj.toString()
    }

    private fun localRows(workspaceId: String): Map<String, LocalRow> {
        val out = HashMap<String, LocalRow>()
        for (table in TABLES) {
            val db = databases[table] ?: continue
            val pk = primaryKey(db, table).filter { it != "workspaceId" }
            db.query("SELECT * FROM `$table` WHERE workspaceId = ?", arrayOf(workspaceId)).use { c ->
                while (c.moveToNext()) {
                    val values = LinkedHashMap<String, Any>()
                    for (i in 0 until c.columnCount) {
                        val name = c.getColumnName(i)
                        if (name != "workspaceId") values[name] = value(c, i)
                    }
                    val key = JSONObject().apply { pk.forEach { put(it, values[it] ?: JSONObject.NULL) } }
                    val json = canonical(values)
                    val id = recordId(table, JSONArray(pk.map { values[it] ?: JSONObject.NULL }).toString())
                    out[id] = LocalRow(table, id, json, sha256(json), key)
                }
            }
        }
        return out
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

    private fun upsert(table: String, workspaceId: String, json: String) {
        val db = databases.getValue(table)
        val cols = columns(db, table)
        val row = JSONObject(json)
        val values = ContentValues()
        row.keys().forEach { k -> if (k in cols && k != "workspaceId") put(values, k, row.opt(k)) }
        values.put("workspaceId", workspaceId)
        db.insert("`$table`", SQLiteDatabase.CONFLICT_REPLACE, values)
    }

    private fun delete(local: LocalRow, workspaceId: String) {
        val db = databases.getValue(local.table)
        val names = local.key.keys().asSequence().toList()
        val where = (listOf("workspaceId = ?") + names.map { "`$it` = ?" }).joinToString(" AND ")
        val args: Array<Any?> = (listOf<Any?>(workspaceId) + names.map { local.key.get(it) }).toTypedArray()
        db.delete("`${local.table}`", where, args)
    }

    /**
     * Records that have changes not yet reflected in the cloud: rows whose hash differs from the
     * last synced hash (including rows never synced), plus synced rows that were deleted locally.
     */
    suspend fun unsyncedCount(workspaceId: String): Int {
        val local = localRows(workspaceId)
        val synced = stateDb.recordSyncDao().all(workspaceId).associateBy { it.recordId }
        val changedOrNew = local.values.count { synced[it.id]?.hash != it.hash }
        val deletedLocally = synced.keys.count { it !in local }
        return changedOrNew + deletedLocally
    }

    suspend fun sync(scope: WorkspaceScope.Account, isCurrent: () -> Boolean): FeatureSyncReport {
        if (!isCurrent()) return FeatureSyncReport(0, 0, true)
        val remoteRows = remote.list(scope.uid)?.filter { it.table in TABLES }?.associateBy { it.id }
            ?: return FeatureSyncReport(0, 0, true)
        if (!isCurrent()) return FeatureSyncReport(0, 0, true)
        val dao = stateDb.recordSyncDao()
        val local = localRows(scope.id)
        val state = dao.all(scope.id).associateBy { it.recordId }
        val toApply = mutableListOf<Pair<RemoteRecord, LocalRow?>>()
        val toUpload = mutableListOf<RemoteRecord>()
        val settle = mutableListOf<RecordSyncState>()
        val now = maxOf(0L, clock())

        for (id in local.keys + remoteRows.keys + state.keys) {
            val l = local[id]; val r = remoteRows[id]; val base = state[id]?.hash
            val table = l?.table ?: r?.table ?: state.getValue(id).tableName
            val localHash = l?.hash ?: DELETED
            val remoteHash = r?.let { if (it.deleted) DELETED else sha256(it.json) }
            fun upload() {
                toUpload += if (l == null) RemoteRecord(id, table, "", true, now) else RemoteRecord(id, table, l.json, false, now)
            }
            when {
                remoteHash == null -> if (l != null) upload() else if (base != null) dao.remove(scope.id, id)
                localHash == remoteHash -> if (base != localHash) settle += RecordSyncState(scope.id, id, table, localHash, now)
                base == localHash -> toApply += r!! to l
                base == null && l == null -> toApply += r!! to null
                base == null -> toApply += r!! to l   // first sync on this device: the cloud copy wins
                else -> upload()                       // both changed since the last sync: this device wins
            }
        }

        var applied = 0
        if (toApply.isNotEmpty()) {
            val byDb = toApply.groupBy { databases.getValue(it.first.table) }
            for ((db, rows) in byDb) {
                if (!isCurrent()) return FeatureSyncReport(0, applied, true)
                db.beginTransaction()
                try {
                    for ((r, l) in rows) {
                        if (r.deleted) { if (l != null) delete(l, scope.id) } else upsert(r.table, scope.id, r.json)
                    }
                    if (!isCurrent()) return FeatureSyncReport(0, applied, true)
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
                for ((r, _) in rows) {
                    dao.put(RecordSyncState(scope.id, r.id, r.table, if (r.deleted) DELETED else sha256(r.json), now))
                }
                applied += rows.size
            }
        }
        settle.forEach { dao.put(it) }
        if (applied > 0) {
            stateDb.invalidationTracker.refreshVersionsAsync()
            onApplied()
        }

        var uploaded = 0
        for (record in toUpload) {
            if (!isCurrent()) return FeatureSyncReport(uploaded, applied, true)
            if (!remote.put(scope.uid, record)) return FeatureSyncReport(uploaded, applied, true)
            dao.put(RecordSyncState(scope.id, record.id, record.table, if (record.deleted) DELETED else sha256(record.json), now))
            uploaded++
        }
        return FeatureSyncReport(uploaded, applied, false)
    }
}
