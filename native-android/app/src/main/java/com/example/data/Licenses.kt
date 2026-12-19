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
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Software licenses and contracts (Trackora 1.x Licenses tab), rebuilt as 2.0-only local records.
 * Rows change only at the exact revision. License keys are deliberately not stored until a
 * protected storage design exists; legacy 1.x license records are never read.
 */
@Entity(
    tableName = "software_licenses",
    primaryKeys = ["workspaceId", "id"],
    indices = [
        Index(name = "index_software_licenses_workspaceId_archived_name", value = ["workspaceId", "archived", "name"])
    ]
)
data class SoftwareLicense(
    val workspaceId: String,
    val id: String,
    val name: String,
    val vendor: String,
    val category: String,
    val totalSeats: Int,
    val usedSeats: Int,
    /** Annual cost in thousandths (3 decimals). */
    val annualCostMilli: Long,
    /** ISO yyyy-MM-dd, or empty when no renewal date is set. */
    val renewalDate: String,
    val notes: String,
    val archived: Boolean,
    val revision: Long,
    val createdAt: Long,
    val updatedAt: Long
) {
    val licenseCategory: LicenseCategory get() = LicenseCategory.fromKey(category)
}

/** The original 1.x contract categories. */
enum class LicenseCategory(val key: String) {
    PRODUCTIVITY("PRODUCTIVITY"), SECURITY("SECURITY"), DEVOPS("DEVOPS"),
    DESIGN("DESIGN"), INFRASTRUCTURE("INFRASTRUCTURE");

    companion object {
        fun fromKey(key: String): LicenseCategory = entries.firstOrNull { it.key == key } ?: PRODUCTIVITY
    }
}

enum class RenewalState { NONE, OK, DUE_SOON, EXPIRED }

data class LicenseDraft(
    val name: String = "",
    val vendor: String = "",
    val category: LicenseCategory? = null,
    val totalSeats: String = "",
    val usedSeats: String = "",
    val annualCost: String = "",
    val renewalDate: String = "",
    val notes: String = ""
)

enum class LicenseError {
    NAME_REQUIRED, CATEGORY_REQUIRED, TOTAL_SEATS, USED_SEATS, COST, RENEWAL_DATE, TOO_LONG
}

sealed interface LicenseResult {
    data class Saved(val license: SoftwareLicense) : LicenseResult
    data class Invalid(val error: LicenseError) : LicenseResult
    data object NotFound : LicenseResult
    data object Stale : LicenseResult
    data object WorkspaceChanged : LicenseResult
}

object LicenseRules {
    const val NAME_MAX = 120
    const val VENDOR_MAX = 120
    const val NOTES_MAX = 1000
    const val SEATS_MAX = 1_000_000
    const val DUE_SOON_DAYS = 30
    private val DATE = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$")

    fun westernDigits(raw: String) = buildString {
        raw.trim().forEach { c ->
            append(when (c) {
                in '٠'..'٩' -> '0' + (c - '٠')
                in '۰'..'۹' -> '0' + (c - '۰')
                else -> c
            })
        }
    }

    fun parseSeats(raw: String): Int? = westernDigits(raw).let { value ->
        if (value.isEmpty() || value.length > 7 || value.any { !it.isDigit() }) null else value.toInt()
    }

    /** Returns a canonical yyyy-MM-dd for a real calendar date, "" for blank, or null if invalid. */
    fun normalizeDate(raw: String): String? {
        val value = westernDigits(raw)
        if (value.isEmpty()) return ""
        val match = DATE.matchEntire(value) ?: return null
        val (y, m, d) = match.destructured
        val year = y.toInt(); val month = m.toInt(); val day = d.toInt()
        if (year !in 2000..2100 || month !in 1..12) return null
        val calendar = GregorianCalendar(TimeZone.getTimeZone("UTC")).apply { isLenient = false; clear() }
        return try {
            calendar.set(year, month - 1, day)
            calendar.timeInMillis
            String.format(Locale.ROOT, "%04d-%02d-%02d", year, month, day)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /** Days from [today] (yyyy-MM-dd) to [date]; negative when past. */
    fun daysUntil(date: String, today: String): Long? {
        fun epochDay(value: String): Long? {
            val match = DATE.matchEntire(value) ?: return null
            val (y, m, d) = match.destructured
            val calendar = GregorianCalendar(TimeZone.getTimeZone("UTC")).apply { clear(); set(y.toInt(), m.toInt() - 1, d.toInt()) }
            return calendar.timeInMillis / 86_400_000L
        }
        val target = epochDay(date) ?: return null
        val start = epochDay(today) ?: return null
        return target - start
    }

    fun renewalState(license: SoftwareLicense, today: String): RenewalState {
        val days = daysUntil(license.renewalDate, today) ?: return RenewalState.NONE
        return when {
            days < 0 -> RenewalState.EXPIRED
            days <= DUE_SOON_DAYS -> RenewalState.DUE_SOON
            else -> RenewalState.OK
        }
    }

    fun today(now: Long = System.currentTimeMillis(), zone: TimeZone = TimeZone.getDefault()): String {
        val calendar = Calendar.getInstance(zone).apply { timeInMillis = now }
        return String.format(Locale.ROOT, "%04d-%02d-%02d", 
            calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH) + 1, calendar.get(Calendar.DAY_OF_MONTH)
        )
    }

    internal fun invalidText(vararg values: Pair<String, Int>): Boolean =
        values.any { (text, max) -> text.length > max || text.any { it.isISOControl() && it != '\n' } }
}

@Dao
interface LicenseDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(license: SoftwareLicense)

    @Query("SELECT * FROM software_licenses WHERE workspaceId = :workspace AND id = :id LIMIT 1")
    suspend fun license(workspace: String, id: String): SoftwareLicense?

    @Query("""UPDATE software_licenses SET name = :name, vendor = :vendor, category = :category,
        totalSeats = :totalSeats, usedSeats = :usedSeats, annualCostMilli = :annualCostMilli,
        renewalDate = :renewalDate, notes = :notes, revision = revision + 1, updatedAt = :updatedAt
        WHERE workspaceId = :workspace AND id = :id AND revision = :expectedRevision AND archived = 0""")
    suspend fun update(
        workspace: String, id: String, expectedRevision: Long, name: String, vendor: String,
        category: String, totalSeats: Int, usedSeats: Int, annualCostMilli: Long,
        renewalDate: String, notes: String, updatedAt: Long
    ): Int

    @Query("""UPDATE software_licenses SET archived = :archived, revision = revision + 1, updatedAt = :updatedAt
        WHERE workspaceId = :workspace AND id = :id AND revision = :expectedRevision AND archived != :archived""")
    suspend fun setArchived(workspace: String, id: String, expectedRevision: Long, archived: Boolean, updatedAt: Long): Int

    @Query("SELECT * FROM software_licenses WHERE workspaceId = :workspace ORDER BY archived, name COLLATE NOCASE, id")
    fun observe(workspace: String): Flow<List<SoftwareLicense>>
}

class LicenseRepository(
    private val db: AppDatabase,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val id: () -> String = { UUID.randomUUID().toString() }
) {
    private val dao get() = db.licenseDao()
    private class Abort(val result: LicenseResult) : RuntimeException()

    fun licenses(scope: WorkspaceScope): Flow<List<SoftwareLicense>> = dao.observe(scope.id)

    suspend fun save(
        scope: WorkspaceScope,
        existingId: String?,
        expectedRevision: Long?,
        draft: LicenseDraft,
        isCurrent: () -> Boolean
    ): LicenseResult = LicenseWriteLock.lock {
        if (!isCurrent()) return@lock LicenseResult.WorkspaceChanged
        val name = draft.name.trim()
        val vendor = draft.vendor.trim()
        val notes = draft.notes.trim()
        if (name.isEmpty()) return@lock LicenseResult.Invalid(LicenseError.NAME_REQUIRED)
        if (LicenseRules.invalidText(name to LicenseRules.NAME_MAX, vendor to LicenseRules.VENDOR_MAX,
                notes to LicenseRules.NOTES_MAX)) return@lock LicenseResult.Invalid(LicenseError.TOO_LONG)
        val category = draft.category ?: return@lock LicenseResult.Invalid(LicenseError.CATEGORY_REQUIRED)
        val total = LicenseRules.parseSeats(draft.totalSeats)
        if (total == null || total < 1 || total > LicenseRules.SEATS_MAX)
            return@lock LicenseResult.Invalid(LicenseError.TOTAL_SEATS)
        val used = if (draft.usedSeats.isBlank()) 0 else LicenseRules.parseSeats(draft.usedSeats)
        if (used == null || used < 0 || used > total) return@lock LicenseResult.Invalid(LicenseError.USED_SEATS)
        val cost = RepairRules.parseCostMilli(draft.annualCost) ?: return@lock LicenseResult.Invalid(LicenseError.COST)
        val renewal = LicenseRules.normalizeDate(draft.renewalDate)
            ?: return@lock LicenseResult.Invalid(LicenseError.RENEWAL_DATE)
        try {
            db.withTransaction {
                if (!isCurrent()) return@withTransaction LicenseResult.WorkspaceChanged
                val now = maxOf(0L, clock())
                val saved = if (existingId == null) {
                    val row = SoftwareLicense(
                        workspaceId = scope.id, id = id(), name = name, vendor = vendor, category = category.key,
                        totalSeats = total, usedSeats = used, annualCostMilli = cost, renewalDate = renewal,
                        notes = notes, archived = false, revision = 1, createdAt = now, updatedAt = now
                    )
                    dao.insert(row)
                    row
                } else {
                    val current = dao.license(scope.id, existingId) ?: return@withTransaction LicenseResult.NotFound
                    if (expectedRevision == null || current.revision != expectedRevision || current.archived)
                        return@withTransaction LicenseResult.Stale
                    if (used < db.licenseSeatDao().count(scope.id, existingId))
                        return@withTransaction LicenseResult.Invalid(LicenseError.USED_SEATS)
                    val updatedAt = maxOf(now, current.updatedAt)
                    if (dao.update(scope.id, existingId, expectedRevision, name, vendor, category.key, total, used,
                            cost, renewal, notes, updatedAt) != 1) return@withTransaction LicenseResult.Stale
                    current.copy(name = name, vendor = vendor, category = category.key, totalSeats = total,
                        usedSeats = used, annualCostMilli = cost, renewalDate = renewal, notes = notes,
                        revision = current.revision + 1, updatedAt = updatedAt)
                }
                if (!isCurrent()) throw Abort(LicenseResult.WorkspaceChanged)
                LicenseResult.Saved(saved)
            }
        } catch (abort: Abort) {
            abort.result
        }
    }

    suspend fun setArchived(
        scope: WorkspaceScope,
        licenseId: String,
        expectedRevision: Long,
        archived: Boolean,
        isCurrent: () -> Boolean
    ): LicenseResult = LicenseWriteLock.lock {
        if (!isCurrent()) return@lock LicenseResult.WorkspaceChanged
        try {
            db.withTransaction {
                if (!isCurrent()) return@withTransaction LicenseResult.WorkspaceChanged
                val current = dao.license(scope.id, licenseId) ?: return@withTransaction LicenseResult.NotFound
                if (current.revision != expectedRevision || current.archived == archived)
                    return@withTransaction LicenseResult.Stale
                val now = maxOf(0L, clock(), current.updatedAt)
                if (dao.setArchived(scope.id, licenseId, expectedRevision, archived, now) != 1)
                    return@withTransaction LicenseResult.Stale
                if (!isCurrent()) throw Abort(LicenseResult.WorkspaceChanged)
                LicenseResult.Saved(current.copy(archived = archived, revision = current.revision + 1, updatedAt = now))
            }
        } catch (abort: Abort) {
            abort.result
        }
    }
}

object LicenseWriteLock {
    private val mutex = Mutex()
    suspend fun <T> lock(block: suspend () -> T): T = mutex.withLock { block() }
}
