package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

// Local visibility changes advance the UI revision, never the cloud revision.
data class DeviceAsset(
    @androidx.room.Embedded val raw: AssetEntity,
    val localSteps: Long,
    val hiddenAt: Long?,
    val localAvailability: String? = null
) {
    fun visible(): AssetEntity = raw.copy(
        version = raw.version + localSteps,
        isArchived = raw.isArchived || hiddenAt != null,
        archivedAt = raw.archivedAt ?: hiddenAt,
        availability = localAvailability ?: raw.availability
    )
}

// The LEFT JOIN retains the outbox count even in an empty inventory. The
// nested projection is null only for that single empty-inventory row.
data class InventorySnapshotRow(
    @androidx.room.Embedded val asset: DeviceAsset?,
    val pendingCount: Int,
    val currentCustodianName: String? = null
)

private const val EVENTS = " FROM pending_mutations m WHERE m.workspaceId = a.workspaceId " +
    "AND m.entityId = a.id AND m.entityType = 'DEVICE_ARCHIVE' AND m.status = 'LOCAL' "
private const val DEVICE_ASSETS = "SELECT a.*, (SELECT COUNT(*)" + EVENTS + ") AS localSteps, " +
    "(SELECT CASE WHEN m.operation = 'ARCHIVE' THEN m.createdAt END" + EVENTS +
    "ORDER BY m.targetVersion DESC LIMIT 1) AS hiddenAt, " +
    "(SELECT 'ASSIGNED' FROM active_custody c WHERE c.workspaceId = a.workspaceId AND c.assetId = a.id LIMIT 1) " +
    "AS localAvailability FROM assets a WHERE a.workspaceId = :workspaceId"

@Dao
interface AssetDao {
    companion object {
        const val WRITE_OK = 0
        const val WRITE_DUPLICATE_TAG = 1
        const val WRITE_STALE_VERSION = 2
        const val WRITE_NOT_FOUND = 3
    }

    @Query(DEVICE_ASSETS + " ORDER BY a.updatedAt DESC, a.assetTag ASC")
    fun deviceAssets(workspaceId: String): Flow<List<DeviceAsset>>

    // One SQLite snapshot for assets, pending count and the current custody name.
    // Only the active lock's exact ASSIGN event may contribute a name; project no signatures or notes.
    @Query("SELECT d.*, c.pendingCount, " +
        "(SELECT e.personName FROM active_custody ac INNER JOIN custody_events e " +
        "ON e.workspaceId = ac.workspaceId AND e.id = ac.assignmentEventId " +
        "AND e.assetId = ac.assetId AND e.personId = ac.personId " +
        "WHERE ac.workspaceId = d.workspaceId AND ac.assetId = d.id " +
        "AND e.kind = 'ASSIGN' AND TRIM(e.personName) != '' " +
        "AND NOT EXISTS (SELECT 1 FROM custody_events r WHERE r.workspaceId = e.workspaceId " +
        "AND r.assignmentEventId = e.id AND r.assetId = e.assetId AND r.personId = e.personId " +
        "AND r.kind = 'RETURN') LIMIT 1) AS currentCustodianName FROM " +
        "(SELECT COUNT(*) AS pendingCount FROM pending_mutations " +
        "WHERE workspaceId = :workspaceId AND status = 'PENDING') c " +
        "LEFT JOIN (" + DEVICE_ASSETS + ") d ON 1 = 1 " +
        "ORDER BY d.updatedAt DESC, d.assetTag ASC")
    fun inventorySnapshot(workspaceId: String): Flow<List<InventorySnapshotRow>>

    @Query(DEVICE_ASSETS + " AND a.id = :id")
    fun deviceAsset(workspaceId: String, id: String): Flow<DeviceAsset?>

    @Query(DEVICE_ASSETS + " AND a.id = :id")
    suspend fun deviceRow(workspaceId: String, id: String): DeviceAsset?

    @Transaction
    suspend fun recordVisibility(
        workspaceId: String, id: String, version: Long, archive: Boolean, time: Long, eventId: String
    ): AssetWriteResult {
        val row = deviceRow(workspaceId, id) ?: return AssetWriteResult.NotFound
        val item = row.visible()
        if (localCustody(workspaceId, id) != null) return AssetWriteResult.CustodyLocked
        if (row.raw.isArchived || item.version != version || item.isArchived == archive) {
            return AssetWriteResult.StaleVersion(item.version)
        }
        val now = maxOf(time, item.updatedAt, item.archivedAt ?: 0L)
        insertMutation(SyncMutationEntity(
            mutationId = eventId, workspaceId = workspaceId, entityId = id,
            entityType = "DEVICE_ARCHIVE", status = "LOCAL", payloadJson = "{}",
            operation = if (archive) SyncMutationEntity.OP_ARCHIVE else SyncMutationEntity.OP_RESTORE,
            baseVersion = version, targetVersion = version + 1L, createdAt = now
        ))
        return AssetWriteResult.Success(item.copy(version = version + 1L,
            isArchived = archive, archivedAt = if (archive) now else null))
    }

    @Query(
        "SELECT * FROM assets " +
            "WHERE workspaceId = :workspaceId " +
            "ORDER BY updatedAt DESC, assetTag ASC"
    )
    fun observeAssetsForWorkspace(workspaceId: String): Flow<List<AssetEntity>>

    @Query("SELECT COUNT(*) FROM assets WHERE workspaceId = :workspaceId")
    suspend fun workspaceAssetCount(workspaceId: String): Int

    @Query("SELECT * FROM assets WHERE workspaceId = :workspaceId AND id = :id LIMIT 1")
    fun observeAssetById(workspaceId: String, id: String): Flow<AssetEntity?>

    @Query("SELECT * FROM assets WHERE workspaceId = :workspaceId AND id = :id LIMIT 1")
    suspend fun getAssetById(workspaceId: String, id: String): AssetEntity?

    @Query(
        "SELECT * FROM assets " +
            "WHERE workspaceId = :workspaceId AND normalizedTag = :normalizedTag " +
            "LIMIT 1"
    )
    suspend fun getAssetByNormalizedTag(workspaceId: String, normalizedTag: String): AssetEntity?

    @Query("SELECT * FROM active_custody WHERE workspaceId = :workspaceId AND assetId = :id LIMIT 1")
    suspend fun localCustody(workspaceId: String, id: String): ActiveCustody?

    @Query(
        "SELECT COUNT(*) FROM pending_mutations " +
            "WHERE workspaceId = :workspaceId AND status = 'PENDING'"
    )
    fun observePendingMutationCount(workspaceId: String): Flow<Int>

    @Query(
        "SELECT * FROM pending_mutations " +
            "WHERE workspaceId = :workspaceId AND status = 'PENDING' " +
            "ORDER BY createdAt ASC"
    )
    suspend fun getPendingMutationsForWorkspace(workspaceId: String): List<SyncMutationEntity>

    @Query(
        "SELECT * FROM pending_mutations WHERE workspaceId = :workspace AND status = 'PENDING' " +
            "ORDER BY entityId, targetVersion, mutationId"
    )
    suspend fun pendingByVersion(workspace: String): List<SyncMutationEntity>

    // Never remove a newer edit, another account's row, or a modified retry.
    @Query(
        "DELETE FROM pending_mutations WHERE mutationId = :mutationId AND status = 'PENDING' " +
            "AND workspaceId = :workspace AND entityId = :entityId AND entityType = 'ASSET' " +
            "AND operation = :operation AND baseVersion = :base AND targetVersion = :target " +
            "AND payloadJson = :payload AND createdAt = :createdAt"
    )
    suspend fun deleteConfirmed(
        mutationId: String, workspace: String, entityId: String, operation: String,
        base: Long, target: Long, payload: String, createdAt: Long
    ): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAsset(asset: AssetEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertMutation(mutation: SyncMutationEntity)

    @Query(
        "UPDATE assets SET assetTag = :assetTag, normalizedTag = :normalizedTag, manufacturer = :manufacturer, " +
            "model = :model, serialNumber = :serialNumber, location = :location, category = :category, " +
            "availability = :availability, isArchived = :isArchived, archivedAt = :archivedAt, " +
            "version = :newVersion, updatedAt = :updatedAt " +
            "WHERE id = :id AND workspaceId = :workspaceId AND version = :expectedVersion"
    )
    suspend fun updateAssetFromCloudIfVersionMatches(
        id: String,
        workspaceId: String,
        expectedVersion: Long,
        newVersion: Long,
        assetTag: String,
        normalizedTag: String,
        manufacturer: String,
        model: String,
        serialNumber: String,
        location: String,
        category: String,
        availability: String,
        isArchived: Boolean,
        archivedAt: Long?,
        updatedAt: Long
    ): Int

    @Query(
        "UPDATE assets SET " +
            "assetTag = :assetTag, " +
            "normalizedTag = :normalizedTag, " +
            "manufacturer = :manufacturer, " +
            "model = :model, " +
            "serialNumber = :serialNumber, " +
            "location = :location, " +
            "category = :category, " +
            "availability = :availability, " +
            "version = :newVersion, " +
            "updatedAt = :updatedAt " +
            "WHERE id = :id AND workspaceId = :workspaceId AND version = :expectedVersion"
    )
    suspend fun updateAssetIfVersionMatches(
        id: String,
        workspaceId: String,
        expectedVersion: Long,
        newVersion: Long,
        assetTag: String,
        normalizedTag: String,
        manufacturer: String,
        model: String,
        serialNumber: String,
        location: String,
        category: String,
        availability: String,
        updatedAt: Long
    ): Int

    @Query(
        "UPDATE assets SET " +
            "isArchived = :isArchived, " +
            "archivedAt = :archivedAt, " +
            "version = :newVersion, " +
            "updatedAt = :updatedAt " +
            "WHERE id = :id AND workspaceId = :workspaceId AND version = :expectedVersion"
    )
    suspend fun updateArchiveStateIfVersionMatches(
        id: String,
        workspaceId: String,
        expectedVersion: Long,
        newVersion: Long,
        isArchived: Boolean,
        archivedAt: Long?,
        updatedAt: Long
    ): Int

    @Transaction
    suspend fun createAssetAtomic(
        asset: AssetEntity,
        mutation: SyncMutationEntity
    ): Int {
        val duplicate = getAssetByNormalizedTag(asset.workspaceId, asset.normalizedTag)
        if (duplicate != null) {
            return WRITE_DUPLICATE_TAG
        }
        insertAsset(asset)
        insertMutation(mutation)
        return WRITE_OK
    }

    @Transaction
    suspend fun updateAssetAtomic(
        id: String,
        workspaceId: String,
        expectedVersion: Long,
        assetTag: String,
        normalizedTag: String,
        manufacturer: String,
        model: String,
        serialNumber: String,
        location: String,
        category: String,
        availability: String,
        updatedAt: Long,
        mutation: SyncMutationEntity,
        displayVersion: Long = expectedVersion
    ): Int {
        val row = deviceRow(workspaceId, id) ?: return WRITE_NOT_FOUND
        val existing = row.visible()
        if (existing.isArchived || existing.version != displayVersion || row.raw.version != expectedVersion) {
            return WRITE_STALE_VERSION
        }
        val tagOwner = getAssetByNormalizedTag(workspaceId, normalizedTag)
        if (tagOwner != null && tagOwner.id != id) {
            return WRITE_DUPLICATE_TAG
        }
        val rowsUpdated = updateAssetIfVersionMatches(
            id = id,
            workspaceId = workspaceId,
            expectedVersion = expectedVersion,
            newVersion = expectedVersion + 1L,
            assetTag = assetTag,
            normalizedTag = normalizedTag,
            manufacturer = manufacturer,
            model = model,
            serialNumber = serialNumber,
            location = location,
            category = category,
            availability = availability,
            updatedAt = updatedAt
        )
        if (rowsUpdated != 1) {
            return WRITE_STALE_VERSION
        }
        insertMutation(mutation)
        return WRITE_OK
    }

    @Transaction
    suspend fun archiveAssetAtomic(
        id: String,
        workspaceId: String,
        expectedVersion: Long,
        isArchived: Boolean,
        archivedAt: Long?,
        updatedAt: Long,
        mutation: SyncMutationEntity
    ): Int {
        val existing = getAssetById(workspaceId, id) ?: return WRITE_NOT_FOUND
        if (existing.isArchived == isArchived || existing.version != expectedVersion) {
            return WRITE_STALE_VERSION
        }
        val rowsUpdated = updateArchiveStateIfVersionMatches(
            id = id,
            workspaceId = workspaceId,
            expectedVersion = expectedVersion,
            newVersion = expectedVersion + 1L,
            isArchived = isArchived,
            archivedAt = archivedAt,
            updatedAt = updatedAt
        )
        if (rowsUpdated != 1) {
            return WRITE_STALE_VERSION
        }
        insertMutation(mutation)
        return WRITE_OK
    }
}
