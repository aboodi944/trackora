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
    data class Success(val inserted: Int, val unchanged: Int) : RestoreResult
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
            database.withTransaction {
                // Keep reads, conflict detection and inserts in the same Room transaction.
                val dao = database.assetDao()
                if (currentSession() !== session) throw Abort(RestoreResult.Failed.SESSION)
                if (dao.pendingByVersion(workspace).any { it.entityId in ids })
                    throw Abort(RestoreResult.Failed.CONFLICT)
                var inserted = 0
                for (asset in rows) {
                    currentCoroutineContext().ensureActive()
                    if (currentSession() !== session) throw Abort(RestoreResult.Failed.SESSION)
                    val existing = dao.getAssetById(workspace, asset.id)
                    if (existing == asset) continue
                    // Build 43 has no native creation time. Preserve ours on an otherwise exact echo.
                    if (snapshot.legacyDerivedCreationTime && existing != null && !asset.isArchived &&
                        asset.createdAt == asset.updatedAt && existing.createdAt <= asset.updatedAt &&
                        existing == asset.copy(createdAt = existing.createdAt)) continue
                    if (existing != null || dao.getAssetByNormalizedTag(workspace, asset.normalizedTag) != null)
                        throw Abort(RestoreResult.Failed.CONFLICT)
                    // ABORT also protects the global primary key from a cross-workspace collision.
                    dao.insertAsset(asset)
                    inserted++
                }
                currentCoroutineContext().ensureActive()
                if (currentSession() !== session) throw Abort(RestoreResult.Failed.SESSION)
                RestoreResult.Success(inserted, rows.size - inserted)
            }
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
