package com.example.data

import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Construct only after validating the response against the authenticated account. */
class AccountSnapshot(
    val ownerUid: String,
    val serverConfirmed: Boolean,
    val complete: Boolean,
    val hasPendingWrites: Boolean,
    assets: List<AssetEntity>,
    internal val legacyDerivedCreationTime: Boolean = false
) {
    internal val rows = assets.toList()
}

sealed interface RestoreResult {
    data class Success(val inserted: Int, val unchanged: Int, val updated: Int = 0) : RestoreResult
    data class NeedsReview(val applied: Success, val localOnly: Int, val deferred: Int = 0) : RestoreResult
    enum class Failed : RestoreResult { SESSION, UNVERIFIED, INVALID, CONFLICT, STORAGE }
}

/** Non-destructive restore. An absent asset is never a request to remove local data. */
class AccountRestore(
    private val database: AppDatabase,
    private val currentSession: () -> OutboxSession?
) {
    private val id = Regex("[A-Za-z0-9_-]{1,128}")
    private class Abort(val failure: RestoreResult.Failed) : RuntimeException()

    suspend fun restore(session: OutboxSession, snapshot: AccountSnapshot): RestoreResult {
        currentCoroutineContext().ensureActive()
        if (currentSession() !== session || !id.matches(session.uid) || session.uid == "local" ||
            snapshot.ownerUid != session.uid) return RestoreResult.Failed.SESSION
        if (!snapshot.serverConfirmed || !snapshot.complete || snapshot.hasPendingWrites)
            return RestoreResult.Failed.UNVERIFIED

        val workspace = WorkspaceScope.Account(session.uid).id
        val rows = snapshot.rows.toList()
        val ids = hashSetOf<String>()
        val tags = hashSetOf<String>()
        for (asset in rows) {
            currentCoroutineContext().ensureActive()
            if (asset.workspaceId != workspace || !valid(asset) ||
                !ids.add(asset.id) || !tags.add(asset.normalizedTag)) return RestoreResult.Failed.INVALID
        }

        return try {
            val confirmed = session.confirmedAssets
            val next = hashMapOf<String, AssetEntity>()
            val outcome = database.withTransaction {
                // Keep reads, conflict detection and inserts in the same Room transaction.
                val dao = database.assetDao()
                if (currentSession() !== session) throw Abort(RestoreResult.Failed.SESSION)
                val pending = dao.pendingByVersion(workspace).mapTo(hashSetOf()) { it.entityId }
                var deferred = 0
                var inserted = 0
                var updated = 0
                val plan = if (snapshot.legacyDerivedCreationTime) orderForRestore(rows, confirmed) else rows
                for (asset in plan) {
                    currentCoroutineContext().ensureActive()
                    if (currentSession() !== session) throw Abort(RestoreResult.Failed.SESSION)
                    val existing = dao.getAssetById(workspace, asset.id)
                    if (snapshot.legacyDerivedCreationTime) {
                        next[asset.id] = if (existing == null) asset else asset.copy(createdAt = existing.createdAt)
                    }
                    // Preserve local work only when this login already confirmed the same server row.
                    if (asset.id in pending) {
                        val prior = confirmed[asset.id]
                        if (!snapshot.legacyDerivedCreationTime || prior == null || existing == null ||
                            asset.createdAt != asset.updatedAt || asset.copy(createdAt = prior.createdAt) != prior ||
                            existing.version <= prior.version || existing.createdAt != prior.createdAt)
                            throw Abort(RestoreResult.Failed.CONFLICT)
                        next[asset.id] = prior
                        deferred++
                        continue
                    }
                    if (existing == asset) continue
                    // Build 43 has no native creation time. Preserve ours on an otherwise exact echo.
                    if (snapshot.legacyDerivedCreationTime && existing != null &&
                        asset.createdAt == asset.updatedAt && existing.createdAt <= asset.updatedAt &&
                        existing == asset.copy(createdAt = existing.createdAt)) continue
                    // Only advance clean records. Custody changes need separate history handling, so a
                    // move into or out of "assigned" is never applied here; other status and archive moves are.
                    if (snapshot.legacyDerivedCreationTime && existing != null && confirmed[asset.id] == existing &&
                        cloudMoveAllowed(existing, asset) &&
                        asset.createdAt == asset.updatedAt && asset.updatedAt > existing.updatedAt &&
                        asset.version > existing.version) {
                        val changed = dao.updateAssetFromCloudIfVersionMatches(asset.id, workspace, existing.version,
                            asset.version, asset.assetTag, asset.normalizedTag, asset.manufacturer, asset.model,
                            asset.serialNumber, asset.location, asset.category, asset.availability,
                            asset.isArchived, asset.archivedAt, asset.updatedAt)
                        if (changed != 1) throw Abort(RestoreResult.Failed.CONFLICT)
                        updated++
                        continue
                    }
                    if (existing != null || dao.getAssetByNormalizedTag(workspace, asset.normalizedTag) != null)
                        throw Abort(RestoreResult.Failed.CONFLICT)
                    // The same document ID can belong to independent workspaces.
                    dao.insertAsset(asset)
                    inserted++
                }
                currentCoroutineContext().ensureActive()
                if (currentSession() !== session) throw Abort(RestoreResult.Failed.SESSION)
                val applied = RestoreResult.Success(inserted, rows.size - inserted - updated - deferred, updated)
                // Every incoming ID is present now. Extra rows may be remote deletions or local creations.
                val extra = if (snapshot.legacyDerivedCreationTime) dao.workspaceAssetCount(workspace) - rows.size else 0
                if (currentSession() !== session) throw Abort(RestoreResult.Failed.SESSION)
                if (extra < 0) throw Abort(RestoreResult.Failed.CONFLICT)
                if (extra > 0 || deferred > 0) RestoreResult.NeedsReview(applied, extra, deferred) else applied
            }
            if (snapshot.legacyDerivedCreationTime && currentSession() === session) session.confirmedAssets = next
            outcome
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (abort: Abort) {
            abort.failure
        } catch (_: android.database.sqlite.SQLiteConstraintException) {
            RestoreResult.Failed.CONFLICT
        } catch (_: Exception) {
            RestoreResult.Failed.STORAGE
        }
    }

    // Firestore document order need not match the order of tag changes.
    // Apply confirmed moves before reusing a released tag. Never guess through a cycle.
    private fun orderForRestore(rows: List<AssetEntity>, confirmed: Map<String, AssetEntity>): List<AssetEntity> {
        if (confirmed.isEmpty()) return rows
        val owners = confirmed.values.associateBy { it.normalizedTag }
        val incoming = rows.associateBy { it.id }
        val ordered = ArrayList<AssetEntity>(rows.size)
        val done = hashSetOf<String>()
        for (row in rows) {
            if (row.id in done) continue
            val chain = mutableListOf<AssetEntity>()
            val visiting = hashSetOf<String>()
            var cursor = row
            while (cursor.id !in done) {
                if (!visiting.add(cursor.id)) throw Abort(RestoreResult.Failed.CONFLICT)
                chain.add(cursor)
                val holder = owners[cursor.normalizedTag] ?: break
                if (holder.id == cursor.id) break
                cursor = incoming[holder.id] ?: break
            }
            for (asset in chain.asReversed()) {
                ordered.add(asset)
                done.add(asset.id)
            }
        }
        return ordered
    }

    private fun cloudMoveAllowed(existing: AssetEntity, asset: AssetEntity): Boolean {
        val assigned = AssetAvailability.ASSIGNED.storageKey
        val statusOk = existing.availability == asset.availability ||
            (existing.availability != assigned && asset.availability != assigned)
        val archiveOk = existing.isArchived == asset.isArchived || existing.availability != assigned
        return statusOk && archiveOk
    }

    private fun valid(row: AssetEntity): Boolean = with(row) {
        this@AccountRestore.id.matches(id) && version in 1L until Long.MAX_VALUE &&
            createdAt >= 0 && updatedAt >= createdAt &&
            (if (isArchived) archivedAt != null && archivedAt in createdAt..updatedAt else archivedAt == null) &&
            assetTag.isNotBlank() && assetTag.length <= 80 && assetTag == AssetValidator.trimTag(assetTag) &&
            normalizedTag == AssetValidator.normalizeTag(assetTag) &&
            manufacturer.isNotBlank() && manufacturer.length <= 120 &&
            model.isNotBlank() && model.length <= 160 &&
            serialNumber.length <= 128 && location.length <= 200 &&
            AssetCategory.entries.any { it.storageKey == category } &&
            AssetAvailability.entries.any { it.storageKey == availability }
    }
}
