package com.example.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Device financials (Trackora 1.x purchase date, warranty, cost, residual value and lifespan).
 *
 * Kept in a separate local table so the synced asset record and its outbox format are unchanged.
 * Amounts are stored in thousandths (3 decimals). Depreciation is straight-line, as in 1.x.
 */
@Entity(tableName = "asset_financials", primaryKeys = ["workspaceId", "assetId"])
data class AssetFinancials(
    val workspaceId: String,
    val assetId: String,
    /** yyyy-MM-dd or "". */
    val purchaseDate: String,
    /** yyyy-MM-dd or "". */
    val warrantyExpires: String,
    val purchaseCostMilli: Long,
    val residualValueMilli: Long,
    val lifespanMonths: Int,
    val revision: Long,
    val updatedAt: Long
) {
    companion object {
        const val DEFAULT_LIFESPAN = 36
        const val MAX_LIFESPAN = 600
        const val MAX_AMOUNT_MILLI = 999_999_999_999L
    }
}

data class FinancialsDraft(
    val purchaseDate: String = "",
    val warrantyExpires: String = "",
    val purchaseCost: String = "",
    val residualValue: String = "",
    val lifespanMonths: String = AssetFinancials.DEFAULT_LIFESPAN.toString()
)

data class Depreciation(
    val elapsedMonths: Int,
    val monthlyMilli: Long,
    val accumulatedMilli: Long,
    val bookValueMilli: Long,
    val percent: Int,
    val fullyDepreciated: Boolean
)

enum class WarrantyState { NONE, ACTIVE, EXPIRING, EXPIRED }

sealed interface FinancialsResult {
    data class Saved(val financials: AssetFinancials) : FinancialsResult
    data object InvalidPurchaseDate : FinancialsResult
    data object InvalidWarrantyDate : FinancialsResult
    data object InvalidCost : FinancialsResult
    data object InvalidResidual : FinancialsResult
    data object ResidualAboveCost : FinancialsResult
    data object InvalidLifespan : FinancialsResult
    data object NotFound : FinancialsResult
    data object Stale : FinancialsResult
    data object WorkspaceChanged : FinancialsResult
}

object FinancialRules {
    const val WARRANTY_SOON_DAYS = 60L

    private fun amount(raw: String): Long? =
        if (raw.isBlank()) 0L else RepairRules.parseCostMilli(raw)?.takeIf { it <= AssetFinancials.MAX_AMOUNT_MILLI }

    /** Validates a draft into stored values, or returns the first error. */
    fun parse(draft: FinancialsDraft): Any {
        val purchase = LicenseRules.normalizeDate(draft.purchaseDate) ?: return FinancialsResult.InvalidPurchaseDate
        val warranty = LicenseRules.normalizeDate(draft.warrantyExpires) ?: return FinancialsResult.InvalidWarrantyDate
        val cost = amount(draft.purchaseCost) ?: return FinancialsResult.InvalidCost
        val residual = amount(draft.residualValue) ?: return FinancialsResult.InvalidResidual
        if (residual > cost) return FinancialsResult.ResidualAboveCost
        val lifespanText = LicenseRules.westernDigits(draft.lifespanMonths.trim())
        val lifespan = if (lifespanText.isEmpty()) AssetFinancials.DEFAULT_LIFESPAN
        else lifespanText.toIntOrNull()?.takeIf { it in 1..AssetFinancials.MAX_LIFESPAN && Regex("^\\d{1,3}$").matches(lifespanText) }
            ?: return FinancialsResult.InvalidLifespan
        return Parsed(purchase, warranty, cost, residual, lifespan)
    }

    data class Parsed(val purchaseDate: String, val warrantyExpires: String, val cost: Long, val residual: Long, val lifespan: Int)

    fun draftOf(f: AssetFinancials?) = if (f == null) FinancialsDraft() else FinancialsDraft(
        purchaseDate = f.purchaseDate, warrantyExpires = f.warrantyExpires,
        purchaseCost = if (f.purchaseCostMilli == 0L) "" else RepairRules.formatCost(f.purchaseCostMilli),
        residualValue = if (f.residualValueMilli == 0L) "" else RepairRules.formatCost(f.residualValueMilli),
        lifespanMonths = f.lifespanMonths.toString()
    )

    /** Whole calendar months between purchase and today, as in 1.x (day of month ignored). */
    fun elapsedMonths(purchaseDate: String, today: String): Int {
        val p = Regex("^(\\d{4})-(\\d{2})-\\d{2}$").matchEntire(purchaseDate) ?: return 0
        val t = Regex("^(\\d{4})-(\\d{2})-\\d{2}$").matchEntire(today) ?: return 0
        val months = (t.groupValues[1].toInt() - p.groupValues[1].toInt()) * 12 +
            (t.groupValues[2].toInt() - p.groupValues[2].toInt())
        return maxOf(0, months)
    }

    fun depreciation(f: AssetFinancials, today: String): Depreciation {
        val elapsed = elapsedMonths(f.purchaseDate, today)
        val base = maxOf(0L, f.purchaseCostMilli - f.residualValueMilli)
        val monthly = if (f.lifespanMonths > 0) base / f.lifespanMonths else 0L
        val accumulated = if (elapsed >= f.lifespanMonths) base else minOf(base, base * elapsed / f.lifespanMonths)
        val book = maxOf(f.residualValueMilli, f.purchaseCostMilli - accumulated)
        val percent = if (base > 0) minOf(100L, accumulated * 100 / base).toInt() else 0
        return Depreciation(elapsed, monthly, accumulated, book, percent, f.purchaseDate.isNotEmpty() && elapsed >= f.lifespanMonths)
    }

    fun warrantyState(f: AssetFinancials?, today: String): WarrantyState {
        val days = f?.let { LicenseRules.daysUntil(it.warrantyExpires, today) } ?: return WarrantyState.NONE
        return when {
            days < 0 -> WarrantyState.EXPIRED
            days <= WARRANTY_SOON_DAYS -> WarrantyState.EXPIRING
            else -> WarrantyState.ACTIVE
        }
    }
}

@Dao
interface FinancialsDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(f: AssetFinancials)

    @Query("SELECT * FROM asset_financials WHERE workspaceId = :workspace AND assetId = :asset LIMIT 1")
    suspend fun get(workspace: String, asset: String): AssetFinancials?

    @Query(
        "UPDATE asset_financials SET purchaseDate = :purchase, warrantyExpires = :warranty, purchaseCostMilli = :cost, " +
            "residualValueMilli = :residual, lifespanMonths = :lifespan, revision = revision + 1, updatedAt = :now " +
            "WHERE workspaceId = :workspace AND assetId = :asset AND revision = :revision"
    )
    suspend fun update(workspace: String, asset: String, revision: Long, purchase: String, warranty: String,
        cost: Long, residual: Long, lifespan: Int, now: Long): Int

    @Query("SELECT * FROM asset_financials WHERE workspaceId = :workspace")
    fun observe(workspace: String): Flow<List<AssetFinancials>>

    @Query("SELECT * FROM asset_financials WHERE workspaceId = :workspace AND assetId = :asset LIMIT 1")
    fun observeOne(workspace: String, asset: String): Flow<AssetFinancials?>
}

class FinancialsRepository(
    private val db: AppDatabase,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val dao get() = db.financialsDao()

    fun all(scope: WorkspaceScope): Flow<List<AssetFinancials>> = dao.observe(scope.id)
    fun forAsset(scope: WorkspaceScope, assetId: String): Flow<AssetFinancials?> = dao.observeOne(scope.id, assetId)

    /** [expectedRevision] is null when the device has no financial record yet. */
    suspend fun save(
        scope: WorkspaceScope,
        assetId: String,
        expectedRevision: Long?,
        draft: FinancialsDraft,
        isCurrent: () -> Boolean
    ): FinancialsResult = FinancialsWriteLock.lock {
        if (!isCurrent()) return@lock FinancialsResult.WorkspaceChanged
        val parsed = when (val p = FinancialRules.parse(draft)) {
            is FinancialRules.Parsed -> p
            else -> return@lock p as FinancialsResult
        }
        try {
            db.withTransaction {
                if (!isCurrent()) return@withTransaction FinancialsResult.WorkspaceChanged
                val row = db.assetDao().deviceRow(scope.id, assetId) ?: return@withTransaction FinancialsResult.NotFound
                if (row.visible().isArchived) return@withTransaction FinancialsResult.NotFound
                val existing = dao.get(scope.id, assetId)
                val now = maxOf(0L, clock(), existing?.updatedAt ?: 0L)
                val saved = if (existing == null) {
                    if (expectedRevision != null) return@withTransaction FinancialsResult.Stale
                    AssetFinancials(scope.id, assetId, parsed.purchaseDate, parsed.warrantyExpires, parsed.cost,
                        parsed.residual, parsed.lifespan, 1, now).also { dao.insert(it) }
                } else {
                    if (expectedRevision != existing.revision) return@withTransaction FinancialsResult.Stale
                    if (dao.update(scope.id, assetId, existing.revision, parsed.purchaseDate, parsed.warrantyExpires,
                            parsed.cost, parsed.residual, parsed.lifespan, now) != 1) return@withTransaction FinancialsResult.Stale
                    existing.copy(purchaseDate = parsed.purchaseDate, warrantyExpires = parsed.warrantyExpires,
                        purchaseCostMilli = parsed.cost, residualValueMilli = parsed.residual,
                        lifespanMonths = parsed.lifespan, revision = existing.revision + 1, updatedAt = now)
                }
                if (!isCurrent()) throw Abort(FinancialsResult.WorkspaceChanged)
                FinancialsResult.Saved(saved)
            }
        } catch (abort: Abort) {
            abort.result
        }
    }

    /**
     * Imports purchase details from a verified account snapshot (Trackora 1.x devices keep them in
     * the synced device document). Only fills devices that have no local purchase details yet, so a
     * local edit is never replaced and empty remote defaults never create records.
     */
    suspend fun applyRemote(workspaceId: String, remote: Map<String, RemoteFinancials>): Int = FinancialsWriteLock.lock {
        db.withTransaction {
            val pending = db.assetDao().pendingByVersion(workspaceId).mapTo(hashSetOf()) { it.entityId }
            var applied = 0
            for ((assetId, r) in remote) {
                if (assetId in pending || !r.meaningful) continue
                if (db.assetDao().deviceRow(workspaceId, assetId) == null) continue
                if (dao.get(workspaceId, assetId) != null) continue
                dao.insert(AssetFinancials(workspaceId, assetId, r.purchaseDate, r.warrantyExpires, r.costMilli,
                    r.residualMilli, r.lifespanMonths, 1, maxOf(0L, clock())))
                applied++
            }
            applied
        }
    }

    private class Abort(val result: FinancialsResult) : RuntimeException()
}

data class RemoteFinancials(
    val purchaseDate: String,
    val warrantyExpires: String,
    val costMilli: Long,
    val residualMilli: Long,
    val lifespanMonths: Int
) {
    /** 2.0-created devices carry empty defaults (cost 0, no warranty); those are not purchase details. */
    val meaningful: Boolean get() = costMilli > 0 || residualMilli > 0 || warrantyExpires.isNotEmpty()
}

/** Conversion between local purchase details and the 1.x-compatible device document fields. */
object FinancialCloud {
    private fun date(value: Any?): String {
        val text = (value as? String)?.trim().orEmpty()
        if (text.length < 10) return ""
        return LicenseRules.normalizeDate(text.substring(0, 10)) ?: ""
    }

    private fun milli(value: Any?): Long? {
        val n = (value as? Number)?.toDouble() ?: return null
        if (n.isNaN() || n < 0 || n > AssetFinancials.MAX_AMOUNT_MILLI / 1000.0) return null
        return Math.round(n * 1000)
    }

    /** Reads the five fields from a remote document; null when the document has unusable values. */
    fun fromDocument(fields: Map<String, Any?>): RemoteFinancials? {
        val cost = milli(fields["purchaseCost"]) ?: return null
        val residual = milli(fields["residualValue"]) ?: return null
        val lifespan = (fields["lifespanMonths"] as? Number)?.toLong()?.takeIf { it in 1..AssetFinancials.MAX_LIFESPAN.toLong() }
            ?: AssetFinancials.DEFAULT_LIFESPAN.toLong()
        return RemoteFinancials(date(fields["purchaseDate"]), date(fields["warrantyExpires"]), cost,
            minOf(residual, cost.takeIf { it > 0 } ?: residual), lifespan.toInt())
    }
}

object FinancialsWriteLock {
    private val mutex = Mutex()
    suspend fun <T> lock(block: suspend () -> T): T = mutex.withLock { block() }
}
