package com.example.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow

/**
 * License seats assigned to people (Trackora 1.x license assignments). Assigning or removing a
 * person moves the license's used-seat count in the same transaction, so assigned seats can never
 * exceed total seats and the count never drops below the number of named assignments.
 */
@Entity(
    tableName = "license_seats",
    primaryKeys = ["workspaceId", "licenseId", "personId"],
    indices = [Index(name = "index_license_seats_workspaceId_personId", value = ["workspaceId", "personId"])]
)
data class LicenseSeat(
    val workspaceId: String,
    val licenseId: String,
    val personId: String,
    val personName: String,
    val assignedAt: Long
)

sealed interface SeatResult {
    data class Saved(val license: SoftwareLicense) : SeatResult
    data object NoSeatsLeft : SeatResult
    data object AlreadyAssigned : SeatResult
    data object NotAssigned : SeatResult
    data object PersonUnavailable : SeatResult
    data object NotFound : SeatResult
    data object Stale : SeatResult
    data object WorkspaceChanged : SeatResult
}

@Dao
interface LicenseSeatDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(seat: LicenseSeat)

    @Query("DELETE FROM license_seats WHERE workspaceId = :workspace AND licenseId = :license AND personId = :person")
    suspend fun delete(workspace: String, license: String, person: String): Int

    @Query("SELECT COUNT(*) FROM license_seats WHERE workspaceId = :workspace AND licenseId = :license AND personId = :person")
    suspend fun exists(workspace: String, license: String, person: String): Int

    @Query("SELECT COUNT(*) FROM license_seats WHERE workspaceId = :workspace AND licenseId = :license")
    suspend fun count(workspace: String, license: String): Int

    @Query("UPDATE software_licenses SET usedSeats = :used, revision = revision + 1, updatedAt = :now WHERE workspaceId = :workspace AND id = :id AND revision = :revision AND archived = 0")
    suspend fun setUsed(workspace: String, id: String, revision: Long, used: Int, now: Long): Int

    @Query("SELECT * FROM license_seats WHERE workspaceId = :workspace ORDER BY personName COLLATE NOCASE, personId")
    fun observe(workspace: String): Flow<List<LicenseSeat>>
}

class LicenseSeatRepository(
    private val db: AppDatabase,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val dao get() = db.licenseSeatDao()
    fun seats(scope: WorkspaceScope): Flow<List<LicenseSeat>> = dao.observe(scope.id)

    suspend fun assign(scope: WorkspaceScope, licenseId: String, expectedRevision: Long, person: PersonRow,
        isCurrent: () -> Boolean): SeatResult = change(scope, licenseId, expectedRevision, isCurrent) { license ->
        if (person.workspaceId != scope.id || person.archived) return@change SeatResult.PersonUnavailable
        if (dao.exists(scope.id, licenseId, person.id) > 0) return@change SeatResult.AlreadyAssigned
        if (license.usedSeats >= license.totalSeats) return@change SeatResult.NoSeatsLeft
        dao.insert(LicenseSeat(scope.id, licenseId, person.id, person.name, maxOf(0L, clock())))
        license.usedSeats + 1
    }

    suspend fun unassign(scope: WorkspaceScope, licenseId: String, expectedRevision: Long, personId: String,
        isCurrent: () -> Boolean): SeatResult = change(scope, licenseId, expectedRevision, isCurrent) { license ->
        if (dao.delete(scope.id, licenseId, personId) != 1) return@change SeatResult.NotAssigned
        maxOf(0, license.usedSeats - 1)
    }

    private suspend fun change(scope: WorkspaceScope, licenseId: String, expectedRevision: Long, isCurrent: () -> Boolean,
        block: suspend (SoftwareLicense) -> Any): SeatResult = LicenseWriteLock.lock {
        if (!isCurrent()) return@lock SeatResult.WorkspaceChanged
        try {
            db.withTransaction {
                if (!isCurrent()) return@withTransaction SeatResult.WorkspaceChanged
                val license = db.licenseDao().license(scope.id, licenseId) ?: return@withTransaction SeatResult.NotFound
                if (license.archived) return@withTransaction SeatResult.NotFound
                if (license.revision != expectedRevision) return@withTransaction SeatResult.Stale
                val used = when (val r = block(license)) { is SeatResult -> throw Abort(r); else -> r as Int }
                val now = maxOf(0L, clock(), license.updatedAt)
                if (dao.setUsed(scope.id, licenseId, license.revision, used, now) != 1) throw Abort(SeatResult.Stale)
                if (!isCurrent()) throw Abort(SeatResult.WorkspaceChanged)
                SeatResult.Saved(license.copy(usedSeats = used, revision = license.revision + 1, updatedAt = now))
            }
        } catch (abort: Abort) { abort.result }
    }

    private class Abort(val result: SeatResult) : RuntimeException()
}
