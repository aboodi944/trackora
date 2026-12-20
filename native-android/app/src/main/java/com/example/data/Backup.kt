package com.example.data

import androidx.sqlite.db.SupportSQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import android.database.Cursor

/**
 * Workspace backup: every 2.0 table row that belongs to one workspace, from each local database,
 * written as one JSON document. Sync internals (the outbox) and other workspaces are never included.
 * Tables are discovered at runtime, so new features are covered without changing this file.
 */
object WorkspaceBackup {
    const val FORMAT = "trackora-2.0-workspace-backup"
    const val VERSION = 1
    private val EXCLUDED = setOf("pending_mutations", "record_sync_state", "room_master_table", "android_metadata", "sqlite_sequence")

    fun tables(db: SupportSQLiteDatabase): List<String> {
        val names = mutableListOf<String>()
        db.query("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name").use { c ->
            while (c.moveToNext()) names += c.getString(0)
        }
        return names.filter { it !in EXCLUDED && !it.startsWith("sqlite_") && hasWorkspaceColumn(db, it) }
    }

    private fun hasWorkspaceColumn(db: SupportSQLiteDatabase, table: String): Boolean =
        db.query("PRAGMA table_info(`$table`)").use { c ->
            val nameIndex = c.getColumnIndexOrThrow("name")
            generateSequence { if (c.moveToNext()) c.getString(nameIndex) else null }.any { it == "workspaceId" }
        }

    private fun value(c: Cursor, i: Int): Any = when (c.getType(i)) {
        Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
        Cursor.FIELD_TYPE_BLOB -> android.util.Base64.encodeToString(c.getBlob(i), android.util.Base64.NO_WRAP)
        else -> c.getString(i)
    }

    /** Dumps the workspace rows of one database as {table: [row, ...]}. */
    fun dump(db: SupportSQLiteDatabase, workspaceId: String): JSONObject {
        val out = JSONObject()
        tables(db).forEach { table ->
            val rows = JSONArray()
            db.query("SELECT * FROM `$table` WHERE workspaceId = ?", arrayOf(workspaceId)).use { c ->
                while (c.moveToNext()) {
                    val row = JSONObject()
                    for (i in 0 until c.columnCount) row.put(c.getColumnName(i), value(c, i))
                    rows.put(row)
                }
            }
            out.put(table, rows)
        }
        return out
    }

    fun document(workspaceId: String, createdAt: Long, appVersion: String, databases: Map<String, JSONObject>): JSONObject =
        JSONObject().apply {
            put("format", FORMAT)
            put("version", VERSION)
            put("workspaceId", workspaceId)
            put("createdAt", createdAt)
            put("appVersion", appVersion)
            put("databases", JSONObject().apply { databases.forEach { (name, tables) -> put(name, tables) } })
        }

    /** Row counts per table, for the summary shown before saving or restoring. */
    fun counts(document: JSONObject): Map<String, Int> {
        val result = sortedMapOf<String, Int>()
        val dbs = document.optJSONObject("databases") ?: return result
        dbs.keys().forEach { db ->
            val tables = dbs.getJSONObject(db)
            tables.keys().forEach { t -> result[t] = (result[t] ?: 0) + tables.getJSONArray(t).length() }
        }
        return result
    }
}
