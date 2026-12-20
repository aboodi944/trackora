package com.example.data

import android.util.JsonReader
import android.util.JsonToken
import java.io.StringReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex

// v43 uses JavaScript numbers. Never truncate a fractional or unsafe version.
internal fun legacySafeInteger(value: Any?): Long? {
    val number = when (value) {
        is Long -> value
        is Int -> value.toLong()
        is Double -> if (value.isFinite() && value % 1.0 == 0.0) value.toLong() else null
        else -> null
    }
    return number?.takeIf { it in 0L..9_007_199_254_740_991L }
}

/** Create once per verified login. Never reuse an instance across sign-out. */
class OutboxSession(val uid: String) {
    // Only a committed server read in this login can establish a clean local baseline.
    @Volatile internal var confirmedAssets: Map<String, AssetEntity> = emptyMap()
}

data class SyncAck(
    val mutationId: String,
    val workspaceId: String,
    val entityId: String,
    val targetVersion: Long,
    val serverConfirmed: Boolean
)

data class FlushSummary(val acknowledged: Int, val retained: Int, val aborted: Boolean)

/**
 * Each send must atomically check the remote base version and deduplicate mutationId.
 * A null receipt means conflict or offline. Never acknowledge a local cache write.
 */
/** Device statuses the 2.0 cloud rules accept; "in_use" is reached only through custody. */
internal val CLOUD_STATUSES = setOf("available", "maintenance", "reserved", "retired", "missing")

class AccountOutbox(
    private val dao: AssetDao,
    private val currentSession: () -> OutboxSession?,
    private val send: suspend (OutboxSession, SyncMutationEntity) -> SyncAck?
) {
    private companion object {
        val lock = Mutex()
        val id = Regex("[A-Za-z0-9_-]{1,128}")
    }

    suspend fun flush(session: OutboxSession): FlushSummary {
        if (session !== currentSession() || session.uid == "local" ||
            !id.matches(session.uid) || !lock.tryLock()) return FlushSummary(0, 0, true)
        try {
            val workspace = WorkspaceScope.Account(session.uid).id
            val rows = dao.pendingByVersion(workspace)
            var done = 0
            for (chain in rows.groupBy { it.entityId }.values) {
                // Validate the entire chain before uploading its first edit.
                if (!chain.all { valid(it, workspace, session.uid) } ||
                    chain.zipWithNext().any { (a, b) -> a.targetVersion != b.baseVersion }) continue

                for (row in chain) {
                    currentCoroutineContext().ensureActive()
                    if (session !== currentSession()) return FlushSummary(done, rows.size - done, true)
                    val receipt = try {
                        send(session, row)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: java.io.IOException) {
                        return FlushSummary(done, rows.size - done, true)
                    }
                    currentCoroutineContext().ensureActive()
                    if (session !== currentSession()) return FlushSummary(done, rows.size - done, true)
                    if (receipt == null || !receipt.serverConfirmed ||
                        receipt.mutationId != row.mutationId || receipt.workspaceId != workspace ||
                        receipt.entityId != row.entityId || receipt.targetVersion != row.targetVersion) break
                    val deleted = dao.deleteConfirmed(row.mutationId, workspace, row.entityId,
                        row.operation, row.baseVersion, row.targetVersion, row.payloadJson, row.createdAt)
                    if (deleted != 1) break
                    done++
                }
            }
            return FlushSummary(done, rows.size - done, false)
        } finally {
            lock.unlock()
        }
    }

    // For a verified server snapshot only. Refuse ambiguous tags and foreign rows.
    internal fun legacyCreateFields(session: OutboxSession, row: SyncMutationEntity,
        remote: Map<String, Any?>?, occupied: Map<String, String>): Map<String, Any>? {
        val uid = session.uid
        if (session !== currentSession() || uid == "local" || !id.matches(uid) ||
            row.operation != SyncMutationEntity.OP_CREATE || row.baseVersion != 0L ||
            row.targetVersion != 1L || legacySafeInteger(row.createdAt) == null ||
            !valid(row, WorkspaceScope.Account(uid).id, uid)) return null
        val data = org.json.JSONObject(row.payloadJson)
        val tag = data.getString("assetTag")
        val existingId = occupied[AssetValidator.normalizeTag(tag)]
        if (existingId != null && existingId != row.entityId) return null
        val createStatus = data.getString("availability").lowercase()
        if (tag != AssetValidator.trimTag(tag) || data.getLong("createdAt") != row.createdAt ||
            createStatus !in CLOUD_STATUSES) return null
        // Mirror v43's new asset defaults. Never fabricate a custody transfer.
        val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.format(java.util.Date(row.createdAt))
        fun optional(key: String) = if (data.isNull(key)) "" else data.getString(key)
        val fields = mapOf<String, Any>(
            "id" to row.entityId, "ownerUid" to uid, "tag" to tag,
            "manufacturer" to data.getString("manufacturer"), "model" to data.getString("model"),
            "serialNumber" to optional("serialNumber"), "location" to optional("location"),
            "category" to data.getString("category").lowercase(), "status" to createStatus,
            "purchaseDate" to date, "purchaseCost" to 0L, "residualValue" to 0L,
            "lifespanMonths" to 36L, "warrantyExpires" to "",
            "maintenanceHistory" to emptyList<Any>(), "custodyHistory" to emptyList<Any>(),
            "version" to 1L, "updatedAt" to row.createdAt,
            "updatedByDevice" to row.mutationId, "deleted" to false
        )
        if (currentSession() !== session) return null
        if (remote == null) return if (row.entityId in occupied.values) null else fields
        // Only acknowledge a retry of our exact committed creation. Never replace an existing ID.
        if (remote.keys != fields.keys + setOf("serverCreatedAt", "serverUpdatedAt") ||
            remote["serverCreatedAt"] == null || remote["serverUpdatedAt"] == null) return null
        for ((key, expected) in fields) {
            val actual = if (expected is Long) legacySafeInteger(remote[key]) else remote[key]
            if (actual != expected) return null
        }
        return emptyMap()
    }

    // Check both ends of a rename against the verified owner snapshot.
    internal fun checkedEdit(session: OutboxSession, row: SyncMutationEntity,
        remote: Map<String, Any?>, occupied: Map<String, String>): Map<String, Any>? {
        val oldTag = remote["tag"] as? String ?: return null
        if (oldTag.isBlank() || occupied[AssetValidator.normalizeTag(oldTag)] != row.entityId) return null
        val fields = legacyTransactionFields(session, row, remote) ?: return null
        val tag = if (fields.isEmpty()) oldTag else fields["tag"] as? String ?: return null
        if (tag != AssetValidator.trimTag(tag)) return null
        val other = occupied[AssetValidator.normalizeTag(tag)]
        return fields.takeIf { other == null || other == row.entityId }
    }

    // Called only after the transaction commits, never from the retried callback.
    internal fun rememberCommit(row: SyncMutationEntity, occupied: MutableMap<String, String>) {
        val key = org.json.JSONObject(row.payloadJson).getString("normalizedTag")
        occupied.entries.removeAll { it.value == row.entityId && it.key != key }
        occupied[key] = row.entityId
    }

    // Null means conflict, empty means an exact replay, otherwise apply this partial update.
    internal fun legacyTransactionFields(session: OutboxSession, row: SyncMutationEntity,
        remote: Map<String, Any?>): Map<String, Any>? {
        val version = legacySafeInteger(remote["version"]) ?: return null
        val updated = legacySafeInteger(remote["updatedAt"]) ?: return null
        val replay = remote["updatedByDevice"] == row.mutationId
        if (version != (if (replay) row.targetVersion else row.baseVersion)) return null
        val base = remote + mapOf("version" to row.baseVersion, "updatedAt" to updated)
        val fields = legacyUpdateFields(session, row, base) ?: return null
        if (!replay) return fields
        if (updated != row.createdAt || fields.any { (key, value) ->
                key != "version" && key != "updatedAt" && remote[key] != value
            }) return null
        return emptyMap()
    }

    // Only for a transaction that read the existing build 43 document. Never use as a replacement.
    // The adapter must add device/server metadata and atomically deduplicate the mutation.
    internal fun legacyUpdateFields(session: OutboxSession, row: SyncMutationEntity,
        remote: Map<String, Any?>): Map<String, Any>? {
        val uid = session.uid
        if (session !== currentSession() || uid == "local" || !id.matches(uid) ||
            row.operation !in setOf(SyncMutationEntity.OP_UPDATE, SyncMutationEntity.OP_ARCHIVE, SyncMutationEntity.OP_RESTORE) ||
            !valid(row, WorkspaceScope.Account(uid).id, uid) ||
            remote["id"] != row.entityId || remote["ownerUid"] != uid ||
            remote["deleted"] != false || "deletedAt" in remote ||
            remote["version"] != row.baseVersion || row.targetVersion > 9_007_199_254_740_991L ||
            remote["custodyHistory"] !is List<*> || remote["maintenanceHistory"] !is List<*>) return null
        // Archive state: edits only on active records, archive only from active, restore only from archived.
        val remoteArchived = when (val a = remote["archived"]) { null -> false; is Boolean -> a; else -> return null }
        val archiveMove = when (row.operation) {
            SyncMutationEntity.OP_ARCHIVE -> if (remoteArchived) return null else true
            SyncMutationEntity.OP_RESTORE -> if (!remoteArchived) return null else true
            else -> if (remoteArchived) return null else false
        }
        val prior = remote["updatedAt"] as? Long ?: return null
        if (prior < 0 || row.createdAt !in prior..9_007_199_254_740_991L) return null
        val data = org.json.JSONObject(row.payloadJson)
        val availability = data.getString("availability")
        val status = if (availability == "ASSIGNED") "in_use" else availability.lowercase()
        // Custody transitions need a separate signed handover; other status moves sync directly.
        val remoteStatus = remote["status"] as? String ?: return null
        val statusMove = remoteStatus != status
        if ((statusMove && (remoteStatus !in CLOUD_STATUSES || status !in CLOUD_STATUSES)) ||
            session !== currentSession()) return null
        fun optional(key: String) = if (data.isNull(key)) "" else data.getString(key)
        return mapOf(
            "tag" to data.getString("assetTag"), "serialNumber" to optional("serialNumber"),
            "manufacturer" to data.getString("manufacturer"), "model" to data.getString("model"),
            "location" to optional("location"), "category" to data.getString("category").lowercase(),
            "version" to row.targetVersion, "updatedAt" to row.createdAt
        ) + (if (statusMove) mapOf("status" to status) else emptyMap()) +
            (if (!archiveMove) emptyMap()
            else if (row.operation == SyncMutationEntity.OP_ARCHIVE) mapOf("archived" to true, "archivedAt" to row.createdAt)
            else mapOf("archived" to false, "archivedAt" to 0L))
    }

    private fun valid(row: SyncMutationEntity, workspace: String, uid: String): Boolean {
        if (row.workspaceId != workspace || row.status != SyncMutationEntity.STATUS_PENDING ||
            row.entityType != "ASSET" || !id.matches(row.entityId) || !id.matches(row.mutationId) ||
            row.baseVersion !in 0L until Long.MAX_VALUE || row.targetVersion != row.baseVersion + 1L ||
            (row.baseVersion == 0L) != (row.operation == SyncMutationEntity.OP_CREATE)) return false
        val archived = when (row.operation) {
            SyncMutationEntity.OP_ARCHIVE -> true
            SyncMutationEntity.OP_CREATE, SyncMutationEntity.OP_UPDATE, SyncMutationEntity.OP_RESTORE -> false
            else -> return false
        }
        return try {
            JsonReader(StringReader(row.payloadJson)).use { json ->
                val seen = hashSetOf<String>()
                var parsedId: String? = null
                var parsedWorkspaceId: String? = null
                var parsedVersion: Long? = null
                var parsedIsArchived: Boolean? = null
                var parsedArchivedAt: Long? = null
                var parsedCreatedAt: Long? = null
                var parsedUpdatedAt: Long? = null
                var parsedAssetTag: String? = null
                var parsedNormalizedTag: String? = null
                var parsedManufacturer: String? = null
                var parsedModel: String? = null
                var parsedSerialNumber: String? = null
                var parsedLocation: String? = null
                var parsedCategory: String? = null
                var parsedAvailability: String? = null

                json.beginObject()
                while (json.hasNext()) {
                    val field = json.nextName()
                    if (!seen.add(field)) return false
                    when (field) {
                        "id" -> parsedId = json.string()
                        "workspaceId" -> parsedWorkspaceId = json.string()
                        "assetTag" -> parsedAssetTag = json.string()
                        "normalizedTag" -> parsedNormalizedTag = json.string()
                        "manufacturer" -> parsedManufacturer = json.string()
                        "model" -> parsedModel = json.string()
                        "serialNumber" -> {
                            parsedSerialNumber = if (json.peek() == JsonToken.NULL) {
                                json.nextNull()
                                ""
                            } else {
                                json.string()
                            }
                        }
                        "location" -> {
                            parsedLocation = if (json.peek() == JsonToken.NULL) {
                                json.nextNull()
                                ""
                            } else {
                                json.string()
                            }
                        }
                        "category" -> parsedCategory = json.string()
                        "availability" -> parsedAvailability = json.string()
                        "isArchived" -> {
                            if (json.peek() != JsonToken.BOOLEAN) return false
                            parsedIsArchived = json.nextBoolean()
                        }
                        "archivedAt" -> {
                            parsedArchivedAt = if (json.peek() == JsonToken.NULL) {
                                json.nextNull()
                                null
                            } else if (json.peek() == JsonToken.NUMBER) {
                                json.nextString().toLongOrNull() ?: return false
                            } else {
                                return false
                            }
                        }
                        "version" -> {
                            if (json.peek() != JsonToken.NUMBER) return false
                            parsedVersion = json.nextString().toLongOrNull()
                        }
                        "createdAt" -> {
                            if (json.peek() != JsonToken.NUMBER) return false
                            parsedCreatedAt = json.nextString().toLongOrNull()
                        }
                        "updatedAt" -> {
                            if (json.peek() != JsonToken.NUMBER) return false
                            parsedUpdatedAt = json.nextString().toLongOrNull()
                        }
                        "ownerUid" -> {
                            val oUid = if (json.peek() == JsonToken.NULL) {
                                json.nextNull()
                                null
                            } else {
                                json.string()
                            }
                            if (oUid != null && oUid != uid) return false
                        }
                        else -> return false
                    }
                }
                json.endObject()
                if (json.peek() != JsonToken.END_DOCUMENT) return false

                val requiredFields = setOf(
                    "id", "workspaceId", "assetTag", "normalizedTag", "manufacturer", "model",
                    "serialNumber", "location", "category", "availability", "isArchived",
                    "archivedAt", "version", "createdAt", "updatedAt"
                )
                if (!seen.containsAll(requiredFields)) return false

                if (parsedId != row.entityId || !id.matches(parsedId)) return false
                if (parsedWorkspaceId != workspace) return false
                if (parsedVersion != row.targetVersion || parsedVersion !in 1L until Long.MAX_VALUE) return false
                if (parsedIsArchived != archived) return false

                val createdAt = parsedCreatedAt ?: return false
                val updatedAt = parsedUpdatedAt ?: return false
                if (createdAt < 0 || updatedAt < 0 || updatedAt < createdAt) return false
                if (updatedAt != row.createdAt) return false

                if (archived) {
                    if (parsedArchivedAt == null || parsedArchivedAt < createdAt || parsedArchivedAt > updatedAt) return false
                } else {
                    if (parsedArchivedAt != null) return false
                }

                val tag = parsedAssetTag ?: return false
                if (tag.isBlank() || tag.length > 80) return false
                if (parsedNormalizedTag != AssetValidator.normalizeTag(tag)) return false

                val mfr = parsedManufacturer ?: return false
                if (mfr.isBlank() || mfr.length > 120) return false

                val mdl = parsedModel ?: return false
                if (mdl.isBlank() || mdl.length > 160) return false

                val serial = parsedSerialNumber ?: return false
                if (serial.length > 128) return false

                val loc = parsedLocation ?: return false
                if (loc.length > 200) return false

                val cat = parsedCategory ?: return false
                if (AssetCategory.entries.none { it.storageKey == cat }) return false

                val avail = parsedAvailability ?: return false
                if (AssetAvailability.entries.none { it.storageKey == avail }) return false

                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun JsonReader.string(): String {
        check(peek() == JsonToken.STRING)
        return nextString()
    }
}
