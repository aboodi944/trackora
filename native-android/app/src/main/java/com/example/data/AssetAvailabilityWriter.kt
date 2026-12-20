package com.example.data

import org.json.JSONObject

/**
 * Version-checked availability change for one device, queued as an asset UPDATE for sync.
 * Shared by repair tickets and custody returns. Call it inside the inventory transaction.
 * Returns the saved row, or null when the stored version no longer matches [raw].
 */
internal suspend fun AppDatabase.moveAssetAvailability(
    scope: WorkspaceScope,
    raw: AssetEntity,
    target: AssetAvailability,
    now: Long,
    id: () -> String
): AssetEntity? {
    val candidate = raw.copy(availability = target.storageKey, version = raw.version + 1, updatedAt = now)
    val changed = assetDao().updateAssetIfVersionMatches(
        id = raw.id, workspaceId = scope.id, expectedVersion = raw.version,
        newVersion = candidate.version, assetTag = raw.assetTag,
        normalizedTag = raw.normalizedTag, manufacturer = raw.manufacturer,
        model = raw.model, serialNumber = raw.serialNumber, location = raw.location,
        category = raw.category, availability = target.storageKey, updatedAt = now
    )
    if (changed != 1) return null
    assetDao().insertMutation(SyncMutationEntity(
        mutationId = id(), workspaceId = scope.id, entityId = raw.id,
        operation = SyncMutationEntity.OP_UPDATE, baseVersion = raw.version,
        targetVersion = candidate.version, payloadJson = assetPayloadJson(candidate),
        status = SyncMutationEntity.STATUS_PENDING, createdAt = now
    ))
    return candidate
}

internal fun assetPayloadJson(asset: AssetEntity): String = JSONObject().apply {
    put("id", asset.id); put("workspaceId", asset.workspaceId); put("assetTag", asset.assetTag)
    put("normalizedTag", asset.normalizedTag); put("manufacturer", asset.manufacturer)
    put("model", asset.model); put("serialNumber", asset.serialNumber); put("location", asset.location)
    put("category", asset.category); put("availability", asset.availability)
    put("isArchived", asset.isArchived); put("archivedAt", asset.archivedAt ?: JSONObject.NULL)
    put("version", asset.version); put("createdAt", asset.createdAt); put("updatedAt", asset.updatedAt)
}.toString()
