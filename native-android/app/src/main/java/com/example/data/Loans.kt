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

/**
 * Equipment loans (Trackora 1.x Loans), rebuilt on top of signed custody.
 *
 * A loan is a return-by date attached to one active custody assignment. Handing the device over
 * and taking it back still happen only through the signed custody flow; a loan never changes the
 * asset or the custody lock. Once the assignment is returned the loan row stays as history and is
 * compared with the signed RETURN event to tell on-time from late returns.
 */
@Entity(
    tableName = "custody_loans",
    primaryKeys = ["workspaceId", "assignmentEventId"],
    indices = [Index(name = "index_custody_loans_workspaceId_dueDate", value = ["workspaceId", "dueDate"])]
)
data class CustodyLoan(
    val workspaceId: String,
    val assignmentEventId: String,
    val assetId: String,
    val assetTag: String,
    val personName: String,
    /** Inclusive local calendar day (yyyy-MM-dd) by which the device should be back. */
    val dueDate: String,
    /** The first return-by date that was agreed, kept for history. */
    val originalDueDate: String,
    val extensions: Int,
    val revision: Long,
    val createdAt: Long,
    val updatedAt: Long
) {
    companion object { const val MAX_EXTENSIONS = 20 }
}

enum class LoanStanding { OVERDUE, DUE_SOON, ON_TIME }

sealed interface LoanResult {
    data class Saved(val loan: CustodyLoan) : LoanResult
    data object Removed : LoanResult
    data object InvalidDate : LoanResult
    data object NotOnLoan : LoanResult
    data object TooManyExtensions : LoanResult
    data object NothingChanged : LoanResult
    data object Stale : LoanResult
    data object WorkspaceChanged : LoanResult
}

object LoanRules {
    const val DUE_SOON_DAYS = 3L

    /** Accepts Arabic-Indic digits; a return-by date must be today or later. */
    fun dueDate(raw: String, today: String): String? {
        val day = LicenseRules.normalizeDate(raw.trim()) ?: return null
        if (day.isEmpty() || day < today) return null
        return day
    }

    fun standing(loan: CustodyLoan, today: String): LoanStanding {
        val days = LicenseRules.daysUntil(loan.dueDate, today) ?: return LoanStanding.ON_TIME
        return when {
            days < 0 -> LoanStanding.OVERDUE
            days <= DUE_SOON_DAYS -> LoanStanding.DUE_SOON
            else -> LoanStanding.ON_TIME
        }
    }

    /** Adds whole calendar days to a yyyy-MM-dd date (no java.time: minSdk 24 without desugaring). */
    fun addDays(date: String, days: Int): String? {
        val match = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$").matchEntire(date) ?: return null
        val (y, m, d) = match.destructured
        val calendar = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC")).apply {
            clear(); set(y.toInt(), m.toInt() - 1, d.toInt()); add(java.util.Calendar.DAY_OF_MONTH, days)
        }
        return String.format(java.util.Locale.ROOT, "%04d-%02d-%02d", calendar.get(java.util.Calendar.YEAR),
            calendar.get(java.util.Calendar.MONTH) + 1, calendar.get(java.util.Calendar.DAY_OF_MONTH))
    }

    /** Days late for a returned loan (0 when returned on or before the due date). */
    fun daysLate(loan: CustodyLoan, returnedOn: String): Long =
        maxOf(0L, -(LicenseRules.daysUntil(loan.dueDate, returnedOn) ?: 0L))
}

@Dao
interface LoanDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(loan: CustodyLoan)

    @Query("SELECT * FROM custody_loans WHERE workspaceId = :workspace AND assignmentEventId = :assignment LIMIT 1")
    suspend fun loan(workspace: String, assignment: String): CustodyLoan?

    @Query(
        "UPDATE custody_loans SET dueDate = :due, extensions = :extensions, revision = revision + 1, " +
            "updatedAt = :now WHERE workspaceId = :workspace AND assignmentEventId = :assignment AND revision = :revision"
    )
    suspend fun update(workspace: String, assignment: String, revision: Long, due: String, extensions: Int, now: Long): Int

    @Query("DELETE FROM custody_loans WHERE workspaceId = :workspace AND assignmentEventId = :assignment AND revision = :revision")
    suspend fun delete(workspace: String, assignment: String, revision: Long): Int

    @Query("SELECT * FROM custody_loans WHERE workspaceId = :workspace ORDER BY dueDate, assetTag")
    fun observe(workspace: String): Flow<List<CustodyLoan>>

    @Query("SELECT * FROM active_custody WHERE workspaceId = :workspace AND assignmentEventId = :assignment LIMIT 1")
    suspend fun activeAssignment(workspace: String, assignment: String): ActiveCustody?
}

class LoanRepository(
    private val db: AppDatabase,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val today: () -> String = { LicenseRules.today() }
) {
    private val dao get() = db.loanDao()

    fun loans(scope: WorkspaceScope): Flow<List<CustodyLoan>> = dao.observe(scope.id)
    fun assignments(scope: WorkspaceScope): Flow<List<ActiveCustody>> = db.custodyDao().observeActive(scope.id)
    fun custodyEvents(scope: WorkspaceScope): Flow<List<CustodyEvent>> = db.custodyDao().observeEvents(scope.id)

    /**
     * Sets or moves the return-by date of an active assignment. [expectedRevision] is null for a new
     * loan. Moving the date later counts as an extension; moving it earlier does not.
     */
    suspend fun setDueDate(
        scope: WorkspaceScope,
        assignmentEventId: String,
        expectedRevision: Long?,
        rawDue: String,
        reason: String? = null,
        isCurrent: () -> Boolean
    ): LoanResult = LoanWriteLock.lock {
        if (!isCurrent()) return@lock LoanResult.WorkspaceChanged
        val due = LoanRules.dueDate(rawDue, today()) ?: return@lock LoanResult.InvalidDate
        try {
            db.withTransaction {
                if (!isCurrent()) return@withTransaction LoanResult.WorkspaceChanged
                val active = dao.activeAssignment(scope.id, assignmentEventId)
                    ?: return@withTransaction LoanResult.NotOnLoan
                val existing = dao.loan(scope.id, assignmentEventId)
                val now = maxOf(0L, clock())
                val result = if (existing == null) {
                    if (expectedRevision != null) return@withTransaction LoanResult.Stale
                    val event = db.custodyDao().event(scope.id, assignmentEventId)
                        ?: return@withTransaction LoanResult.NotOnLoan
                    val loan = CustodyLoan(
                        workspaceId = scope.id, assignmentEventId = assignmentEventId, assetId = active.assetId,
                        assetTag = event.assetTag, personName = event.personName, dueDate = due,
                        originalDueDate = due, extensions = 0, revision = 1, createdAt = now, updatedAt = now
                    )
                    dao.insert(loan)
                    LoanResult.Saved(loan)
                } else {
                    if (expectedRevision != existing.revision) return@withTransaction LoanResult.Stale
                    if (existing.dueDate == due) return@withTransaction LoanResult.NothingChanged
                    val extensions = existing.extensions + if (due > existing.dueDate) 1 else 0
                    if (extensions > CustodyLoan.MAX_EXTENSIONS) return@withTransaction LoanResult.TooManyExtensions
                    val stamp = maxOf(now, existing.updatedAt)
                    if (dao.update(scope.id, assignmentEventId, existing.revision, due, extensions, stamp) != 1)
                        return@withTransaction LoanResult.Stale
                    if (reason != null && due > existing.dueDate) {
                        val seq = db.loanExtensionDao().lastSeq(scope.id, assignmentEventId) + 1
                        db.loanExtensionDao().insert(CustodyLoanExtension(
                            workspaceId = scope.id, assignmentEventId = assignmentEventId, seq = seq,
                            fromDate = existing.dueDate, toDate = due,
                            reason = reason.trim().take(CustodyLoanExtension.MAX_REASON_LENGTH),
                            createdAt = stamp))
                    }
                    LoanResult.Saved(existing.copy(dueDate = due, extensions = extensions,
                        revision = existing.revision + 1, updatedAt = stamp))
                }
                if (!isCurrent()) throw Abort(LoanResult.WorkspaceChanged)
                result
            }
        } catch (abort: Abort) {
            abort.result
        }
    }

    /** Removes the return-by date while the device is still out; history of returned loans is kept. */
    suspend fun clearDueDate(
        scope: WorkspaceScope,
        assignmentEventId: String,
        expectedRevision: Long,
        isCurrent: () -> Boolean
    ): LoanResult = LoanWriteLock.lock {
        if (!isCurrent()) return@lock LoanResult.WorkspaceChanged
        try {
            db.withTransaction {
                if (!isCurrent()) return@withTransaction LoanResult.WorkspaceChanged
                dao.activeAssignment(scope.id, assignmentEventId) ?: return@withTransaction LoanResult.NotOnLoan
                if (dao.delete(scope.id, assignmentEventId, expectedRevision) != 1) return@withTransaction LoanResult.Stale
                if (!isCurrent()) throw Abort(LoanResult.WorkspaceChanged)
                LoanResult.Removed
            }
        } catch (abort: Abort) {
            abort.result
        }
    }

    private class Abort(val result: LoanResult) : RuntimeException()
}

object LoanWriteLock {
    private val mutex = Mutex()
    suspend fun <T> lock(block: suspend () -> T): T = mutex.withLock { block() }
}
