package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import java.util.Locale
import kotlinx.coroutines.flow.Flow

// A new local-only database, never a legacy inventory or migration target.
// Scope is part of every primary/foreign key, including child rows.
@Entity(tableName = "audit_sessions", primaryKeys = ["workspaceId", "id"],
    indices = [Index(value = ["workspaceId", "completedAt"])])
data class AuditSessionRow(
    val workspaceId: String, val id: String, val location: String?,
    val startedAt: Long, val completedAt: Long? = null
)

@Entity(
    tableName = "audit_items",
    primaryKeys = ["workspaceId", "sessionId", "assetId", "kind"],
    foreignKeys = [ForeignKey(entity = AuditSessionRow::class,
        parentColumns = ["workspaceId", "id"], childColumns = ["workspaceId", "sessionId"],
        onDelete = ForeignKey.CASCADE)]
)
data class AuditItemRow(
    val workspaceId: String, val sessionId: String, val assetId: String,
    val kind: String, val tag: String, val observedLocation: String, val verified: Boolean
)

@Entity(
    tableName = "audit_unknowns",
    primaryKeys = ["workspaceId", "sessionId", "normalizedCode"],
    foreignKeys = [ForeignKey(entity = AuditSessionRow::class,
        parentColumns = ["workspaceId", "id"], childColumns = ["workspaceId", "sessionId"],
        onDelete = ForeignKey.CASCADE)]
)
data class AuditUnknownRow(val workspaceId: String, val sessionId: String, val normalizedCode: String, val code: String)

data class AuditHistoryEntry(
    val id: String, val location: String?, val startedAt: Long, val completedAt: Long,
    val expectedCount: Int, val verifiedCount: Int
) {
    val missingCount get() = expectedCount - verifiedCount
}

/** Immutable completed-report evidence, identified by the original scoped asset ID. */
data class AuditVerifiedAsset(val workspaceId: String, val assetId: String)

@Dao
interface AuditDao {
    @Query("SELECT * FROM audit_sessions WHERE workspaceId = :workspace AND completedAt IS NULL LIMIT 1")
    suspend fun activeDraft(workspace: String): AuditSessionRow?

    @Query("SELECT * FROM audit_sessions WHERE workspaceId = :workspace AND id = :id AND completedAt IS NOT NULL LIMIT 1")
    suspend fun report(workspace: String, id: String): AuditSessionRow?

    @Query("""SELECT s.id, s.location, s.startedAt, s.completedAt,
        (SELECT COUNT(*) FROM audit_items i WHERE i.workspaceId = s.workspaceId AND i.sessionId = s.id AND i.kind = 'EXPECTED') AS expectedCount,
        (SELECT COUNT(*) FROM audit_items i WHERE i.workspaceId = s.workspaceId AND i.sessionId = s.id AND i.kind = 'EXPECTED' AND i.verified = 1) AS verifiedCount
        FROM audit_sessions s WHERE s.workspaceId = :workspace AND s.completedAt IS NOT NULL
        ORDER BY s.completedAt DESC, s.id ASC""")
    suspend fun history(workspace: String): List<AuditHistoryEntry>

    @Query("""SELECT DISTINCT i.workspaceId, i.assetId
        FROM audit_items i INNER JOIN audit_sessions s
          ON i.workspaceId = s.workspaceId AND i.sessionId = s.id
        WHERE i.workspaceId = :workspace AND s.completedAt IS NOT NULL
          AND i.kind = 'EXPECTED' AND i.verified = 1
        ORDER BY i.assetId""")
    fun verifiedAssets(workspace: String): Flow<List<AuditVerifiedAsset>>

    @Query("SELECT * FROM audit_items WHERE workspaceId = :workspace AND sessionId = :id ORDER BY assetId, kind")
    suspend fun items(workspace: String, id: String): List<AuditItemRow>
    @Query("SELECT * FROM audit_unknowns WHERE workspaceId = :workspace AND sessionId = :id ORDER BY normalizedCode")
    suspend fun unknowns(workspace: String, id: String): List<AuditUnknownRow>

    @Insert suspend fun insertSession(row: AuditSessionRow)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putItem(row: AuditItemRow)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertUnknown(row: AuditUnknownRow)
    @Insert suspend fun insertExpected(rows: List<AuditItemRow>)

    @Query("DELETE FROM audit_items WHERE workspaceId = :workspace AND sessionId = :id AND assetId = :assetId AND kind = :kind")
    suspend fun deleteItem(workspace: String, id: String, assetId: String, kind: String)
    @Query("DELETE FROM audit_sessions WHERE workspaceId = :workspace AND id = :id AND completedAt IS NULL")
    suspend fun discard(workspace: String, id: String): Int
    @Query("UPDATE audit_sessions SET completedAt = :time WHERE workspaceId = :workspace AND id = :id AND completedAt IS NULL")
    suspend fun markComplete(workspace: String, id: String, time: Long): Int
}

@Database(entities = [AuditSessionRow::class, AuditItemRow::class, AuditUnknownRow::class], version = 1, exportSchema = false)
abstract class AuditDatabase : RoomDatabase() {
    abstract fun dao(): AuditDao
    companion object {
        @Volatile private var instance: AuditDatabase? = null
        fun get(context: Context): AuditDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AuditDatabase::class.java,
                "trackora_2_audits.db").build().also { instance = it }
        }
        fun inMemory(context: Context): AuditDatabase = Room.inMemoryDatabaseBuilder(
            context.applicationContext, AuditDatabase::class.java).build()
    }
}

data class AuditWorkspace(val draft: AuditDraft?, val history: List<AuditHistoryEntry>)
sealed interface AuditFinishResult {
    data class Completed(val report: AuditReport) : AuditFinishResult
    data class Changed(val review: AuditReport) : AuditFinishResult
    data object Unavailable : AuditFinishResult
}

/** All operations take an explicit open scope; callers also guard generation before UI updates. */
class AuditRepository(private val database: AuditDatabase) {
    private val dao = database.dao()

    /** Observe completed, revalidated snapshots only; draft scans never count as evidence. */
    fun verifiedAssets(scope: WorkspaceScope): Flow<List<AuditVerifiedAsset>> = dao.verifiedAssets(scope.id)
    private suspend fun draft(row: AuditSessionRow): AuditDraft {
        check(row.completedAt == null)
        val items = dao.items(row.workspaceId, row.id)
        fun observations(kind: String) = items.filter { it.kind == kind }
            .map { AuditObservation(it.assetId, it.tag, it.observedLocation) }
        return AuditDraft(row.id, row.workspaceId, row.location, row.startedAt,
            observations("VERIFIED"), observations("MISMATCH"), dao.unknowns(row.workspaceId, row.id).map { it.code })
    }

    suspend fun load(scope: WorkspaceScope, isCurrent: () -> Boolean): AuditWorkspace? = database.withTransaction {
        if (!isCurrent()) return@withTransaction null
        val current = dao.activeDraft(scope.id)?.let { draft(it) }
        val history = dao.history(scope.id)
        if (!isCurrent()) null else AuditWorkspace(current, history)
    }

    suspend fun begin(scope: WorkspaceScope, location: String?, now: Long, isCurrent: () -> Boolean): AuditDraft? =
        database.withTransaction {
            if (!isCurrent()) return@withTransaction null
            dao.activeDraft(scope.id)?.let { return@withTransaction draft(it) }
            val started = AuditEngine.start(scope, location, now)
            if (!isCurrent()) return@withTransaction null
            dao.insertSession(AuditSessionRow(scope.id, started.id, location, now))
            started
        }

    suspend fun scan(scope: WorkspaceScope, id: String, code: String, live: () -> List<AssetEntity>, isCurrent: () -> Boolean): AuditScanResult? =
        database.withTransaction {
            if (!isCurrent()) return@withTransaction null
            val row = dao.activeDraft(scope.id)?.takeIf { it.id == id } ?: return@withTransaction null
            val old = draft(row)
            val result = AuditEngine.scan(scope, old, code, live())
            if (!isCurrent()) return@withTransaction null
            // Persist only changed observations; no O(n) rewrites for duplicate scans.
            suspend fun update(kind: String, before: List<AuditObservation>, after: List<AuditObservation>) {
                val oldById = before.associateBy { it.assetId }
                val newById = after.associateBy { it.assetId }
                (oldById.keys - newById.keys).forEach { dao.deleteItem(scope.id, id, it, kind) }
                after.filter { oldById[it.assetId] != it }.forEach {
                    dao.putItem(AuditItemRow(scope.id, id, it.assetId, kind, it.tag, it.observedLocation, kind == "VERIFIED"))
                }
            }
            update("VERIFIED", old.observations, result.draft.observations)
            update("MISMATCH", old.mismatches, result.draft.mismatches)
            result.draft.unknownCodes.filterNot { it in old.unknownCodes }.forEach {
                dao.insertUnknown(AuditUnknownRow(scope.id, id, it.lowercase(Locale.ROOT), it))
            }
            result
        }

    private fun sameReview(a: AuditReport, b: AuditReport): Boolean =
        a.id == b.id && a.workspaceId == b.workspaceId && a.location == b.location && a.startedAt == b.startedAt &&
            a.expected == b.expected && a.mismatches.toSet() == b.mismatches.toSet() && a.unknownCodes.toSet() == b.unknownCodes.toSet()

    /** Commit an immutable expected/verified snapshot only after matching the user's review. */
    suspend fun finish(
        scope: WorkspaceScope, reviewed: AuditReport, now: Long,
        live: () -> List<AssetEntity>, isCurrent: () -> Boolean
    ): AuditFinishResult = database.withTransaction {
        if (!isCurrent() || reviewed.workspaceId != scope.id) return@withTransaction AuditFinishResult.Unavailable
        val row = dao.activeDraft(scope.id)?.takeIf { it.id == reviewed.id } ?: return@withTransaction AuditFinishResult.Unavailable
        val current = AuditEngine.review(scope, draft(row), live(), now) ?: return@withTransaction AuditFinishResult.Unavailable
        if (!isCurrent()) return@withTransaction AuditFinishResult.Unavailable
        if (!sameReview(reviewed, current)) return@withTransaction AuditFinishResult.Changed(current)
        // Never mark assets missing or transfer them as a side effect.
        dao.insertExpected(current.expected.map { item ->
            AuditItemRow(scope.id, row.id, item.assetId, "EXPECTED", item.tag, "", item.verified)
        })
        check(dao.markComplete(scope.id, row.id, now) == 1)
        AuditFinishResult.Completed(current)
    }

    suspend fun discard(scope: WorkspaceScope, id: String, isCurrent: () -> Boolean): Boolean = database.withTransaction {
        isCurrent() && dao.discard(scope.id, id) == 1
    }

    suspend fun report(scope: WorkspaceScope, id: String, isCurrent: () -> Boolean): AuditReport? = database.withTransaction {
        if (!isCurrent()) return@withTransaction null
        val row = dao.report(scope.id, id) ?: return@withTransaction null
        val items = dao.items(scope.id, row.id)
        val expected = items.filter { it.kind == "EXPECTED" }
            .sortedWith(compareBy<AuditItemRow> { it.tag.lowercase(Locale.ROOT) }.thenBy { it.assetId })
            .map { AuditExpectedItem(it.assetId, it.tag, it.verified) }
        val mismatches = items.filter { it.kind == "MISMATCH" }.map { AuditObservation(it.assetId, it.tag, it.observedLocation) }
        val unknowns = dao.unknowns(scope.id, id).map { it.code }
        if (!isCurrent()) null else AuditReport(row.id, scope.id, row.location, row.startedAt, checkNotNull(row.completedAt),
            expected, mismatches, unknowns)
    }
}
