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
 * Consumables (Trackora 1.x stock levels and movements), rebuilt as 2.0-only local records.
 *
 * The on-hand quantity is the sum of immutable movements. It is also cached on the item and both
 * are written in one transaction with an exact-revision check, so stock can never go negative.
 */
@Entity(
    tableName = "consumables",
    primaryKeys = ["workspaceId", "id"],
    indices = [Index(name = "index_consumables_workspaceId_name", value = ["workspaceId", "nameKey", "locationKey"], unique = true)]
)
data class Consumable(
    val workspaceId: String,
    val id: String,
    val name: String,
    val location: String,
    /** Lower-cased name and location used to keep one item per place. */
    val nameKey: String,
    val locationKey: String,
    val minimum: Long,
    val quantity: Long,
    val revision: Long,
    val createdAt: Long,
    val updatedAt: Long
) {
    val isLow: Boolean get() = quantity < minimum
    companion object { const val MAX_QUANTITY = 1_000_000_000L; const val MAX_MOVEMENTS = 5_000 }
}

@Entity(
    tableName = "stock_movements",
    primaryKeys = ["workspaceId", "id"],
    indices = [Index(name = "index_stock_movements_workspaceId_consumableId_createdAt", value = ["workspaceId", "consumableId", "createdAt"])]
)
data class StockMovement(
    val workspaceId: String,
    val id: String,
    val consumableId: String,
    val change: Long,
    val quantityAfter: Long,
    val createdAt: Long
)

sealed interface StockResult {
    data class Saved(val item: Consumable) : StockResult
    data object NameRequired : StockResult
    data object LocationRequired : StockResult
    data object TooLong : StockResult
    data object InvalidNumber : StockResult
    data object Duplicate : StockResult
    data object Insufficient : StockResult
    data object HistoryFull : StockResult
    data object NotFound : StockResult
    data object Stale : StockResult
    data object WorkspaceChanged : StockResult
}

object StockRules {
    const val NAME_MAX = 100
    const val LOCATION_MAX = 200

    /** Whole, non-negative quantities; Arabic-Indic digits accepted. */
    fun parseCount(raw: String): Long? {
        val value = LicenseRules.westernDigits(raw.trim())
        if (!Regex("^\\d{1,10}$").matches(value)) return null
        return value.toLong().takeIf { it <= Consumable.MAX_QUANTITY }
    }

    fun clean(value: String) = value.trim().replace(Regex("\\s+"), " ")
}

@Dao
interface ConsumableDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(item: Consumable)
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertMovement(movement: StockMovement)

    @Query("SELECT * FROM consumables WHERE workspaceId = :workspace AND id = :id LIMIT 1")
    suspend fun item(workspace: String, id: String): Consumable?

    @Query("SELECT COUNT(*) FROM consumables WHERE workspaceId = :workspace AND nameKey = :name AND locationKey = :location")
    suspend fun countNamed(workspace: String, name: String, location: String): Int

    @Query("SELECT COUNT(*) FROM stock_movements WHERE workspaceId = :workspace AND consumableId = :item")
    suspend fun movementCount(workspace: String, item: String): Int

    @Query(
        "UPDATE consumables SET quantity = :quantity, revision = revision + 1, updatedAt = :now " +
            "WHERE workspaceId = :workspace AND id = :id AND revision = :revision"
    )
    suspend fun setQuantity(workspace: String, id: String, revision: Long, quantity: Long, now: Long): Int

    @Query(
        "UPDATE consumables SET minimum = :minimum, revision = revision + 1, updatedAt = :now " +
            "WHERE workspaceId = :workspace AND id = :id AND revision = :revision"
    )
    suspend fun setMinimum(workspace: String, id: String, revision: Long, minimum: Long, now: Long): Int

    @Query("SELECT * FROM consumables WHERE workspaceId = :workspace ORDER BY nameKey, locationKey")
    fun observe(workspace: String): Flow<List<Consumable>>

    @Query("SELECT * FROM stock_movements WHERE workspaceId = :workspace ORDER BY createdAt DESC, id DESC")
    fun observeMovements(workspace: String): Flow<List<StockMovement>>
}

class ConsumableRepository(
    private val db: AppDatabase,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val id: () -> String = { UUID.randomUUID().toString() }
) {
    private val dao get() = db.consumableDao()

    fun items(scope: WorkspaceScope): Flow<List<Consumable>> = dao.observe(scope.id)
    fun movements(scope: WorkspaceScope): Flow<List<StockMovement>> = dao.observeMovements(scope.id)

    suspend fun create(
        scope: WorkspaceScope,
        rawName: String,
        rawLocation: String,
        rawOpening: String,
        rawMinimum: String,
        isCurrent: () -> Boolean
    ): StockResult = ConsumableWriteLock.lock {
        if (!isCurrent()) return@lock StockResult.WorkspaceChanged
        val name = StockRules.clean(rawName)
        val location = StockRules.clean(rawLocation)
        if (name.isEmpty()) return@lock StockResult.NameRequired
        if (location.isEmpty()) return@lock StockResult.LocationRequired
        if (name.length > StockRules.NAME_MAX || location.length > StockRules.LOCATION_MAX ||
            (name + location).any(Char::isISOControl)) return@lock StockResult.TooLong
        val opening = StockRules.parseCount(rawOpening) ?: return@lock StockResult.InvalidNumber
        val minimum = StockRules.parseCount(rawMinimum) ?: return@lock StockResult.InvalidNumber
        val nameKey = name.lowercase()
        val locationKey = location.lowercase()
        try {
            db.withTransaction {
                if (!isCurrent()) return@withTransaction StockResult.WorkspaceChanged
                if (dao.countNamed(scope.id, nameKey, locationKey) > 0) return@withTransaction StockResult.Duplicate
                val now = maxOf(0L, clock())
                val item = Consumable(scope.id, id(), name, location, nameKey, locationKey, minimum, opening, 1, now, now)
                dao.insert(item)
                if (opening > 0) dao.insertMovement(StockMovement(scope.id, id(), item.id, opening, opening, now))
                if (!isCurrent()) throw Abort(StockResult.WorkspaceChanged)
                StockResult.Saved(item)
            }
        } catch (abort: Abort) {
            abort.result
        }
    }

    /** Stock in (positive) or stock out (negative). Stock out never exceeds what is on hand. */
    suspend fun move(
        scope: WorkspaceScope,
        itemId: String,
        expectedRevision: Long,
        change: Long,
        isCurrent: () -> Boolean
    ): StockResult = ConsumableWriteLock.lock {
        if (!isCurrent()) return@lock StockResult.WorkspaceChanged
        if (change == 0L || kotlin.math.abs(change) > Consumable.MAX_QUANTITY) return@lock StockResult.InvalidNumber
        try {
            db.withTransaction {
                if (!isCurrent()) return@withTransaction StockResult.WorkspaceChanged
                val item = dao.item(scope.id, itemId) ?: return@withTransaction StockResult.NotFound
                if (item.revision != expectedRevision) return@withTransaction StockResult.Stale
                val next = item.quantity + change
                if (next < 0) return@withTransaction StockResult.Insufficient
                if (next > Consumable.MAX_QUANTITY) return@withTransaction StockResult.InvalidNumber
                if (dao.movementCount(scope.id, itemId) >= Consumable.MAX_MOVEMENTS) return@withTransaction StockResult.HistoryFull
                val now = maxOf(0L, clock(), item.updatedAt)
                if (dao.setQuantity(scope.id, itemId, item.revision, next, now) != 1) return@withTransaction StockResult.Stale
                dao.insertMovement(StockMovement(scope.id, id(), itemId, change, next, now))
                if (!isCurrent()) throw Abort(StockResult.WorkspaceChanged)
                StockResult.Saved(item.copy(quantity = next, revision = item.revision + 1, updatedAt = now))
            }
        } catch (abort: Abort) {
            abort.result
        }
    }

    suspend fun setMinimum(
        scope: WorkspaceScope,
        itemId: String,
        expectedRevision: Long,
        rawMinimum: String,
        isCurrent: () -> Boolean
    ): StockResult = ConsumableWriteLock.lock {
        if (!isCurrent()) return@lock StockResult.WorkspaceChanged
        val minimum = StockRules.parseCount(rawMinimum) ?: return@lock StockResult.InvalidNumber
        try {
            db.withTransaction {
                if (!isCurrent()) return@withTransaction StockResult.WorkspaceChanged
                val item = dao.item(scope.id, itemId) ?: return@withTransaction StockResult.NotFound
                if (item.revision != expectedRevision) return@withTransaction StockResult.Stale
                val now = maxOf(0L, clock(), item.updatedAt)
                if (dao.setMinimum(scope.id, itemId, item.revision, minimum, now) != 1) return@withTransaction StockResult.Stale
                if (!isCurrent()) throw Abort(StockResult.WorkspaceChanged)
                StockResult.Saved(item.copy(minimum = minimum, revision = item.revision + 1, updatedAt = now))
            }
        } catch (abort: Abort) {
            abort.result
        }
    }

    private class Abort(val result: StockResult) : RuntimeException()
}

object ConsumableWriteLock {
    private val mutex = Mutex()
    suspend fun <T> lock(block: suspend () -> T): T = mutex.withLock { block() }
}
