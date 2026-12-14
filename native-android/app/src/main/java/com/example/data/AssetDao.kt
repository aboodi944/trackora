package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Update
import org.json.JSONObject
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
abstract class AssetDao {
    @Query("SELECT * FROM assets WHERE workspaceId = :workspaceId ORDER BY updatedAt DESC")
    abstract fun getAssetsForWorkspace(workspaceId: String): Flow<List<AssetEntity>>

    @Query("SELECT * FROM assets WHERE workspaceId = :workspaceId AND id = :id")
    abstract suspend fun getAssetById(workspaceId: String, id: String): AssetEntity?

    @Query("SELECT * FROM assets WHERE workspaceId = :workspaceId AND normalizedTag = :normalizedTag")
    abstract suspend fun getAssetByNormalizedTag(workspaceId: String, normalizedTag: String): AssetEntity?

    @Insert
    protected abstract suspend fun insertAsset(asset: AssetEntity)

    @Insert
    protected abstract suspend fun insertMutation(mutation: SyncMutationEntity)

    @Query("SELECT * FROM sync_mutations WHERE workspaceId = :workspaceId ORDER BY mutationId")
    abstract suspend fun getMutationsForWorkspace(workspaceId: String): List<SyncMutationEntity>

    @Update
    protected abstract suspend fun updateAsset(asset: AssetEntity): Int

    @Query("DELETE FROM sync_mutations WHERE workspaceId = :workspaceId AND mutationId = :mutationId")
    abstract suspend fun clearMutation(workspaceId: String, mutationId: Long)

    @Transaction
    open suspend fun commit(asset: AssetEntity, expectedVersion: Int?, archiveOnly: Boolean = false) {
        require(asset.workspaceId.isNotBlank() && asset.id.isNotBlank())
        val old = getAssetById(asset.workspaceId, asset.id)
        check(old?.version == expectedVersion) { "Inventory changed. Reopen this asset." }
        if (archiveOnly) check(old != null && old.isArchived != asset.isArchived)
        else check(old?.isArchived != true && !asset.isArchived)
        val tag = asset.assetTag.trim()
        require(tag.isNotEmpty() && asset.manufacturer.isNotBlank() && asset.model.isNotBlank())
        val key = tag.uppercase()
        val duplicate = getAssetByNormalizedTag(asset.workspaceId, key)
        require(duplicate == null || duplicate.id == asset.id) { "Asset tag already exists" }
        val next = (if (archiveOnly) requireNotNull(old).copy(isArchived = asset.isArchived) else asset)
            .copy(assetTag = tag, normalizedTag = key, version = (expectedVersion ?: 0) + 1,
                updatedAt = System.currentTimeMillis(), pendingSync = true)
        if (old == null) insertAsset(next) else check(updateAsset(next) == 1)
        val action = when {
            old == null -> "INSERT"
            !archiveOnly -> "UPDATE"
            next.isArchived -> "ARCHIVE"
            else -> "UNARCHIVE"
        }
        val json = with(next) { JSONObject().put("id", id).put("workspaceId", workspaceId)
            .put("assetTag", assetTag).put("manufacturer", manufacturer).put("model", model)
            .put("serialNumber", serialNumber).put("location", location).put("category", category)
            .put("availability", availability).put("isArchived", isArchived).put("version", version)
            .put("baseVersion", expectedVersion ?: 0).put("updatedAt", updatedAt).toString() }
        insertMutation(SyncMutationEntity(workspaceId = next.workspaceId, assetId = next.id,
            mutationType = action, payloadJson = json))
    }
}
