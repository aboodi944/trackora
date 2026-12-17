package com.example.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

@Entity(
    tableName = "locations",
    primaryKeys = ["workspaceId", "id"],
    indices = [
        Index(name = "index_locations_workspaceId_normalizedName", value = ["workspaceId", "normalizedName"], unique = true),
        Index(name = "index_locations_workspaceId_normalizedCode", value = ["workspaceId", "normalizedCode"]),
        Index(name = "index_locations_workspaceId_archived_name", value = ["workspaceId", "archived", "name"])
    ]
)
data class LocationEntity(
    val workspaceId: String,
    val id: String,
    val name: String,
    val normalizedName: String,
    val code: String,
    val normalizedCode: String,
    val notes: String,
    val archived: Boolean,
    val revision: Long,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "asset_transfer_events",
    primaryKeys = ["workspaceId", "id"],
    indices = [
        Index(name = "index_asset_transfer_events_workspaceId_assetId_createdAt", value = ["workspaceId", "assetId", "createdAt"]),
        Index(name = "index_asset_transfer_events_workspaceId_toLocationId_createdAt", value = ["workspaceId", "toLocationId", "createdAt"])
    ]
)
data class AssetTransferEvent(
    val workspaceId: String,
    val id: String,
    val assetId: String,
    val assetTag: String,
    val serialNumber: String,
    val fromLocationName: String,
    val toLocationId: String,
    val toLocationName: String,
    val toLocationCode: String,
    val performedBy: String,
    val notes: String,
    val baseAssetVersion: Long,
    val targetAssetVersion: Long,
    val createdAt: Long
)

/**
 * A reproducible, non-secret reference to an exact immutable local transfer row.
 * This is not a signature or a verification of a cloud record.
 */
fun AssetTransferEvent.recordCode(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    listOf(
        "trackora-transfer-v1", workspaceId, id, assetId, assetTag, serialNumber,
        fromLocationName, toLocationId, toLocationName, toLocationCode, performedBy,
        notes, baseAssetVersion.toString(), targetAssetVersion.toString(), createdAt.toString()
    ).forEach { field ->
        val bytes = field.toByteArray(Charsets.UTF_8)
        digest.update(ByteBuffer.allocate(4).putInt(bytes.size).array())
        digest.update(bytes)
    }
    return "T2T-" + digest.digest().take(12).joinToString("") { "%02X".format(it) }
}

data class LocationDraft(val name: String, val code: String = "", val notes: String = "") {
    fun cleaned() = copy(name = name.trim(), code = code.trim(), notes = notes.trim())
    fun valid(): Boolean {
        val value = cleaned()
        return value.name.isNotBlank() && value.name.length <= 120 &&
            value.code.length <= 40 && value.notes.length <= 500 &&
            value.name.none(Char::isISOControl) && value.code.none(Char::isISOControl) &&
            value.notes.none(Char::isISOControl)
    }
}

sealed interface LocationResult {
    data class Saved(val location: LocationEntity) : LocationResult
    data object Invalid : LocationResult
    data object DuplicateName : LocationResult
    data object DuplicateCode : LocationResult
    data object NotFound : LocationResult
    data object Stale : LocationResult
    data object InUse : LocationResult
    data object WorkspaceChanged : LocationResult
}

sealed interface TransferResult {
    data class Saved(val event: AssetTransferEvent, val asset: AssetEntity) : TransferResult
    data object Invalid : TransferResult
    data object AssetUnavailable : TransferResult
    data object DestinationUnavailable : TransferResult
    data object CustodyLocked : TransferResult
    data object Stale : TransferResult
    data object AlreadyThere : TransferResult
    data object WorkspaceChanged : TransferResult
}

@Dao
interface LocationTransferDao {
    @Query("SELECT * FROM locations WHERE workspaceId = :workspace ORDER BY archived, name, id")
    fun observeLocations(workspace: String): Flow<List<LocationEntity>>

    @Query("SELECT * FROM locations WHERE workspaceId = :workspace AND id = :id LIMIT 1")
    suspend fun location(workspace: String, id: String): LocationEntity?

    @Query("SELECT * FROM locations WHERE workspaceId = :workspace AND normalizedName = :name LIMIT 1")
    suspend fun locationByName(workspace: String, name: String): LocationEntity?

    @Query("SELECT * FROM locations WHERE workspaceId = :workspace AND normalizedCode = :code AND :code != '' LIMIT 1")
    suspend fun locationByCode(workspace: String, code: String): LocationEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLocation(location: LocationEntity)

    @Query("""UPDATE locations SET name = :name, normalizedName = :normalizedName,
        code = :code, normalizedCode = :normalizedCode, notes = :notes,
        revision = revision + 1, updatedAt = :updatedAt
        WHERE workspaceId = :workspace AND id = :id AND revision = :expectedRevision AND archived = 0""")
    suspend fun updateLocation(
        workspace: String, id: String, expectedRevision: Long, name: String,
        normalizedName: String, code: String, normalizedCode: String, notes: String,
        updatedAt: Long
    ): Int

    @Query("""UPDATE locations SET archived = :archived, revision = revision + 1, updatedAt = :updatedAt
        WHERE workspaceId = :workspace AND id = :id AND revision = :expectedRevision AND archived != :archived""")
    suspend fun setArchived(
        workspace: String, id: String, expectedRevision: Long, archived: Boolean, updatedAt: Long
    ): Int

    @Query("SELECT COUNT(*) FROM assets WHERE workspaceId = :workspace AND isArchived = 0 AND location = :locationName")
    suspend fun activeAssetsAt(workspace: String, locationName: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTransfer(event: AssetTransferEvent)

    @Query("SELECT * FROM asset_transfer_events WHERE workspaceId = :workspace ORDER BY createdAt DESC, id DESC")
    fun observeTransfers(workspace: String): Flow<List<AssetTransferEvent>>

    @Query("SELECT * FROM asset_transfer_events WHERE workspaceId = :workspace AND assetId = :asset ORDER BY createdAt DESC, id DESC")
    suspend fun transfersForAsset(workspace: String, asset: String): List<AssetTransferEvent>
}

/**
 * Locations and transfer history are 2.0-only local records in this increment. A transfer updates
 * the existing asset and its normal ASSET outbox mutation in the same Room transaction. Location
 * rows and immutable transfer events are not represented as cloud-synced until a verified backend
 * protocol and restrictive rules exist.
 */
class LocationTransferRepository(
    private val db: AppDatabase,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val id: () -> String = { UUID.randomUUID().toString() }
) {
    private val dao get() = db.locationTransferDao()
    private class Abort(val result: Any) : RuntimeException()

    fun locations(scope: WorkspaceScope): Flow<List<LocationEntity>> = dao.observeLocations(scope.id)
    fun transfers(scope: WorkspaceScope): Flow<List<AssetTransferEvent>> = dao.observeTransfers(scope.id)

    suspend fun saveLocation(
        scope: WorkspaceScope,
        existingId: String?,
        expectedRevision: Long?,
        draft: LocationDraft,
        isCurrent: () -> Boolean
    ): LocationResult = LocationTransferWriteLock.lock {
        if (!isCurrent()) return@lock LocationResult.WorkspaceChanged
        val clean = draft.cleaned()
        if (!clean.valid()) return@lock LocationResult.Invalid
        val normalizedName = normalize(clean.name)
        val normalizedCode = normalize(clean.code)
        try {
            db.withTransaction {
                if (!isCurrent()) return@withTransaction LocationResult.WorkspaceChanged
                val duplicateName = dao.locationByName(scope.id, normalizedName)
                if (duplicateName != null && duplicateName.id != existingId) return@withTransaction LocationResult.DuplicateName
                val duplicateCode = dao.locationByCode(scope.id, normalizedCode)
                if (duplicateCode != null && duplicateCode.id != existingId) return@withTransaction LocationResult.DuplicateCode
                val now = maxOf(0L, clock())
                val saved = if (existingId == null) {
                    val row = LocationEntity(
                        workspaceId = scope.id, id = id(), name = clean.name,
                        normalizedName = normalizedName, code = clean.code,
                        normalizedCode = normalizedCode, notes = clean.notes,
                        archived = false, revision = 1, createdAt = now, updatedAt = now
                    )
                    dao.insertLocation(row)
                    row
                } else {
                    val current = dao.location(scope.id, existingId) ?: return@withTransaction LocationResult.NotFound
                    if (expectedRevision == null || current.revision != expectedRevision || current.archived)
                        return@withTransaction LocationResult.Stale
                    if (current.name != clean.name && dao.activeAssetsAt(scope.id, current.name) > 0)
                        return@withTransaction LocationResult.InUse
                    val updatedAt = maxOf(now, current.createdAt, current.updatedAt)
                    if (dao.updateLocation(scope.id, existingId, expectedRevision, clean.name,
                            normalizedName, clean.code, normalizedCode, clean.notes, updatedAt) != 1)
                        return@withTransaction LocationResult.Stale
                    current.copy(name = clean.name, normalizedName = normalizedName, code = clean.code,
                        normalizedCode = normalizedCode, notes = clean.notes,
                        revision = current.revision + 1, updatedAt = updatedAt)
                }
                if (!isCurrent()) throw Abort(LocationResult.WorkspaceChanged)
                LocationResult.Saved(saved)
            }
        } catch (abort: Abort) {
            abort.result as LocationResult
        }
    }

    suspend fun setArchived(
        scope: WorkspaceScope,
        locationId: String,
        expectedRevision: Long,
        archived: Boolean,
        isCurrent: () -> Boolean
    ): LocationResult = LocationTransferWriteLock.lock {
        if (!isCurrent()) return@lock LocationResult.WorkspaceChanged
        try {
            db.withTransaction {
                if (!isCurrent()) return@withTransaction LocationResult.WorkspaceChanged
                val current = dao.location(scope.id, locationId) ?: return@withTransaction LocationResult.NotFound
                if (current.revision != expectedRevision || current.archived == archived)
                    return@withTransaction LocationResult.Stale
                if (archived && dao.activeAssetsAt(scope.id, current.name) > 0)
                    return@withTransaction LocationResult.InUse
                val now = maxOf(0L, clock(), current.createdAt, current.updatedAt)
                if (dao.setArchived(scope.id, locationId, expectedRevision, archived, now) != 1)
                    return@withTransaction LocationResult.Stale
                val saved = current.copy(archived = archived, revision = current.revision + 1, updatedAt = now)
                if (!isCurrent()) throw Abort(LocationResult.WorkspaceChanged)
                LocationResult.Saved(saved)
            }
        } catch (abort: Abort) {
            abort.result as LocationResult
        }
    }

    suspend fun transfer(
        scope: WorkspaceScope,
        assetId: String,
        expectedAssetVersion: Long,
        destinationId: String,
        expectedLocationRevision: Long,
        performedBy: String,
        notes: String,
        isCurrent: () -> Boolean
    ): TransferResult = LocationTransferWriteLock.lock {
        if (!isCurrent()) return@lock TransferResult.WorkspaceChanged
        val actor = performedBy.trim()
        val cleanNotes = notes.trim()
        if (actor.isBlank() || actor.length > 120 || cleanNotes.length > 1000 ||
            actor.any(Char::isISOControl) || cleanNotes.any(Char::isISOControl))
            return@lock TransferResult.Invalid
        try {
            db.withTransaction {
                if (!isCurrent()) return@withTransaction TransferResult.WorkspaceChanged
                val destination = dao.location(scope.id, destinationId)
                    ?: return@withTransaction TransferResult.DestinationUnavailable
                if (destination.archived) return@withTransaction TransferResult.DestinationUnavailable
                if (destination.revision != expectedLocationRevision) return@withTransaction TransferResult.Stale
                val row = db.assetDao().deviceRow(scope.id, assetId)
                    ?: return@withTransaction TransferResult.AssetUnavailable
                val raw = row.raw
                val visible = row.visible()
                if (db.assetDao().localCustody(scope.id, assetId) != null)
                    return@withTransaction TransferResult.CustodyLocked
                if (raw.isArchived || visible.isArchived ||
                    visible.availability != AssetAvailability.AVAILABLE.storageKey)
                    return@withTransaction TransferResult.AssetUnavailable
                if (raw.version != expectedAssetVersion || visible.version != expectedAssetVersion)
                    return@withTransaction TransferResult.Stale
                if (raw.location.trim() == destination.name) return@withTransaction TransferResult.AlreadyThere
                val now = maxOf(0L, clock(), raw.createdAt, raw.updatedAt)
                val candidate = raw.copy(location = destination.name, version = raw.version + 1, updatedAt = now)
                val event = AssetTransferEvent(
                    workspaceId = scope.id, id = id(), assetId = raw.id, assetTag = raw.assetTag,
                    serialNumber = raw.serialNumber, fromLocationName = raw.location,
                    toLocationId = destination.id, toLocationName = destination.name,
                    toLocationCode = destination.code, performedBy = actor, notes = cleanNotes,
                    baseAssetVersion = raw.version, targetAssetVersion = candidate.version, createdAt = now
                )
                val mutation = SyncMutationEntity(
                    mutationId = id(), workspaceId = scope.id, entityId = raw.id,
                    operation = SyncMutationEntity.OP_UPDATE, baseVersion = raw.version,
                    targetVersion = candidate.version, payloadJson = assetPayload(candidate),
                    status = SyncMutationEntity.STATUS_PENDING, createdAt = now
                )
                val changed = db.assetDao().updateAssetIfVersionMatches(
                    id = raw.id, workspaceId = scope.id, expectedVersion = raw.version,
                    newVersion = candidate.version, assetTag = raw.assetTag,
                    normalizedTag = raw.normalizedTag, manufacturer = raw.manufacturer,
                    model = raw.model, serialNumber = raw.serialNumber, location = destination.name,
                    category = raw.category, availability = raw.availability, updatedAt = now
                )
                if (changed != 1) return@withTransaction TransferResult.Stale
                dao.insertTransfer(event)
                db.assetDao().insertMutation(mutation)
                if (!isCurrent()) throw Abort(TransferResult.WorkspaceChanged)
                TransferResult.Saved(event, candidate)
            }
        } catch (abort: Abort) {
            abort.result as TransferResult
        }
    }

    suspend fun transferHistory(scope: WorkspaceScope, assetId: String, isCurrent: () -> Boolean): List<AssetTransferEvent>? {
        if (assetId.isBlank() || !isCurrent()) return null
        return db.withTransaction {
            if (!isCurrent()) return@withTransaction null
            dao.transfersForAsset(scope.id, assetId).takeIf { isCurrent() }
        }
    }

    private fun normalize(value: String): String = value.trim().lowercase(Locale.ROOT)

    private fun assetPayload(asset: AssetEntity): String = JSONObject().apply {
        put("id", asset.id); put("workspaceId", asset.workspaceId); put("assetTag", asset.assetTag)
        put("normalizedTag", asset.normalizedTag); put("manufacturer", asset.manufacturer)
        put("model", asset.model); put("serialNumber", asset.serialNumber); put("location", asset.location)
        put("category", asset.category); put("availability", asset.availability)
        put("isArchived", asset.isArchived); put("archivedAt", asset.archivedAt ?: JSONObject.NULL)
        put("version", asset.version); put("createdAt", asset.createdAt); put("updatedAt", asset.updatedAt)
    }.toString()
}

object LocationTransferWriteLock {
    private val mutex = Mutex()
    suspend fun <T> lock(block: suspend () -> T): T = mutex.withLock { block() }
}
