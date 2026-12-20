package com.example.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.math.BigDecimal
import java.util.UUID

/**
 * Repair and maintenance tickets (Trackora 1.x "Repairs & RMA"), rebuilt as 2.0-only local
 * records. A ticket is mutable only through exact-revision updates; every change also appends an
 * immutable [RepairEvent] so the activity log can never be rewritten. Opening or updating a ticket
 * may move the asset between AVAILABLE and MAINTENANCE through the normal versioned asset update
 * and ASSET outbox mutation in the same Room transaction. Tickets themselves are not cloud-synced.
 */
@Entity(
    tableName = "repair_tickets",
    primaryKeys = ["workspaceId", "id"],
    indices = [
        Index(name = "index_repair_tickets_workspaceId_assetId_createdAt", value = ["workspaceId", "assetId", "createdAt"]),
        Index(name = "index_repair_tickets_workspaceId_status_updatedAt", value = ["workspaceId", "status", "updatedAt"])
    ]
)
data class RepairTicket(
    val workspaceId: String,
    val id: String,
    val assetId: String,
    val assetTag: String,
    val serialNumber: String,
    val issue: String,
    val technician: String,
    /** Total cost in thousandths (3 decimals, e.g. KWD fils). Never negative. */
    val costMilli: Long,
    val status: String,
    /** True when recorded with "Log completed work": it never changed the asset status. */
    val loggedComplete: Boolean,
    val revision: Long,
    val createdAt: Long,
    val updatedAt: Long,
    val resolvedAt: Long?
) {
    val repairStatus: RepairStatus get() = RepairStatus.fromKey(status)
    val isActive: Boolean get() = repairStatus != RepairStatus.RESOLVED

    companion object {
        const val MAX_PER_ASSET = 100
    }
}

@Entity(
    tableName = "repair_events",
    primaryKeys = ["workspaceId", "id"],
    indices = [
        Index(name = "index_repair_events_workspaceId_ticketId_createdAt", value = ["workspaceId", "ticketId", "createdAt"])
    ]
)
data class RepairEvent(
    val workspaceId: String,
    val id: String,
    val ticketId: String,
    val assetId: String,
    val status: String,
    val technician: String,
    val costMilli: Long,
    val note: String,
    val createdAt: Long
) {
    val repairStatus: RepairStatus get() = RepairStatus.fromKey(status)
}

enum class RepairStatus(val key: String) {
    OPEN("OPEN"), IN_PROGRESS("IN_PROGRESS"), RESOLVED("RESOLVED");

    companion object {
        fun fromKey(key: String): RepairStatus = entries.firstOrNull { it.key == key } ?: OPEN
    }
}

/** Raw form input; validated and normalized by [RepairRules]. */
data class RepairInput(
    val issue: String = "",
    val technician: String = "",
    val cost: String = "",
    val status: RepairStatus = RepairStatus.OPEN,
    val note: String = "",
    val releaseToStock: Boolean = false
)

sealed interface RepairResult {
    data class Saved(val ticket: RepairTicket, val asset: AssetEntity?) : RepairResult
    data object IssueRequired : RepairResult
    data object TechnicianRequired : RepairResult
    data object NoteRequired : RepairResult
    data object InvalidCost : RepairResult
    data object InvalidStatus : RepairResult
    data object TooLong : RepairResult
    data object NothingChanged : RepairResult
    /** The device must be back in stock (available or under maintenance, no custody). */
    data object AssetNotEligible : RepairResult
    data object AlreadyOpen : RepairResult
    data object HistoryFull : RepairResult
    data object NotFound : RepairResult
    data object Stale : RepairResult
    data object WorkspaceChanged : RepairResult
}

object RepairRules {
    const val ISSUE_MAX = 300
    const val TECHNICIAN_MAX = 120
    const val NOTE_MAX = 1000
    private val COST = Regex("^\\d{1,10}(?:\\.\\d{1,3})?$")

    /** Accepts Western or Arabic-Indic digits and `.`, `,` or `٫` as the decimal mark. */
    fun parseCostMilli(raw: String): Long? {
        val western = buildString {
            raw.trim().forEach { c ->
                append(
                    when (c) {
                        in '٠'..'٩' -> '0' + (c - '٠')
                        in '۰'..'۹' -> '0' + (c - '۰')
                        '٫', ',' -> '.'
                        else -> c
                    }
                )
            }
        }
        if (western.isEmpty()) return 0L
        if (!COST.matches(western)) return null
        return BigDecimal(western).movePointRight(3).longValueExact()
    }

    fun formatCost(milli: Long): String =
        BigDecimal.valueOf(milli, 3).stripTrailingZeros().let {
            if (it.scale() < 0) it.setScale(0) else it
        }.toPlainString()

    fun eligible(asset: AssetEntity, custody: ActiveCustody?): Boolean =
        !asset.isArchived && custody == null && (
            asset.availability == AssetAvailability.AVAILABLE.storageKey ||
                asset.availability == AssetAvailability.MAINTENANCE.storageKey
            )

    internal fun clean(value: String) = value.trim()

    internal fun invalidText(vararg values: Pair<String, Int>): Boolean =
        values.any { (text, max) -> text.length > max || text.any { it.isISOControl() && it != '\n' } }
}

@Dao
interface RepairDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTicket(ticket: RepairTicket)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertEvent(event: RepairEvent)

    @Query("SELECT * FROM repair_tickets WHERE workspaceId = :workspace AND id = :id LIMIT 1")
    suspend fun ticket(workspace: String, id: String): RepairTicket?

    @Query("""UPDATE repair_tickets SET technician = :technician, costMilli = :costMilli,
        status = :status, revision = revision + 1, updatedAt = :updatedAt, resolvedAt = :resolvedAt
        WHERE workspaceId = :workspace AND id = :id AND revision = :expectedRevision AND status != 'RESOLVED'""")
    suspend fun updateTicket(
        workspace: String, id: String, expectedRevision: Long, technician: String,
        costMilli: Long, status: String, updatedAt: Long, resolvedAt: Long?
    ): Int

    @Query("SELECT * FROM repair_tickets WHERE workspaceId = :workspace AND assetId = :asset ORDER BY createdAt DESC, id DESC")
    fun observeForAsset(workspace: String, asset: String): Flow<List<RepairTicket>>

    @Query("SELECT * FROM repair_tickets WHERE workspaceId = :workspace ORDER BY updatedAt DESC, id DESC")
    fun observeAll(workspace: String): Flow<List<RepairTicket>>

    @Query("SELECT COUNT(*) FROM repair_tickets WHERE workspaceId = :workspace AND assetId = :asset")
    suspend fun countForAsset(workspace: String, asset: String): Int

    @Query("SELECT COUNT(*) FROM repair_tickets WHERE workspaceId = :workspace AND assetId = :asset AND status != 'RESOLVED'")
    suspend fun activeForAsset(workspace: String, asset: String): Int

    @Query("SELECT * FROM repair_events WHERE workspaceId = :workspace AND ticketId = :ticket ORDER BY createdAt, id")
    suspend fun events(workspace: String, ticket: String): List<RepairEvent>
}

class RepairRepository(
    private val db: AppDatabase,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val id: () -> String = { UUID.randomUUID().toString() }
) {
    private val dao get() = db.repairDao()
    private class Abort(val result: RepairResult) : RuntimeException()

    fun ticketsForAsset(scope: WorkspaceScope, assetId: String): Flow<List<RepairTicket>> =
        dao.observeForAsset(scope.id, assetId)

    fun allTickets(scope: WorkspaceScope): Flow<List<RepairTicket>> = dao.observeAll(scope.id)

    suspend fun activity(scope: WorkspaceScope, ticketId: String, isCurrent: () -> Boolean): List<RepairEvent>? {
        if (!isCurrent()) return null
        return db.withTransaction {
            if (!isCurrent()) return@withTransaction null
            dao.events(scope.id, ticketId).takeIf { rows ->
                isCurrent() && rows.all { it.workspaceId == scope.id && it.ticketId == ticketId }
            }
        }
    }

    /**
     * Opens a new ticket (OPEN or IN_PROGRESS) and marks the device under maintenance, or with
     * [logCompleted] records past, already-resolved work without touching the asset status.
     */
    suspend fun create(
        scope: WorkspaceScope,
        assetId: String,
        expectedAssetVersion: Long,
        input: RepairInput,
        logCompleted: Boolean,
        isCurrent: () -> Boolean
    ): RepairResult = RepairWriteLock.lock {
        if (!isCurrent()) return@lock RepairResult.WorkspaceChanged
        val issue = RepairRules.clean(input.issue)
        val technician = RepairRules.clean(input.technician)
        val note = RepairRules.clean(input.note)
        if (issue.isEmpty()) return@lock RepairResult.IssueRequired
        if (RepairRules.invalidText(issue to RepairRules.ISSUE_MAX, technician to RepairRules.TECHNICIAN_MAX,
                note to RepairRules.NOTE_MAX)) return@lock RepairResult.TooLong
        val status = if (logCompleted) RepairStatus.RESOLVED else input.status
        if (!logCompleted && status == RepairStatus.RESOLVED) return@lock RepairResult.InvalidStatus
        if (status == RepairStatus.IN_PROGRESS && technician.isEmpty()) return@lock RepairResult.TechnicianRequired
        val cost = RepairRules.parseCostMilli(input.cost) ?: return@lock RepairResult.InvalidCost
        try {
            db.withTransaction {
                if (!isCurrent()) return@withTransaction RepairResult.WorkspaceChanged
                val row = db.assetDao().deviceRow(scope.id, assetId) ?: return@withTransaction RepairResult.NotFound
                val raw = row.raw
                val visible = row.visible()
                if (raw.isArchived || visible.isArchived) return@withTransaction RepairResult.AssetNotEligible
                if (raw.version != expectedAssetVersion || visible.version != expectedAssetVersion)
                    return@withTransaction RepairResult.Stale
                if (dao.countForAsset(scope.id, assetId) >= RepairTicket.MAX_PER_ASSET)
                    return@withTransaction RepairResult.HistoryFull
                var savedAsset: AssetEntity? = null
                val now = maxOf(0L, clock(), raw.createdAt, raw.updatedAt)
                if (!logCompleted) {
                    if (!RepairRules.eligible(visible, db.assetDao().localCustody(scope.id, assetId)))
                        return@withTransaction RepairResult.AssetNotEligible
                    if (dao.activeForAsset(scope.id, assetId) > 0) return@withTransaction RepairResult.AlreadyOpen
                    if (raw.availability != AssetAvailability.MAINTENANCE.storageKey) {
                        savedAsset = moveAsset(scope, raw, AssetAvailability.MAINTENANCE, now)
                            ?: return@withTransaction RepairResult.Stale
                    }
                }
                val ticket = RepairTicket(
                    workspaceId = scope.id, id = id(), assetId = raw.id, assetTag = raw.assetTag,
                    serialNumber = raw.serialNumber, issue = issue, technician = technician,
                    costMilli = cost, status = status.key, loggedComplete = logCompleted,
                    revision = 1, createdAt = now, updatedAt = now,
                    resolvedAt = if (status == RepairStatus.RESOLVED) now else null
                )
                dao.insertTicket(ticket)
                dao.insertEvent(RepairEvent(scope.id, id(), ticket.id, raw.id, status.key, technician, cost, note, now))
                if (!isCurrent()) throw Abort(RepairResult.WorkspaceChanged)
                RepairResult.Saved(ticket, savedAsset)
            }
        } catch (abort: Abort) {
            abort.result
        }
    }

    /**
     * Updates an active ticket. IN_PROGRESS cannot go back to OPEN; resolving requires a note.
     * The device returns to stock only when resolved with [RepairInput.releaseToStock] and no other
     * ticket for it is still active; otherwise it stays (or is put) under maintenance.
     */
    suspend fun update(
        scope: WorkspaceScope,
        ticketId: String,
        expectedRevision: Long,
        expectedAssetVersion: Long,
        input: RepairInput,
        isCurrent: () -> Boolean
    ): RepairResult = RepairWriteLock.lock {
        if (!isCurrent()) return@lock RepairResult.WorkspaceChanged
        val technician = RepairRules.clean(input.technician)
        val note = RepairRules.clean(input.note)
        if (RepairRules.invalidText(technician to RepairRules.TECHNICIAN_MAX, note to RepairRules.NOTE_MAX))
            return@lock RepairResult.TooLong
        val cost = RepairRules.parseCostMilli(input.cost) ?: return@lock RepairResult.InvalidCost
        try {
            db.withTransaction {
                if (!isCurrent()) return@withTransaction RepairResult.WorkspaceChanged
                val current = dao.ticket(scope.id, ticketId) ?: return@withTransaction RepairResult.NotFound
                if (current.revision != expectedRevision || !current.isActive) return@withTransaction RepairResult.Stale
                if (current.repairStatus == RepairStatus.IN_PROGRESS && input.status == RepairStatus.OPEN)
                    return@withTransaction RepairResult.InvalidStatus
                if (input.status == RepairStatus.IN_PROGRESS && technician.isEmpty())
                    return@withTransaction RepairResult.TechnicianRequired
                if (input.status == RepairStatus.RESOLVED && note.isEmpty())
                    return@withTransaction RepairResult.NoteRequired
                if (current.technician == technician && current.costMilli == cost &&
                    current.repairStatus == input.status && note.isEmpty())
                    return@withTransaction RepairResult.NothingChanged
                val row = db.assetDao().deviceRow(scope.id, current.assetId) ?: return@withTransaction RepairResult.NotFound
                val raw = row.raw
                val visible = row.visible()
                if (raw.version != expectedAssetVersion || visible.version != expectedAssetVersion)
                    return@withTransaction RepairResult.Stale
                if (!RepairRules.eligible(visible, db.assetDao().localCustody(scope.id, current.assetId)))
                    return@withTransaction RepairResult.AssetNotEligible
                val now = maxOf(0L, clock(), current.updatedAt, raw.updatedAt)
                val resolved = input.status == RepairStatus.RESOLVED
                val resolvedAt = if (resolved) now else null
                if (dao.updateTicket(scope.id, ticketId, expectedRevision, technician, cost,
                        input.status.key, now, resolvedAt) != 1) return@withTransaction RepairResult.Stale
                dao.insertEvent(RepairEvent(scope.id, id(), ticketId, current.assetId, input.status.key,
                    technician, cost, note, now))
                val othersActive = dao.activeForAsset(scope.id, current.assetId) > 0
                val target = if (resolved && input.releaseToStock && !othersActive)
                    AssetAvailability.AVAILABLE else AssetAvailability.MAINTENANCE
                val savedAsset = if (raw.availability != target.storageKey) {
                    moveAsset(scope, raw, target, now) ?: throw Abort(RepairResult.Stale)
                } else null
                val saved = current.copy(technician = technician, costMilli = cost, status = input.status.key,
                    revision = current.revision + 1, updatedAt = now, resolvedAt = resolvedAt)
                if (!isCurrent()) throw Abort(RepairResult.WorkspaceChanged)
                RepairResult.Saved(saved, savedAsset)
            }
        } catch (abort: Abort) {
            abort.result
        }
    }

    private suspend fun moveAsset(
        scope: WorkspaceScope,
        raw: AssetEntity,
        target: AssetAvailability,
        now: Long
    ): AssetEntity? {
        val candidate = raw.copy(availability = target.storageKey, version = raw.version + 1, updatedAt = now)
        val changed = db.assetDao().updateAssetIfVersionMatches(
            id = raw.id, workspaceId = scope.id, expectedVersion = raw.version,
            newVersion = candidate.version, assetTag = raw.assetTag,
            normalizedTag = raw.normalizedTag, manufacturer = raw.manufacturer,
            model = raw.model, serialNumber = raw.serialNumber, location = raw.location,
            category = raw.category, availability = target.storageKey, updatedAt = now
        )
        if (changed != 1) return null
        db.assetDao().insertMutation(SyncMutationEntity(
            mutationId = id(), workspaceId = scope.id, entityId = raw.id,
            operation = SyncMutationEntity.OP_UPDATE, baseVersion = raw.version,
            targetVersion = candidate.version, payloadJson = assetPayload(candidate),
            status = SyncMutationEntity.STATUS_PENDING, createdAt = now
        ))
        return candidate
    }

    private fun assetPayload(asset: AssetEntity): String = JSONObject().apply {
        put("id", asset.id); put("workspaceId", asset.workspaceId); put("assetTag", asset.assetTag)
        put("normalizedTag", asset.normalizedTag); put("manufacturer", asset.manufacturer)
        put("model", asset.model); put("serialNumber", asset.serialNumber); put("location", asset.location)
        put("category", asset.category); put("availability", asset.availability)
        put("isArchived", asset.isArchived); put("archivedAt", asset.archivedAt ?: JSONObject.NULL)
        put("version", asset.version); put("createdAt", asset.createdAt); put("updatedAt", asset.updatedAt)
    }.toString()
}

object RepairWriteLock {
    private val mutex = Mutex()
    suspend fun <T> lock(block: suspend () -> T): T = mutex.withLock { block() }
}
