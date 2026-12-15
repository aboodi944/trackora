package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface AssetDao {
    companion object {
        const val WRITE_OK = 0
        const val WRITE_DUPLICATE_TAG = 1
        const val WRITE_STALE_VERSION = 2
        const val WRITE_NOT_FOUND = 3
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
        mutation: SyncMutationEntity
    ): Int {
        val existing = getAssetById(workspaceId, id) ?: return WRITE_NOT_FOUND
        if (existing.isArchived || existing.version != expectedVersion) {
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
