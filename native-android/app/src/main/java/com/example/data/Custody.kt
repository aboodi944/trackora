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
    val assignmentEventId: String? = null,
    val batchId: String? = null,
    @ColumnInfo(defaultValue = "'Trackora'") val brandingName: String = CompanyBranding.DEFAULT_NAME,
    val brandingLogoPngBase64: String? = null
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

/** Minimal read-only snapshot for one asset's current custody. Missing assignment details stay null. */
data class AssetCurrentCustody(
    val workspaceId: String,
    val assetId: String,
    val assignmentEventId: String,
    val personName: String?,
    val employeeId: String?,
    val dueDate: String?
) {
    /** Only canonical, actual calendar days qualify for return status. */
    fun returnDays(today: String): Long? {
        val due = dueDate ?: return null
        if (due.isEmpty() || LicenseRules.normalizeDate(due) != due ||
            today.isEmpty() || LicenseRules.normalizeDate(today) != today) return null
        return LicenseRules.daysUntil(due, today)
    }
}

/** Small immutable event snapshot for the on-device asset history preview. */
data class AssetCustodyHistoryEvent(
    val workspaceId: String,
    val assetId: String,
    val id: String,
    val kind: String,
    val personName: String,
    val employeeId: String,
    val condition: String,
    val notes: String,
    val createdAt: Long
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
    // Match only the active lock's exact ASSIGN event, never a returned historical loan.
    // Keep the lock even if its details are incomplete; do not project signatures or logo data.
    @Query(
        """
        SELECT a.workspaceId, a.assetId, a.assignmentEventId, e.personName, e.employeeId, l.dueDate
        FROM active_custody a
        LEFT JOIN custody_events e ON e.workspaceId = a.workspaceId AND e.id = a.assignmentEventId
            AND e.assetId = a.assetId AND e.personId = a.personId AND e.kind = 'ASSIGN'
            AND NOT EXISTS (SELECT 1 FROM custody_events r WHERE r.workspaceId = e.workspaceId
                AND r.assignmentEventId = e.id AND r.assetId = e.assetId AND r.personId = e.personId
                AND r.kind = 'RETURN')
        LEFT JOIN custody_loans l ON l.workspaceId = e.workspaceId
            AND l.assignmentEventId = e.id AND l.assetId = e.assetId
        WHERE a.workspaceId = :workspace AND a.assetId = :asset
        """
    )
    fun observeAssetCurrentCustody(workspace: String, asset: String): Flow<List<AssetCurrentCustody>>

    // One extra row indicates truncation. Never read signature or branding-logo payloads here.
    @Query("""
        SELECT workspaceId, assetId, id, kind, personName, employeeId, condition, notes, createdAt
        FROM custody_events WHERE workspaceId = :workspace AND assetId = :asset
        ORDER BY createdAt DESC, id DESC LIMIT 21
    """)
    fun observeAssetCustodyHistory(workspace: String, asset: String): Flow<List<AssetCustodyHistoryEvent>>

    @Query("SELECT * FROM custody_events WHERE workspaceId = :workspace ORDER BY createdAt DESC, id DESC")
    fun observeEvents(workspace: String): Flow<List<CustodyEvent>>
    @Query("SELECT * FROM custody_events WHERE workspaceId = :workspace AND batchId = :batch ORDER BY assetId, id")
    suspend fun batch(workspace: String, batch: String): List<CustodyEvent>
    @Query("SELECT COUNT(*) FROM custody_events WHERE workspaceId = :workspace AND assetId = :asset")
    suspend fun eventCount(workspace: String, asset: String): Int
    @Query("SELECT * FROM custody_events WHERE workspaceId = :workspace AND id = :id LIMIT 1")
    suspend fun event(workspace: String, id: String): CustodyEvent?
    @Query("DELETE FROM active_custody WHERE workspaceId = :workspace AND assetId = :asset AND assignmentEventId = :event")
    suspend fun finish(workspace: String, asset: String, event: String): Int
    @Query("SELECT COUNT(*) FROM active_custody WHERE workspaceId = :workspace AND personId = :person")
    suspend fun activeForPerson(workspace: String, person: String): Int
}

/** Return conditions that mean the device needs repair (1.x "Damaged"; the field is free text in 2.0). */
object CustodyCondition {
    private val DAMAGED_LABELS = setOf("damaged", "تالف")
    fun isDamaged(condition: String): Boolean = condition.trim().lowercase() in DAMAGED_LABELS
}

sealed interface CustodyResult {
    data class Saved(val event: CustodyEvent) : CustodyResult
    data class SavedBatch(val events: List<CustodyEvent>) : CustodyResult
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
    suspend fun loadBatch(scope: WorkspaceScope, batchId: String, isCurrent: () -> Boolean): List<CustodyEvent>? {
        if (batchId.isBlank() || !isCurrent()) return null
        return db.withTransaction {
            if (!isCurrent()) return@withTransaction null
            db.custodyDao().batch(scope.id, batchId).takeIf { isCurrent() }
        }
    }
    suspend fun activeForPerson(scope: WorkspaceScope, personId: String) =
        db.custodyDao().activeForPerson(scope.id, personId)

    // Scope and revisions come from the explicitly reviewed selection, never from refreshed UI rows.
    data class HandoverSelection(val assetId: String, val expectedVersion: Long, val expectedCustodyRevision: Int? = null)
    data class ReturnSelection(val assetId: String, val assignmentEventId: String, val expectedVersion: Long? = null)

    companion object { const val MAX_BATCH = 25 }

    private class Abort(val result: CustodyResult) : RuntimeException()

    private fun saved(events: List<CustodyEvent>): CustodyResult =
        if (events.size == 1) CustodyResult.Saved(events.single()) else CustodyResult.SavedBatch(events)

    private suspend fun atomic(block: suspend () -> CustodyResult): CustodyResult =
        try { db.withTransaction { block() } } catch (e: Abort) { e.result }

    suspend fun assign(
        scope: WorkspaceScope, assetId: String, expectedVersion: Long, personId: String,
        input: CustodyDraft, now: Long, isCurrent: () -> Boolean
    ): CustodyResult = assignAssets(scope, listOf(HandoverSelection(assetId, expectedVersion)),
        personId, null, input, now, isCurrent)

    suspend fun assignAssets(
        scope: WorkspaceScope, selections: List<HandoverSelection>, personId: String,
        expectedPersonRevision: Long?, input: CustodyDraft, now: Long, isCurrent: () -> Boolean
    ): CustodyResult = CustodyWriteLock.lock {
        if (!isCurrent()) return@lock CustodyResult.WorkspaceChanged
        val selection = selections.toList()
        val d = input.cleaned()
        if (!d.valid() || selection.size !in 1..MAX_BATCH ||
            selection.map { it.assetId }.distinct().size != selection.size) return@lock CustodyResult.Invalid
        val person = people.get(scope, personId, isCurrent)
            ?: return@lock if (isCurrent()) CustodyResult.PersonUnavailable else CustodyResult.WorkspaceChanged
        if (person.archived) return@lock CustodyResult.PersonUnavailable
        if (expectedPersonRevision != null && person.revision != expectedPersonRevision)
            return@lock CustodyResult.Stale
        atomic {
            if (!isCurrent()) return@atomic CustodyResult.WorkspaceChanged
            val branding = db.brandingDao().current(scope.id)?.let {
                CompanyBrandingSnapshot(it.companyName, it.logoPngBase64)
            } ?: CompanyBrandingSnapshot()
            val events = mutableListOf<CustodyEvent>()
            val batchId = if (selection.size > 1) UUID.randomUUID().toString() else null
            for (item in selection) {
                val asset = db.assetDao().deviceRow(scope.id, item.assetId)?.visible()
                    ?: return@atomic CustodyResult.AssetUnavailable
                if (asset.isArchived || asset.availability != AssetAvailability.AVAILABLE.storageKey)
                    return@atomic CustodyResult.AssetUnavailable
                if (asset.version != item.expectedVersion ||
                    (item.expectedCustodyRevision != null && db.custodyDao().eventCount(scope.id, asset.id) != item.expectedCustodyRevision))
                    return@atomic CustodyResult.Stale
                if (db.custodyDao().active(scope.id, asset.id) != null)
                    return@atomic CustodyResult.AlreadyAssigned
                events += CustodyEvent(
                    workspaceId = scope.id, id = id(), kind = CustodyEvent.ASSIGN,
                    assetId = asset.id, assetTag = asset.assetTag, serialNumber = asset.serialNumber,
                    personId = person.id, personName = person.name, employeeId = person.employeeId,
                    condition = d.condition, notes = d.notes,
                    custodianSignature = d.custodianSignature, issuerName = d.issuerName,
                    issuerSignature = d.issuerSignature, createdAt = now, batchId = batchId,
                    brandingName = branding.companyName, brandingLogoPngBase64 = branding.logoPngBase64
                )
            }
            if (!isCurrent()) return@atomic CustodyResult.WorkspaceChanged
            for (event in events) {
                db.custodyDao().insertEvent(event)
                db.custodyDao().insertActive(ActiveCustody(scope.id, event.assetId, event.id, person.id, now))
            }
            // Throw inside Room to roll back all inserts if the workspace changed mid-write.
            if (!isCurrent()) throw Abort(CustodyResult.WorkspaceChanged)
            saved(events.toList())
        }
    }

    suspend fun returnAsset(
        scope: WorkspaceScope, assetId: String, assignmentEventId: String,
        input: CustodyDraft, now: Long, isCurrent: () -> Boolean
    ): CustodyResult = returnAssets(scope, listOf(ReturnSelection(assetId, assignmentEventId)),
        input, now, isCurrent)

    suspend fun returnAssets(
        scope: WorkspaceScope, selections: List<ReturnSelection>,
        input: CustodyDraft, now: Long, isCurrent: () -> Boolean
    ): CustodyResult = CustodyWriteLock.lock {
        val selection = selections.toList()
        val d = input.cleaned()
        if (!isCurrent()) return@lock CustodyResult.WorkspaceChanged
        if (!d.valid() || selection.size !in 1..MAX_BATCH ||
            selection.map { it.assetId }.distinct().size != selection.size ||
            selection.map { it.assignmentEventId }.distinct().size != selection.size) return@lock CustodyResult.Invalid
        // A damaged return must say what is wrong, like 1.x, and must not leave the device available.
        val damaged = CustodyCondition.isDamaged(d.condition)
        if (damaged && d.notes.isBlank()) return@lock CustodyResult.Invalid
        atomic {
            if (!isCurrent()) return@atomic CustodyResult.WorkspaceChanged
            val branding = db.brandingDao().current(scope.id)?.let {
                CompanyBrandingSnapshot(it.companyName, it.logoPngBase64)
            } ?: CompanyBrandingSnapshot()
            val events = mutableListOf<CustodyEvent>()
            val batchId = if (selection.size > 1) UUID.randomUUID().toString() else null
            var personId: String? = null
            val damagedDevices = mutableListOf<AssetEntity>()
            for (item in selection) {
                val active = db.custodyDao().active(scope.id, item.assetId)
                    ?: return@atomic CustodyResult.AssetUnavailable
                if (active.assignmentEventId != item.assignmentEventId) return@atomic CustodyResult.Stale
                val assignment = db.custodyDao().event(scope.id, item.assignmentEventId)
                    ?.takeIf { it.kind == CustodyEvent.ASSIGN && it.assetId == item.assetId && it.personId == active.personId }
                    ?: return@atomic CustodyResult.Stale
                if (personId != null && personId != assignment.personId) return@atomic CustodyResult.Invalid
                personId = assignment.personId
                val row = db.assetDao().deviceRow(scope.id, item.assetId)
                    ?: return@atomic CustodyResult.AssetUnavailable
                val asset = row.visible()
                if (asset.isArchived) return@atomic CustodyResult.AssetUnavailable
                if (damaged) damagedDevices += row.raw
                if (item.expectedVersion != null && asset.version != item.expectedVersion)
                    return@atomic CustodyResult.Stale
                events += CustodyEvent(
                    workspaceId = scope.id, id = id(), kind = CustodyEvent.RETURN,
                    assetId = assignment.assetId, assetTag = asset.assetTag,
                    serialNumber = asset.serialNumber, personId = assignment.personId,
                    personName = assignment.personName, employeeId = assignment.employeeId,
                    condition = d.condition, notes = d.notes,
                    custodianSignature = d.custodianSignature, issuerName = d.issuerName,
                    issuerSignature = d.issuerSignature, createdAt = now,
                    assignmentEventId = assignment.id, batchId = batchId,
                    brandingName = branding.companyName, brandingLogoPngBase64 = branding.logoPngBase64
                )
            }
            if (!isCurrent()) return@atomic CustodyResult.WorkspaceChanged
            for (event in events) {
                if (db.custodyDao().finish(scope.id, event.assetId, requireNotNull(event.assignmentEventId)) != 1)
                    throw Abort(CustodyResult.Stale)
                db.custodyDao().insertEvent(event)
            }
            if (!isCurrent()) throw Abort(CustodyResult.WorkspaceChanged)
            // Same transaction as the return: a damaged device goes to maintenance, like a repair.
            for (device in damagedDevices) {
                if (device.availability == AssetAvailability.MAINTENANCE.storageKey) continue
                db.moveAssetAvailability(scope, device, AssetAvailability.MAINTENANCE,
                    maxOf(now, device.updatedAt), id) ?: throw Abort(CustodyResult.Stale)
            }
            saved(events.toList())
        }
    }

}

object CustodyWriteLock {
    private val mutex = kotlinx.coroutines.sync.Mutex()
    suspend fun <T> lock(block: suspend () -> T): T = mutex.withLock { block() }
}
