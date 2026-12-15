package com.example.data

import android.util.JsonReader
import android.util.JsonToken
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.StringReader

/** Issue after signed-out state is verified. Invalidate by returning null on every login. */
class LocalUpgradeGeneration

sealed interface UpgradeResult {
    data class Success(val inserted: Int, val unchanged: Int) : UpgradeResult
    data object ReviewRequired : UpgradeResult
    enum class Failed : UpgradeResult { INVALID, CONFLICT, SESSION, STORAGE }
}

class LocalUpgrade(
    private val database: AppDatabase,
    private val currentGeneration: () -> LocalUpgradeGeneration?,
    private val reader: (String) -> String?
) {
    private companion object {
        private val ID_REGEX = Regex("^[A-Za-z0-9_-]{1,128}$")
    }

    private class Abort(val failure: UpgradeResult) : RuntimeException()

    private fun safeInteger(value: Any?) = (value as? Long)?.takeIf { it in 0L..9_007_199_254_740_991L }

    suspend fun upgrade(
        generation: LocalUpgradeGeneration,
        sourceStillMatches: suspend () -> Boolean = { true }
    ): UpgradeResult {
        currentCoroutineContext().ensureActive()
        if (generation !== currentGeneration()) {
            return UpgradeResult.Failed.SESSION
        }

        // Compare exact keys and values, including route generations, before committing.
        val original = linkedMapOf<String, String?>()
        val preflight = try {
            LegacyPartitionInspector({ key ->
                val value = reader(key)
                if (key in original && original[key] != value) throw Abort(UpgradeResult.Failed.CONFLICT)
                original[key] = value
                value
            }, null).inspect()
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            return UpgradeResult.Failed.CONFLICT
        }

        currentCoroutineContext().ensureActive()
        if (generation !== currentGeneration()) {
            return UpgradeResult.Failed.SESSION
        }

        // The inspector guarantees arrays of records, so any object requires review.
        if (preflight.legacyReviewNeeded || preflight.ownerRecovery ||
            pendingRoute(original["trackora_guest_route_v1"]) ||
            preflight.licensesJson.contains('{') || preflight.outboxJson.contains('{')) {
            return UpgradeResult.ReviewRequired
        }

        val parsedAssets = mutableListOf<AssetEntity>()
        val deletedIds = mutableListOf<String>()
        val seenIds = mutableSetOf<String>()
        val seenNormTags = mutableSetOf<String>()
        val workspaceId = WorkspaceScope.DEFAULT.id

        try {
            parseAssetsJson(preflight.assetsJson) { docId, fields ->
                currentCoroutineContext().ensureActive()
                if (generation !== currentGeneration()) throw Abort(UpgradeResult.Failed.SESSION)

                val invalid = UpgradeResult.Failed.INVALID
                if (!ID_REGEX.matches(docId) || fields["id"] != docId || !seenIds.add(docId)) {
                    throw Abort(invalid)
                }
                val version = safeInteger(fields["version"])?.takeIf { it >= 1L } ?: throw Abort(invalid)
                val updatedAt = safeInteger(fields["updatedAt"]) ?: throw Abort(invalid)
                val deleted = fields["deleted"] as? Boolean ?: throw Abort(invalid)
                if (deleted) {
                    if ("deletedAt" in fields && safeInteger(fields["deletedAt"]) == null) throw Abort(invalid)
                    deletedIds.add(docId)
                    return@parseAssetsJson
                }
                if ("deletedAt" in fields) throw Abort(invalid)

                val tag = (fields["tag"] as? String)?.trim()?.takeIf { it.isNotEmpty() && it.length <= 80 } ?: throw Abort(invalid)
                val normTag = AssetValidator.normalizeTag(tag)
                if (!seenNormTags.add(normTag)) throw Abort(invalid)

                val manufacturer = (fields["manufacturer"] as? String)?.takeIf { it.isNotBlank() && it.length <= 120 } ?: throw Abort(invalid)
                val model = (fields["model"] as? String)?.takeIf { it.isNotBlank() && it.length <= 160 } ?: throw Abort(invalid)
                val serialNumber = (fields["serialNumber"] as? String)?.takeIf { it.length <= 128 } ?: throw Abort(invalid)
                val location = (fields["location"] as? String)?.takeIf { it.length <= 200 } ?: throw Abort(invalid)

                val rawCategory = (fields["category"] as? String)
                val category = when (rawCategory) {
                    "laptop" -> AssetCategory.LAPTOP.storageKey
                    "desktop" -> AssetCategory.DESKTOP.storageKey
                    "server" -> AssetCategory.SERVER.storageKey
                    "network" -> AssetCategory.NETWORK.storageKey
                    "monitor" -> AssetCategory.MONITOR.storageKey
                    "mobile" -> AssetCategory.MOBILE.storageKey
                    "peripheral" -> AssetCategory.PERIPHERAL.storageKey
                    "other" -> AssetCategory.OTHER.storageKey
                    else -> throw Abort(invalid)
                }

                val rawStatus = (fields["status"] as? String)
                val availability = when (rawStatus) {
                    "in_use" -> AssetAvailability.ASSIGNED.storageKey
                    "available" -> AssetAvailability.AVAILABLE.storageKey
                    "maintenance" -> AssetAvailability.MAINTENANCE.storageKey
                    "reserved" -> AssetAvailability.RESERVED.storageKey
                    "retired" -> AssetAvailability.RETIRED.storageKey
                    "missing" -> AssetAvailability.MISSING.storageKey
                    else -> throw Abort(invalid)
                }

                parsedAssets.add(
                    AssetEntity(
                        id = docId,
                        workspaceId = workspaceId,
                        assetTag = tag.trim(),
                        normalizedTag = normTag,
                        manufacturer = manufacturer.trim(),
                        model = model.trim(),
                        serialNumber = serialNumber.trim(),
                        location = location.trim(),
                        category = category,
                        availability = availability,
                        isArchived = false,
                        archivedAt = null,
                        version = version,
                        createdAt = updatedAt,
                        updatedAt = updatedAt
                    )
                )
            }
        } catch (c: CancellationException) {
            throw c
        } catch (abort: Abort) {
            return abort.failure
        } catch (_: Exception) {
            return UpgradeResult.Failed.INVALID
        }

        currentCoroutineContext().ensureActive()
        if (generation !== currentGeneration()) {
            return UpgradeResult.Failed.SESSION
        }

        return try {
            database.withTransaction {
                currentCoroutineContext().ensureActive()
                if (generation !== currentGeneration()) throw Abort(UpgradeResult.Failed.SESSION)

                val dao = database.assetDao()
                // A previous import or independent local edit may still exist. Never silently
                // accept or apply a legacy deletion against an existing inventory record.
                for (id in deletedIds) {
                    currentCoroutineContext().ensureActive()
                    if (generation !== currentGeneration()) throw Abort(UpgradeResult.Failed.SESSION)
                    if (dao.getAssetById(workspaceId, id) != null) throw Abort(UpgradeResult.Failed.CONFLICT)
                }
                var inserted = 0
                for (asset in parsedAssets) {
                    currentCoroutineContext().ensureActive()
                    if (generation !== currentGeneration()) throw Abort(UpgradeResult.Failed.SESSION)

                    val existing = dao.getAssetById(workspaceId, asset.id)
                    if (existing == asset) continue
                    if (existing != null || dao.getAssetByNormalizedTag(workspaceId, asset.normalizedTag) != null) {
                        throw Abort(UpgradeResult.Failed.CONFLICT)
                    }
                    dao.insertAsset(asset)
                    inserted++
                }
                currentCoroutineContext().ensureActive()
                if (generation !== currentGeneration()) throw Abort(UpgradeResult.Failed.SESSION)

                // Repeat the inspector's double-read on the original key set after the last insert.
                repeat(2) {
                    for ((key, value) in original) {
                        currentCoroutineContext().ensureActive()
                        if (reader(key) != value) throw Abort(UpgradeResult.Failed.CONFLICT)
                    }
                }
                currentCoroutineContext().ensureActive()
                if (generation !== currentGeneration()) throw Abort(UpgradeResult.Failed.SESSION)
                // Re-read the live WebView, not just the captured input, before committing.
                val stable = sourceStillMatches()
                currentCoroutineContext().ensureActive()
                if (generation !== currentGeneration()) throw Abort(UpgradeResult.Failed.SESSION)
                if (!stable) throw Abort(UpgradeResult.Failed.CONFLICT)
                UpgradeResult.Success(inserted, parsedAssets.size - inserted)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (abort: Abort) {
            abort.failure
        } catch (_: android.database.sqlite.SQLiteConstraintException) {
            UpgradeResult.Failed.CONFLICT
        } catch (_: Exception) {
            UpgradeResult.Failed.STORAGE
        }
    }

    private fun pendingRoute(raw: String?): Boolean {
        if (raw == null) return false
        // The inspector already validated the shape. Do not claim pending transfers.
        JsonReader(StringReader(raw)).use { json ->
            json.beginObject()
            while (json.hasNext()) {
                if (json.nextName() == "pending") {
                    json.beginArray()
                    return json.hasNext()
                }
                json.skipValue()
            }
        }
        return true
    }

    private suspend fun parseAssetsJson(jsonStr: String, onDoc: suspend (String, Map<String, Any?>) -> Unit) {
        JsonReader(StringReader(jsonStr)).use { json ->
            json.isLenient = false
            json.beginArray()
            while (json.hasNext()) {
                var docId = ""
                val fields = mutableMapOf<String, Any?>()
                json.beginObject()
                while (json.hasNext()) {
                    val name = json.nextName()
                    when (name) {
                        "id" -> {
                            docId = json.string()
                            fields[name] = docId
                        }
                        "tag", "manufacturer", "model", "serialNumber", "location",
                        "category", "status" -> fields[name] = json.string()
                        "deleted" -> {
                            check(json.peek() == JsonToken.BOOLEAN)
                            fields[name] = json.nextBoolean()
                        }
                        "version", "updatedAt", "deletedAt" -> {
                            check(json.peek() == JsonToken.NUMBER)
                            fields[name] = json.nextString().toLong()
                        }
                        "ownerUid" -> json.nextNull()
                        else -> json.skipValue() // Keep unmapped history in the untouched original.

                    }
                }
                json.endObject()
                onDoc(docId, fields)
            }
            json.endArray()
            check(json.peek() == JsonToken.END_DOCUMENT)
        }
    }

    private fun JsonReader.string(): String {
        check(peek() == JsonToken.STRING)
        return nextString()
    }
}
