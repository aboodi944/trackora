package com.example.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.util.UUID

data class InventoryCustodianName(val workspaceId: String, val assetId: String, val personName: String)

data class InventorySnapshot(
    val assets: List<AssetEntity>,
    val pendingMutationCount: Int,
    val currentCustodians: List<InventoryCustodianName> = emptyList()
)

class AssetRepository(
    private val assetDao: AssetDao,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() }
) {
    fun observeAssets(workspaceId: String): Flow<List<AssetEntity>> {
        return assetDao.deviceAssets(workspaceId).map { rows -> rows.map { it.visible() } }
    }

    private fun snapshot(rows: List<InventorySnapshotRow>): InventorySnapshot =
        InventorySnapshot(
            assets = rows.mapNotNull { it.asset?.visible() },
            pendingMutationCount = rows.first().pendingCount,
            currentCustodians = rows.mapNotNull { row ->
                val asset = row.asset?.visible() ?: return@mapNotNull null
                val name = row.currentCustodianName?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                if (asset.isArchived) null else InventoryCustodianName(asset.workspaceId, asset.id, name)
            }
        )

    suspend fun readInventorySnapshot(workspaceId: String): InventorySnapshot =
        snapshot(assetDao.inventorySnapshot(workspaceId).first())

    fun observeInventorySnapshot(workspaceId: String): Flow<InventorySnapshot> =
        assetDao.inventorySnapshot(workspaceId).map(::snapshot)

    fun observeAsset(workspaceId: String, id: String): Flow<AssetEntity?> {
        return assetDao.deviceAsset(workspaceId, id).map { it?.visible() }
    }

    fun observePendingMutationCount(workspaceId: String): Flow<Int> {
        return assetDao.observePendingMutationCount(workspaceId)
    }

    suspend fun getAssetById(workspaceId: String, id: String): AssetEntity? {
        return assetDao.deviceRow(workspaceId, id)?.visible()
    }

    suspend fun getPendingMutations(workspaceId: String): List<SyncMutationEntity> {
        return assetDao.getPendingMutationsForWorkspace(workspaceId)
    }

    suspend fun createAsset(
        workspaceId: String,
        draft: AssetDraft
    ): AssetWriteResult {
        val validationErrors = AssetValidator.validate(draft)
        if (validationErrors.isNotEmpty()) {
            return AssetWriteResult.ValidationFailed(validationErrors)
        }
        if (draft.availability == AssetAvailability.ASSIGNED) return AssetWriteResult.CustodyRequired

        val rawNow = clock()
        val now = maxOf(0L, rawNow)
        val assetId = idGenerator()
        val trimmedTag = AssetValidator.trimTag(draft.assetTag)
        val normalizedTag = AssetValidator.normalizeTag(draft.assetTag)
        val entity = AssetEntity(
            id = assetId,
            workspaceId = workspaceId,
            assetTag = trimmedTag,
            normalizedTag = normalizedTag,
            manufacturer = draft.manufacturer.trim(),
            model = draft.model.trim(),
            serialNumber = AssetValidator.normalizeSerial(draft.serialNumber),
            location = draft.location.trim(),
            category = draft.category.storageKey,
            availability = draft.availability.storageKey,
            isArchived = false,
            archivedAt = null,
            version = 1L,
            createdAt = now,
            updatedAt = now
        )

        val mutation = SyncMutationEntity(
            mutationId = idGenerator(),
            workspaceId = workspaceId,
            entityId = assetId,
            operation = SyncMutationEntity.OP_CREATE,
            baseVersion = 0L,
            targetVersion = 1L,
            payloadJson = serializeAssetPayload(entity),
            status = SyncMutationEntity.STATUS_PENDING,
            createdAt = now
        )

        return when (assetDao.createAssetAtomic(entity, mutation)) {
            AssetDao.WRITE_OK -> AssetWriteResult.Success(entity)
            AssetDao.WRITE_DUPLICATE_TAG -> AssetWriteResult.DuplicateTag
            else -> AssetWriteResult.NotFound
        }
    }

    /**
     * Re-creates a device from a backup with its original id and fields. It goes through the same
     * atomic insert and create mutation as a new device, so account workspaces sync it normally.
     */
    suspend fun restoreAsset(workspaceId: String, source: AssetEntity): AssetWriteResult {
        val now = maxOf(0L, clock())
        val entity = source.copy(workspaceId = workspaceId, version = 1L, updatedAt = maxOf(now, source.updatedAt))
        val mutation = SyncMutationEntity(
            mutationId = idGenerator(),
            workspaceId = workspaceId,
            entityId = entity.id,
            operation = SyncMutationEntity.OP_CREATE,
            baseVersion = 0L,
            targetVersion = 1L,
            payloadJson = serializeAssetPayload(entity),
            status = SyncMutationEntity.STATUS_PENDING,
            createdAt = now
        )
        return when (assetDao.createAssetAtomic(entity, mutation)) {
            AssetDao.WRITE_OK -> AssetWriteResult.Success(entity)
            AssetDao.WRITE_DUPLICATE_TAG -> AssetWriteResult.DuplicateTag
            else -> AssetWriteResult.NotFound
        }
    }

    suspend fun updateAsset(
        workspaceId: String,
        assetId: String,
        expectedVersion: Long,
        draft: AssetDraft
    ): AssetWriteResult {
        val validationErrors = AssetValidator.validate(draft)
        if (validationErrors.isNotEmpty()) {
            return AssetWriteResult.ValidationFailed(validationErrors)
        }

        val row = assetDao.deviceRow(workspaceId, assetId)
            ?: return AssetWriteResult.NotFound
        val existingBefore = row.raw
        val visible = row.visible()
        if (visible.isArchived || visible.version != expectedVersion) {
            return AssetWriteResult.StaleVersion(visible.version)
        }
        val custody = assetDao.localCustody(workspaceId, assetId)
        if (custody == null && draft.availability == AssetAvailability.ASSIGNED) {
            return AssetWriteResult.CustodyRequired
        }
        if (custody != null && draft.availability != AssetAvailability.ASSIGNED) {
            return AssetWriteResult.CustodyLocked
        }
        val storedAvailability = if (custody != null) existingBefore.availability else draft.availability.storageKey

        val rawNow = clock()
        val priorMax = maxOf(existingBefore.createdAt, existingBefore.updatedAt, existingBefore.archivedAt ?: 0L)
        val now = maxOf(rawNow, priorMax)

        val trimmedTag = AssetValidator.trimTag(draft.assetTag)
        val normalizedTag = AssetValidator.normalizeTag(draft.assetTag)
        val trimmedManufacturer = draft.manufacturer.trim()
        val trimmedModel = draft.model.trim()
        val preservedSerial = AssetValidator.normalizeSerial(draft.serialNumber)
        val trimmedLocation = draft.location.trim()
        val targetVersion = existingBefore.version + 1L

        val candidate = existingBefore.copy(
            assetTag = trimmedTag,
            normalizedTag = normalizedTag,
            manufacturer = trimmedManufacturer,
            model = trimmedModel,
            serialNumber = preservedSerial,
            location = trimmedLocation,
            category = draft.category.storageKey,
            availability = storedAvailability,
            version = targetVersion,
            updatedAt = now
        )

        val mutation = SyncMutationEntity(
            mutationId = idGenerator(),
            workspaceId = workspaceId,
            entityId = assetId,
            operation = SyncMutationEntity.OP_UPDATE,
            baseVersion = existingBefore.version,
            targetVersion = targetVersion,
            payloadJson = serializeAssetPayload(candidate),
            status = SyncMutationEntity.STATUS_PENDING,
            createdAt = now
        )

        return when (
            assetDao.updateAssetAtomic(
                id = assetId,
                workspaceId = workspaceId,
                expectedVersion = existingBefore.version,
                displayVersion = expectedVersion,
                assetTag = trimmedTag,
                normalizedTag = normalizedTag,
                manufacturer = trimmedManufacturer,
                model = trimmedModel,
                serialNumber = preservedSerial,
                location = trimmedLocation,
                category = draft.category.storageKey,
                availability = storedAvailability,
                updatedAt = now,
                mutation = mutation
            )
        ) {
            AssetDao.WRITE_OK -> AssetWriteResult.Success(candidate.copy(
                version = expectedVersion + 1L,
                availability = if (custody != null) AssetAvailability.ASSIGNED.storageKey else candidate.availability
            ))
            AssetDao.WRITE_DUPLICATE_TAG -> AssetWriteResult.DuplicateTag
            AssetDao.WRITE_STALE_VERSION -> {
                val latest = getAssetById(workspaceId, assetId)
                if (latest != null) AssetWriteResult.StaleVersion(latest.version) else AssetWriteResult.NotFound
            }
            else -> AssetWriteResult.NotFound
        }
    }

    suspend fun setDeviceArchived(
        scope: WorkspaceScope, assetId: String, expectedVersion: Long, archive: Boolean
    ): AssetWriteResult {
        // Archive and restore now travel through the normal outbox and sync to the cloud. Devices
        // that still carry phone-only visibility markers from earlier builds keep using them.
        if (scope is WorkspaceScope.Account) {
            val row = assetDao.deviceRow(scope.id, assetId) ?: return AssetWriteResult.NotFound
            if (row.localSteps > 0) {
                return assetDao.recordVisibility(scope.id, assetId, expectedVersion, archive, clock(), idGenerator())
            }
        }
        return setArchived(scope.id, assetId, expectedVersion, archive)
    }

    suspend fun setArchived(
        workspaceId: String,
        assetId: String,
        expectedVersion: Long,
        archive: Boolean
    ): AssetWriteResult {
        if (assetDao.localCustody(workspaceId, assetId) != null) return AssetWriteResult.CustodyLocked
        val existingBefore = assetDao.getAssetById(workspaceId, assetId)
            ?: return AssetWriteResult.NotFound
        if (existingBefore.version != expectedVersion) {
            return AssetWriteResult.StaleVersion(existingBefore.version)
        }

        val rawNow = clock()
        val priorMax = maxOf(existingBefore.createdAt, existingBefore.updatedAt, existingBefore.archivedAt ?: 0L)
        val now = maxOf(rawNow, priorMax)
        val archivedAt = if (archive) maxOf(now, existingBefore.createdAt) else null
        val targetVersion = expectedVersion + 1L
        val candidate = existingBefore.copy(
            isArchived = archive,
            archivedAt = archivedAt,
            version = targetVersion,
            updatedAt = now
        )

        val mutation = SyncMutationEntity(
            mutationId = idGenerator(),
            workspaceId = workspaceId,
            entityId = assetId,
            operation = if (archive) SyncMutationEntity.OP_ARCHIVE else SyncMutationEntity.OP_RESTORE,
            baseVersion = expectedVersion,
            targetVersion = targetVersion,
            payloadJson = serializeAssetPayload(candidate),
            status = SyncMutationEntity.STATUS_PENDING,
            createdAt = now
        )

        return when (
            assetDao.archiveAssetAtomic(
                id = assetId,
                workspaceId = workspaceId,
                expectedVersion = expectedVersion,
                isArchived = archive,
                archivedAt = archivedAt,
                updatedAt = now,
                mutation = mutation
            )
        ) {
            AssetDao.WRITE_OK -> AssetWriteResult.Success(candidate)
            AssetDao.WRITE_STALE_VERSION -> {
                val latest = assetDao.getAssetById(workspaceId, assetId)
                if (latest != null) AssetWriteResult.StaleVersion(latest.version) else AssetWriteResult.NotFound
            }
            else -> AssetWriteResult.NotFound
        }
    }

    private fun serializeAssetPayload(asset: AssetEntity): String {
        return JSONObject().apply {
            put("id", asset.id)
            put("workspaceId", asset.workspaceId)
            put("assetTag", asset.assetTag)
            put("normalizedTag", asset.normalizedTag)
            put("manufacturer", asset.manufacturer)
            put("model", asset.model)
            put("serialNumber", asset.serialNumber)
            put("location", asset.location)
            put("category", asset.category)
            put("availability", asset.availability)
            put("isArchived", asset.isArchived)
            put("archivedAt", asset.archivedAt ?: JSONObject.NULL)
            put("version", asset.version)
            put("createdAt", asset.createdAt)
            put("updatedAt", asset.updatedAt)
        }.toString()
    }
}
