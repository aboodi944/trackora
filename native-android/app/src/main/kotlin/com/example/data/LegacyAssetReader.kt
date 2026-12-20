package com.example.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class LegacyAssetBatch(
    val ownerUid: String,
    val fromCache: Boolean,
    val hasPendingWrites: Boolean,
    val complete: Boolean,
    val documents: List<LegacyDocument>
)

data class LegacyDocument(
    val id: String,
    val fields: Map<String, Any?>
)

class LegacyAssetReader(
    private val accountRestore: AccountRestore,
    private val currentSession: () -> OutboxSession?,
    private val financials: FinancialsRepository? = null,
    private val reader: suspend (OutboxSession) -> LegacyAssetBatch?
) {
    companion object {
        private val ID_REGEX = Regex("^[A-Za-z0-9_-]{1,128}$")
    }

    suspend fun fetchAndRestore(session: OutboxSession): RestoreResult {
        currentCoroutineContext().ensureActive()
        if (session !== currentSession() || session.uid == "local" || !ID_REGEX.matches(session.uid)) {
            return RestoreResult.Failed.SESSION
        }

        val batch = try {
            reader(session)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return RestoreResult.Failed.STORAGE
        }

        if (batch == null || session !== currentSession()) {
            return RestoreResult.Failed.SESSION
        }

        if (!batch.complete || batch.hasPendingWrites || batch.fromCache || batch.ownerUid != session.uid) {
            return RestoreResult.Failed.UNVERIFIED
        }

        val workspaceId = WorkspaceScope.Account(session.uid).id
        val parsedAssets = mutableListOf<AssetEntity>()
        val seenIds = mutableSetOf<String>()
        val seenNormTags = mutableSetOf<String>()
        val remoteFinancials = hashMapOf<String, RemoteFinancials>()

        for (doc in batch.documents) {
            currentCoroutineContext().ensureActive()
            if (session !== currentSession()) return RestoreResult.Failed.SESSION

            val fields = doc.fields
            val docId = doc.id
            val invalid = RestoreResult.Failed.INVALID
            if (!ID_REGEX.matches(docId) || fields["id"] != docId || !seenIds.add(docId) ||
                fields["ownerUid"] != session.uid) return invalid
            val version = legacySafeInteger(fields["version"])?.takeIf { it >= 1L } ?: return invalid
            val updatedAt = legacySafeInteger(fields["updatedAt"]) ?: return invalid
            val deleted = fields["deleted"] as? Boolean ?: return invalid
            if (deleted) {
                // A verified legacy tombstone never authorizes a local deletion.
                if ("deletedAt" in fields && legacySafeInteger(fields["deletedAt"]) == null) return invalid
                continue
            }
            if ("deletedAt" in fields) return invalid
            // Reversible archive flag (2.0 only). An archived record was not edited after archiving.
            val archived = when (val a = fields["archived"]) { null -> false; is Boolean -> a; else -> return invalid }
            val archivedAtField = if ("archivedAt" in fields) legacySafeInteger(fields["archivedAt"]) ?: return invalid else null
            if (archived && archivedAtField != updatedAt) return invalid
            if (!archived && archivedAtField != null && archivedAtField != 0L) return invalid
            val tag = (fields["tag"] as? String)?.trim()?.takeIf { it.isNotEmpty() && it.length <= 80 } ?: return invalid
            val normTag = AssetValidator.normalizeTag(tag)
            if (!seenNormTags.add(normTag)) return invalid
            val manufacturer = (fields["manufacturer"] as? String)?.takeIf { it.isNotBlank() && it.length <= 120 } ?: return invalid
            val model = (fields["model"] as? String)?.takeIf { it.isNotBlank() && it.length <= 160 } ?: return invalid
            val serialNumber = (fields["serialNumber"] as? String)?.takeIf { it.length <= 128 } ?: return invalid
            val location = (fields["location"] as? String)?.takeIf { it.length <= 200 } ?: return invalid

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
                else -> return RestoreResult.Failed.INVALID
            }

            val rawStatus = (fields["status"] as? String)
            val availability = when (rawStatus) {
                "in_use" -> AssetAvailability.ASSIGNED.storageKey
                "available" -> AssetAvailability.AVAILABLE.storageKey
                "maintenance" -> AssetAvailability.MAINTENANCE.storageKey
                "reserved" -> AssetAvailability.RESERVED.storageKey
                "retired" -> AssetAvailability.RETIRED.storageKey
                "missing" -> AssetAvailability.MISSING.storageKey
                else -> return RestoreResult.Failed.INVALID
            }

            FinancialCloud.fromDocument(fields)?.let { remoteFinancials[docId] = it }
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
                    isArchived = archived,
                    archivedAt = if (archived) updatedAt else null,
                    version = version,
                    createdAt = updatedAt,
                    updatedAt = updatedAt
                )
            )
        }

        if (session !== currentSession()) {
            return RestoreResult.Failed.SESSION
        }

        val snapshot = AccountSnapshot(
            ownerUid = session.uid,
            serverConfirmed = true,
            complete = true,
            hasPendingWrites = false,
            assets = parsedAssets,
            legacyDerivedCreationTime = true
        )

        val result = accountRestore.restore(session, snapshot)
        if (financials != null && session === currentSession() &&
            (result is RestoreResult.Success || result is RestoreResult.NeedsReview)) {
            // Purchase details are best effort: a failure here never changes the restore result.
            try { financials.applyRemote(workspaceId, remoteFinancials) }
            catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
        return result
    }
}

internal fun canReadLegacy(session: OutboxSession, current: OutboxSession?, project: String?,
    packageName: String, uid: String?, verified: Boolean, anonymous: Boolean, google: Boolean,
    releaseRestore: Boolean = false): Boolean =
    session === current && session.uid == uid && session.uid != "local" &&
        session.uid.matches(Regex("[A-Za-z0-9_-]{1,128}")) && project == com.example.BuildConfig.LEGACY_PROJECT &&
        verified && !anonymous && google &&
        packageName == (if (releaseRestore) "com.trackora.itassets" else "com.trackora.itassets.debug")

