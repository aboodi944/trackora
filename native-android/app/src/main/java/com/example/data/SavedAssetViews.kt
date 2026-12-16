package com.example.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale

/** Device-only preference for one 2.0 workspace; never an inventory record or legacy import. */
data class SavedAssetView(
    val name: String,
    val query: String,
    val category: AssetCategory?,
    val availability: AssetAvailability?,
    val archived: Boolean
) {
    fun normalized(): SavedAssetView = copy(name = name.trim())
    fun valid(): Boolean = name.isNotBlank() && name.length <= MAX_NAME && query.length <= MAX_QUERY

    companion object {
        const val MAX_NAME = 64
        const val MAX_QUERY = 256
    }
}

enum class ViewSaveResult { SAVED, DUPLICATE, LIMIT, INVALID, STORAGE_ERROR }

/** Separate preference namespace, with a stable private key for each workspace. */
class SavedAssetViewStore(private val preferences: SharedPreferences) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences("trackora2_saved_views", Context.MODE_PRIVATE)
    )

    private fun key(scope: WorkspaceScope): String =
        "workspace_" + MessageDigest.getInstance("SHA-256")
            .digest(scope.id.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }

    fun load(scope: WorkspaceScope): List<SavedAssetView> = synchronized(lock) {
        loadLocked(scope)
    }

    private fun loadLocked(scope: WorkspaceScope): List<SavedAssetView> {
        // Reject malformed or unrecognized entries rather than silently overwrite a saved list.
        val json = JSONArray(preferences.getString(key(scope), "[]") ?: "[]")
        check(json.length() <= MAX_VIEWS)
        val result = (0 until json.length()).map { index ->
            val item = json.getJSONObject(index)
            val category = if (item.isNull("category")) null else
                AssetCategory.entries.single { it.storageKey == item.getString("category") }
            val availability = if (item.isNull("availability")) null else
                AssetAvailability.entries.single { it.storageKey == item.getString("availability") }
            SavedAssetView(
                item.getString("name"), item.getString("query"), category, availability,
                item.getBoolean("archived")
            ).also { check(it.valid() && it == it.normalized()) }
        }
        check(result.distinctBy { it.name.lowercase(Locale.ROOT) }.size == result.size)
        return result
    }

    private fun persistLocked(scope: WorkspaceScope, views: List<SavedAssetView>): Boolean {
        val array = JSONArray()
        views.forEach { view ->
            array.put(JSONObject()
                .put("name", view.name)
                .put("query", view.query)
                .put("category", view.category?.storageKey ?: JSONObject.NULL)
                .put("availability", view.availability?.storageKey ?: JSONObject.NULL)
                .put("archived", view.archived))
        }
        return preferences.edit().putString(key(scope), array.toString()).commit()
    }

    /** Read-modify-write on IO dispatcher, explicit result; do not silently replace duplicates. */
    fun save(scope: WorkspaceScope, requested: SavedAssetView): ViewSaveResult = synchronized(lock) {
        val view = requested.normalized()
        if (!view.valid()) return@synchronized ViewSaveResult.INVALID
        try {
            val views = loadLocked(scope)
            when {
                views.any { it.name.equals(view.name, ignoreCase = true) } -> ViewSaveResult.DUPLICATE
                views.size >= MAX_VIEWS -> ViewSaveResult.LIMIT
                persistLocked(scope, views + view) -> ViewSaveResult.SAVED
                else -> ViewSaveResult.STORAGE_ERROR
            }
        } catch (_: Exception) {
            ViewSaveResult.STORAGE_ERROR
        }
    }

    fun remove(scope: WorkspaceScope, name: String): Boolean = synchronized(lock) {
        try {
            val views = loadLocked(scope)
            val retained = views.filterNot { it.name == name }
            if (retained.size == views.size) false else persistLocked(scope, retained)
        } catch (_: Exception) { false }
    }

    companion object {
        const val MAX_VIEWS = 30
        private val lock = Any()
    }
}
