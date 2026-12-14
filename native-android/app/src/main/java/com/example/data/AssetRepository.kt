package com.example.data

import kotlinx.coroutines.flow.Flow

class AssetRepository(private val assetDao: AssetDao) {

    fun getAssetsForWorkspace(workspaceId: String): Flow<List<AssetEntity>> {
        return assetDao.getAssetsForWorkspace(workspaceId)
    }

    suspend fun getAssetById(workspaceId: String, id: String): AssetEntity? {
        return assetDao.getAssetById(workspaceId, id)
    }

    suspend fun isTagUniqueInWorkspace(workspaceId: String, normalizedTag: String, currentAssetId: String?): Boolean {
        val existing = assetDao.getAssetByNormalizedTag(workspaceId, normalizedTag)
        if (existing == null) return true
        if (currentAssetId != null && existing.id == currentAssetId) return true
        return false
    }

    suspend fun saveAsset(
        id: String,
        workspaceId: String,
        assetTag: String,
        manufacturer: String,
        model: String,
        serialNumber: String,
        location: String,
        category: String,
        availability: String,
        expectedVersion: Int?
    ): Result<Unit> {
        val trimmedTag = assetTag.trim()
        val normalized = trimmedTag.uppercase()
        if (trimmedTag.isEmpty()) return Result.failure(IllegalArgumentException("Asset tag required"))
        if (manufacturer.isBlank()) return Result.failure(IllegalArgumentException("Manufacturer required"))
        if (model.isBlank()) return Result.failure(IllegalArgumentException("Model required"))

        val asset = AssetEntity(
            id = id,
            workspaceId = workspaceId,
            assetTag = trimmedTag,
            normalizedTag = normalized,
            manufacturer = manufacturer.trim(),
            model = model.trim(),
            serialNumber = serialNumber.trim(), // preserves leading zeros
            location = location.trim(),
            category = category,
            availability = availability,
            isArchived = false,
            version = expectedVersion ?: 1,
            updatedAt = System.currentTimeMillis(),
            pendingSync = true
        )

        return attempt { assetDao.commit(asset, expectedVersion) }
    }

    suspend fun archiveAsset(workspaceId: String, id: String, isArchived: Boolean, version: Int) = attempt {
        val current = requireNotNull(assetDao.getAssetById(workspaceId, id))
        assetDao.commit(current.copy(isArchived = isArchived), version, archiveOnly = true)
    }

    private suspend fun attempt(block: suspend () -> Unit): Result<Unit> = try {
        block()
        Result.success(Unit)
    } catch (cancel: kotlinx.coroutines.CancellationException) {
        throw cancel
    } catch (e: Exception) {
        Result.failure(if (e is android.database.SQLException) IllegalStateException("Unable to save on this device") else e)
    }
}
