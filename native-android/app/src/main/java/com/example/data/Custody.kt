package com.example.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.withLock
import java.util.UUID

@Entity(
    tableName = "custody_events",
    primaryKeys = ["workspaceId", "id"],
    indices = [
        Index(value = ["workspaceId", "assetId", "createdAt"]),
        Index(value = ["workspaceId", "personId", "createdAt"]),
        Index(value = ["workspaceId", "assignmentEventId"], unique = true)
    ]
)
data class CustodyEvent(
    val workspaceId: String,
    val id: String,
    val kind: String,
    val assetId: String,
    val assetTag: String,
    val serialNumber: String,
    val personId: String,
    val personName: String,
    val employeeId: String,
    val condition: String,
    val notes: String,
    val custodianSignature: String,
    val issuerName: String,
    val issuerSignature: String,
    val createdAt: Long,
    val assignmentEventId: String? = null
) {
    companion object { const val ASSIGN = "ASSIGN"; const val RETURN = "RETURN" }
}

@Entity(tableName = "active_custody", primaryKeys = ["workspaceId", "assetId"],
    indices = [Index(value = ["workspaceId", "personId"])])
data class ActiveCustody(
    val workspaceId: String,
    val assetId: String,
    val assignmentEventId: String,
    val personId: String,
    val assignedAt: Long
)

data class CustodyDraft(
    val condition: String = "",
    val notes: String = "",
    val custodianSignature: String = "",
    val issuerName: String = "",
    val issuerSignature: String = ""
) {
    fun cleaned() = copy(
        condition = condition.trim(), notes = notes.trim(),
        custodianSignature = custodianSignature.trim(), issuerName = issuerName.trim(),
        issuerSignature = issuerSignature.trim()
    )
    fun valid(): Boolean {
        val d = cleaned()
        return d.condition.isNotBlank() && d.condition.length <= 160 && d.notes.length <= 1000 &&
            d.issuerName.isNotBlank() && d.issuerName.length <= 120 &&
            SignatureEncoding.valid(d.custodianSignature) && SignatureEncoding.valid(d.issuerSignature)
    }
}

object SignatureEncoding {
    private val point = Regex("(?:0(?:\\.\\d{1,5})?|1(?:\\.0{1,5})?),(?:0(?:\\.\\d{1,5})?|1(?:\\.0{1,5})?)")
    fun valid(value: String): Boolean {
        if (value.length !in 7..8192 || value.any { it.isISOControl() }) return false
        val strokes = value.split('|')
        return strokes.isNotEmpty() && strokes.size <= 32 && strokes.all { stroke ->
            val points = stroke.split(';')
            points.size in 2..256 && points.all(point::matches)
        }
    }
}

@Dao
interface CustodyDao {
    @Insert suspend fun insertEvent(event: CustodyEvent)
    @Insert suspend fun insertActive(active: ActiveCustody)
    @Query("SELECT * FROM active_custody WHERE workspaceId = :workspace AND assetId = :asset LIMIT 1")
    suspend fun active(workspace: String, asset: String): ActiveCustody?
    @Query("SELECT * FROM active_custody WHERE workspaceId = :workspace ORDER BY assignedAt DESC")
    fun observeActive(workspace: String): Flow<List<ActiveCustody>>
    @Query("SELECT * FROM custody_events WHERE workspaceId = :workspace ORDER BY createdAt DESC, id DESC")
    fun observeEvents(workspace: String): Flow<List<CustodyEvent>>
    @Query("SELECT * FROM custody_events WHERE workspaceId = :workspace AND id = :id LIMIT 1")
    suspend fun event(workspace: String, id: String): CustodyEvent?
    @Query("DELETE FROM active_custody WHERE workspaceId = :workspace AND assetId = :asset AND assignmentEventId = :event")
    suspend fun finish(workspace: String, asset: String, event: String): Int
    @Query("SELECT COUNT(*) FROM active_custody WHERE workspaceId = :workspace AND personId = :person")
    suspend fun activeForPerson(workspace: String, person: String): Int
}

sealed interface CustodyResult {
    data class Saved(val event: CustodyEvent) : CustodyResult
    data object Invalid : CustodyResult
    data object PersonUnavailable : CustodyResult
    data object AssetUnavailable : CustodyResult
    data object AlreadyAssigned : CustodyResult
    data object Stale : CustodyResult
    data object WorkspaceChanged : CustodyResult
}

/**
 * Custody is intentionally local-only in this increment. The event and the active-assignment lock
 * commit in one inventory database transaction. No cloud mutation is enqueued or advertised.
 */
class CustodyRepository(
    private val db: AppDatabase,
    private val people: PeopleRepository,
    private val id: () -> String = { UUID.randomUUID().toString() }
) {
    fun active(scope: WorkspaceScope): Flow<List<ActiveCustody>> = db.custodyDao().observeActive(scope.id)
    fun history(scope: WorkspaceScope): Flow<List<CustodyEvent>> = db.custodyDao().observeEvents(scope.id)
    suspend fun activeForPerson(scope: WorkspaceScope, personId: String) =
        db.custodyDao().activeForPerson(scope.id, personId)

    suspend fun assign(
        scope: WorkspaceScope, assetId: String, expectedVersion: Long, personId: String,
        input: CustodyDraft, now: Long, isCurrent: () -> Boolean
    ): CustodyResult = CustodyWriteLock.lock {
        if (!isCurrent()) return@lock CustodyResult.WorkspaceChanged
        val person = people.get(scope, personId, isCurrent)
            ?.takeIf { !it.archived } ?: return@lock CustodyResult.PersonUnavailable
        val d = input.cleaned()
        if (!d.valid()) return@lock CustodyResult.Invalid
        db.withTransaction {
            if (!isCurrent()) return@withTransaction CustodyResult.WorkspaceChanged
            val row = db.assetDao().deviceRow(scope.id, assetId)
                ?: return@withTransaction CustodyResult.AssetUnavailable
            val asset = row.visible()
            if (asset.isArchived || asset.availability != AssetAvailability.AVAILABLE.storageKey)
                return@withTransaction CustodyResult.AssetUnavailable
            if (asset.version != expectedVersion) return@withTransaction CustodyResult.Stale
            if (db.custodyDao().active(scope.id, assetId) != null)
                return@withTransaction CustodyResult.AlreadyAssigned
            if (!isCurrent()) return@withTransaction CustodyResult.WorkspaceChanged
            val event = CustodyEvent(
                workspaceId = scope.id, id = id(), kind = CustodyEvent.ASSIGN,
                assetId = asset.id, assetTag = asset.assetTag, serialNumber = asset.serialNumber,
                personId = person.id, personName = person.name, employeeId = person.employeeId,
                condition = d.condition, notes = d.notes,
                custodianSignature = d.custodianSignature, issuerName = d.issuerName,
                issuerSignature = d.issuerSignature, createdAt = now
            )
            db.custodyDao().insertEvent(event)
            db.custodyDao().insertActive(ActiveCustody(scope.id, asset.id, event.id, person.id, now))
            CustodyResult.Saved(event)
        }
    }

    suspend fun returnAsset(
        scope: WorkspaceScope, assetId: String, assignmentEventId: String,
        input: CustodyDraft, now: Long, isCurrent: () -> Boolean
    ): CustodyResult = CustodyWriteLock.lock {
        val d = input.cleaned()
        if (!isCurrent()) return@lock CustodyResult.WorkspaceChanged
        if (!d.valid()) return@lock CustodyResult.Invalid
        db.withTransaction {
            if (!isCurrent()) return@withTransaction CustodyResult.WorkspaceChanged
            val active = db.custodyDao().active(scope.id, assetId)
                ?: return@withTransaction CustodyResult.AssetUnavailable
            if (active.assignmentEventId != assignmentEventId) return@withTransaction CustodyResult.Stale
            val assignment = db.custodyDao().event(scope.id, assignmentEventId)
                ?.takeIf { it.kind == CustodyEvent.ASSIGN && it.assetId == assetId }
                ?: return@withTransaction CustodyResult.Stale
            val asset = db.assetDao().deviceRow(scope.id, assetId)?.visible()
                ?: return@withTransaction CustodyResult.AssetUnavailable
            if (asset.isArchived) return@withTransaction CustodyResult.AssetUnavailable
            if (!isCurrent()) return@withTransaction CustodyResult.WorkspaceChanged
            val event = CustodyEvent(
                workspaceId = scope.id, id = id(), kind = CustodyEvent.RETURN,
                assetId = assignment.assetId, assetTag = asset.assetTag,
                serialNumber = asset.serialNumber, personId = assignment.personId,
                personName = assignment.personName, employeeId = assignment.employeeId,
                condition = d.condition, notes = d.notes,
                custodianSignature = d.custodianSignature, issuerName = d.issuerName,
                issuerSignature = d.issuerSignature, createdAt = now,
                assignmentEventId = assignment.id
            )
            if (db.custodyDao().finish(scope.id, assetId, assignment.id) != 1)
                return@withTransaction CustodyResult.Stale
            db.custodyDao().insertEvent(event)
            CustodyResult.Saved(event)
        }
    }
}

object CustodyWriteLock {
    private val mutex = kotlinx.coroutines.sync.Mutex()
    suspend fun <T> lock(block: suspend () -> T): T = mutex.withLock { block() }
}
