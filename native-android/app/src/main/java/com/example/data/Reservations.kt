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
import java.util.UUID

/**
 * Equipment reservations (Trackora 1.x Reservations), rebuilt as 2.0-only local records.
 * Dates are inclusive local calendar days (yyyy-MM-dd); a return occupies the whole day.
 * A booking never changes the asset itself. It is marked handed over only once the device is
 * actually in signed custody inside the booking window.
 */
@Entity(
    tableName = "asset_reservations",
    primaryKeys = ["workspaceId", "id"],
    indices = [
        Index(name = "index_asset_reservations_workspaceId_assetId_pickupDate", value = ["workspaceId", "assetId", "pickupDate"]),
        Index(name = "index_asset_reservations_workspaceId_state_pickupDate", value = ["workspaceId", "state", "pickupDate"])
    ]
)
data class AssetReservation(
    val workspaceId: String,
    val id: String,
    val assetId: String,
    val assetTag: String,
    val serialNumber: String,
    val kind: String,
    val recipient: String,
    val pickupDate: String,
    val dueDate: String,
    val state: String,
    val revision: Long,
    val createdAt: Long,
    val updatedAt: Long
) {
    val reservationKind: ReservationKind get() = ReservationKind.fromKey(kind)
    val reservationState: ReservationState get() = ReservationState.fromKey(state)

    /** Booked and not yet past its return day. */
    fun isUpcoming(today: String) = reservationState == ReservationState.BOOKED && dueDate >= today
    fun pickupOpen(today: String) = isUpcoming(today) && pickupDate <= today

    companion object {
        const val MAX_PER_ASSET = 250
    }
}

enum class ReservationKind(val key: String) {
    EMPLOYEE("EMPLOYEE"), DEPARTMENT("DEPARTMENT");

    companion object {
        fun fromKey(key: String) = entries.firstOrNull { it.key == key } ?: EMPLOYEE
    }
}

enum class ReservationState(val key: String) {
    BOOKED("BOOKED"), CANCELLED("CANCELLED"), ISSUED("ISSUED");

    companion object {
        fun fromKey(key: String) = entries.firstOrNull { it.key == key } ?: BOOKED
    }
}

sealed interface ReservationResult {
    data class Saved(val reservation: AssetReservation) : ReservationResult
    data object RecipientRequired : ReservationResult
    data object TooLong : ReservationResult
    data object InvalidDates : ReservationResult
    data class Conflict(val existing: AssetReservation) : ReservationResult
    /** Device must be available, not archived, with no custody and no active repair. */
    data object AssetUnavailable : ReservationResult
    /** Handover requires the device to be in custody within the booking window. */
    data object NotHandedOver : ReservationResult
    data object HistoryFull : ReservationResult
    data object NotFound : ReservationResult
    data object Stale : ReservationResult
    data object WorkspaceChanged : ReservationResult
}

object ReservationRules {
    const val RECIPIENT_MAX = 80

    /** Validates an inclusive range starting today or later; returns canonical dates or null. */
    fun dates(pickup: String, due: String, today: String): Pair<String, String>? {
        val start = LicenseRules.normalizeDate(pickup)?.takeIf { it.isNotEmpty() } ?: return null
        val end = LicenseRules.normalizeDate(due)?.takeIf { it.isNotEmpty() } ?: return null
        if (start < today || end < start) return null
        return start to end
    }

    /** First booked reservation whose inclusive range touches [start]..[end], ignoring [except]. */
    fun overlap(rows: List<AssetReservation>, start: String, end: String, except: String? = null): AssetReservation? =
        rows.filter { it.reservationState == ReservationState.BOOKED && it.id != except && it.dueDate >= start && it.pickupDate <= end }
            .minByOrNull { it.pickupDate }
}

@Dao
interface ReservationDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(reservation: AssetReservation)

    @Query("SELECT * FROM asset_reservations WHERE workspaceId = :workspace AND id = :id LIMIT 1")
    suspend fun reservation(workspace: String, id: String): AssetReservation?

    @Query("SELECT * FROM asset_reservations WHERE workspaceId = :workspace AND assetId = :asset")
    suspend fun forAsset(workspace: String, asset: String): List<AssetReservation>

    @Query("SELECT COUNT(*) FROM asset_reservations WHERE workspaceId = :workspace AND assetId = :asset")
    suspend fun countForAsset(workspace: String, asset: String): Int

    @Query("""UPDATE asset_reservations SET pickupDate = :pickup, dueDate = :due, state = :state,
        revision = revision + 1, updatedAt = :updatedAt
        WHERE workspaceId = :workspace AND id = :id AND revision = :expectedRevision AND state = 'BOOKED'""")
    suspend fun update(
        workspace: String, id: String, expectedRevision: Long, pickup: String, due: String, state: String, updatedAt: Long
    ): Int

    @Query("SELECT * FROM asset_reservations WHERE workspaceId = :workspace ORDER BY pickupDate, id")
    fun observe(workspace: String): Flow<List<AssetReservation>>

    @Query("SELECT COUNT(*) FROM repair_tickets WHERE workspaceId = :workspace AND assetId = :asset AND status != 'RESOLVED'")
    suspend fun activeRepairs(workspace: String, asset: String): Int
}

class ReservationRepository(
    private val db: AppDatabase,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val today: () -> String = { LicenseRules.today() },
    private val id: () -> String = { UUID.randomUUID().toString() }
) {
    private val dao get() = db.reservationDao()
    private class Abort(val result: ReservationResult) : RuntimeException()

    fun reservations(scope: WorkspaceScope): Flow<List<AssetReservation>> = dao.observe(scope.id)

    private suspend fun reservable(scope: WorkspaceScope, assetId: String): AssetEntity? {
        val row = db.assetDao().deviceRow(scope.id, assetId) ?: return null
        val visible = row.visible()
        if (row.raw.isArchived || visible.isArchived ||
            visible.availability != AssetAvailability.AVAILABLE.storageKey) return null
        if (db.assetDao().localCustody(scope.id, assetId) != null) return null
        if (dao.activeRepairs(scope.id, assetId) > 0) return null
        return row.raw
    }

    suspend fun create(
        scope: WorkspaceScope,
        assetId: String,
        kind: ReservationKind,
        recipient: String,
        pickup: String,
        due: String,
        isCurrent: () -> Boolean
    ): ReservationResult = ReservationWriteLock.lock {
        if (!isCurrent()) return@lock ReservationResult.WorkspaceChanged
        val name = recipient.trim()
        if (name.isEmpty()) return@lock ReservationResult.RecipientRequired
        if (name.length > ReservationRules.RECIPIENT_MAX || name.any(Char::isISOControl))
            return@lock ReservationResult.TooLong
        val range = ReservationRules.dates(pickup, due, today()) ?: return@lock ReservationResult.InvalidDates
        try {
            db.withTransaction {
                if (!isCurrent()) return@withTransaction ReservationResult.WorkspaceChanged
                if (db.assetDao().deviceRow(scope.id, assetId) == null) return@withTransaction ReservationResult.NotFound
                val asset = reservable(scope, assetId) ?: return@withTransaction ReservationResult.AssetUnavailable
                if (dao.countForAsset(scope.id, assetId) >= AssetReservation.MAX_PER_ASSET)
                    return@withTransaction ReservationResult.HistoryFull
                ReservationRules.overlap(dao.forAsset(scope.id, assetId), range.first, range.second)?.let {
                    return@withTransaction ReservationResult.Conflict(it)
                }
                val now = maxOf(0L, clock())
                val row = AssetReservation(
                    workspaceId = scope.id, id = id(), assetId = asset.id, assetTag = asset.assetTag,
                    serialNumber = asset.serialNumber, kind = kind.key, recipient = name,
                    pickupDate = range.first, dueDate = range.second, state = ReservationState.BOOKED.key,
                    revision = 1, createdAt = now, updatedAt = now
                )
                dao.insert(row)
                if (!isCurrent()) throw Abort(ReservationResult.WorkspaceChanged)
                ReservationResult.Saved(row)
            }
        } catch (abort: Abort) {
            abort.result
        }
    }

    suspend fun reschedule(
        scope: WorkspaceScope,
        reservationId: String,
        expectedRevision: Long,
        pickup: String,
        due: String,
        isCurrent: () -> Boolean
    ): ReservationResult = ReservationWriteLock.lock {
        if (!isCurrent()) return@lock ReservationResult.WorkspaceChanged
        val range = ReservationRules.dates(pickup, due, today()) ?: return@lock ReservationResult.InvalidDates
        change(scope, reservationId, expectedRevision, isCurrent) { current ->
            reservable(scope, current.assetId) ?: return@change ReservationResult.AssetUnavailable
            ReservationRules.overlap(dao.forAsset(scope.id, current.assetId), range.first, range.second, current.id)?.let {
                return@change ReservationResult.Conflict(it)
            }
            current.copy(pickupDate = range.first, dueDate = range.second)
        }
    }

    suspend fun cancel(
        scope: WorkspaceScope,
        reservationId: String,
        expectedRevision: Long,
        isCurrent: () -> Boolean
    ): ReservationResult = ReservationWriteLock.lock {
        if (!isCurrent()) return@lock ReservationResult.WorkspaceChanged
        change(scope, reservationId, expectedRevision, isCurrent) { it.copy(state = ReservationState.CANCELLED.key) }
    }

    /** Marks a booking handed over once the device is in custody during the booking window. */
    suspend fun markHandedOver(
        scope: WorkspaceScope,
        reservationId: String,
        expectedRevision: Long,
        isCurrent: () -> Boolean
    ): ReservationResult = ReservationWriteLock.lock {
        if (!isCurrent()) return@lock ReservationResult.WorkspaceChanged
        val day = today()
        change(scope, reservationId, expectedRevision, isCurrent) { current ->
            if (!current.pickupOpen(day)) return@change ReservationResult.NotHandedOver
            if (db.assetDao().localCustody(scope.id, current.assetId) == null) return@change ReservationResult.NotHandedOver
            current.copy(state = ReservationState.ISSUED.key)
        }
    }

    private suspend fun change(
        scope: WorkspaceScope,
        reservationId: String,
        expectedRevision: Long,
        isCurrent: () -> Boolean,
        next: suspend (AssetReservation) -> Any
    ): ReservationResult = try {
        db.withTransaction {
            if (!isCurrent()) return@withTransaction ReservationResult.WorkspaceChanged
            val current = dao.reservation(scope.id, reservationId) ?: return@withTransaction ReservationResult.NotFound
            if (current.revision != expectedRevision || current.reservationState != ReservationState.BOOKED)
                return@withTransaction ReservationResult.Stale
            val candidate = when (val result = next(current)) {
                is ReservationResult -> return@withTransaction result
                else -> result as AssetReservation
            }
            val now = maxOf(0L, clock(), current.updatedAt)
            if (dao.update(scope.id, reservationId, expectedRevision, candidate.pickupDate, candidate.dueDate,
                    candidate.state, now) != 1) return@withTransaction ReservationResult.Stale
            val saved = candidate.copy(revision = current.revision + 1, updatedAt = now)
            if (!isCurrent()) throw Abort(ReservationResult.WorkspaceChanged)
            ReservationResult.Saved(saved)
        }
    } catch (abort: Abort) {
        abort.result
    }
}

object ReservationWriteLock {
    private val mutex = Mutex()
    suspend fun <T> lock(block: suspend () -> T): T = mutex.withLock { block() }
}
