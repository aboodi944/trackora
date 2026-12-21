package com.example.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WorkspaceMigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val name = "workspace-migration-${System.nanoTime()}.db"
    private val owner = WorkspaceScope.Account("one").id
    private val other = WorkspaceScope.Account("two").id
    private val original = AssetEntity("shared", owner, "IT-1", "it-1", "Maker", "Lab",
        "00091", "المكتب", "DESKTOP", "AVAILABLE", version = 4, createdAt = 11, updatedAt = 25)
    private val queued = SyncMutationEntity("q1", owner, entityId = "shared", operation = "ARCHIVE",
        baseVersion = 3, targetVersion = 4, payloadJson = """{"serialNumber":"00091"}""", createdAt = 25)

    @After fun clean() { context.deleteDatabase(name) }

    private fun open() = Room.databaseBuilder(context, AppDatabase::class.java, name)
        .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10, AppDatabase.MIGRATION_10_11, AppDatabase.MIGRATION_11_12, AppDatabase.MIGRATION_12_13, AppDatabase.MIGRATION_13_14, AppDatabase.MIGRATION_14_15, AppDatabase.MIGRATION_15_16, AppDatabase.MIGRATION_16_17, AppDatabase.MIGRATION_17_18)
        .allowMainThreadQueries().build()

    private inline fun withDatabase(block: (AppDatabase) -> Unit) {
        val db = open()
        try { block(db) } finally { db.close() }
    }

    private fun seed(version: Int) {
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sql ->
            val extra = if (version == 2) "archivedAt INTEGER," else ""
            sql.execSQL("""CREATE TABLE assets (
                id TEXT NOT NULL PRIMARY KEY, workspaceId TEXT NOT NULL,
                assetTag TEXT NOT NULL, normalizedTag TEXT NOT NULL,
                manufacturer TEXT NOT NULL, model TEXT NOT NULL,
                serialNumber TEXT NOT NULL, location TEXT NOT NULL,
                category TEXT NOT NULL, availability TEXT NOT NULL,
                isArchived INTEGER NOT NULL, $extra version INTEGER NOT NULL,
                createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL)""")
            sql.execSQL("CREATE UNIQUE INDEX index_assets_workspaceId_normalizedTag ON assets(workspaceId,normalizedTag)")
            val flags = if (version == 2) "1,24" else "0"
            sql.execSQL("""INSERT INTO assets VALUES ('shared', ?, 'IT-1','it-1','Maker','Lab',
                '00091','المكتب','DESKTOP','AVAILABLE',$flags,4,11,25)""", arrayOf(owner))
            if (version == 2) {
                sql.execSQL("CREATE INDEX index_assets_workspaceId_isArchived_updatedAt ON assets(workspaceId,isArchived,updatedAt)")
                sql.execSQL("""CREATE TABLE pending_mutations (
                    mutationId TEXT NOT NULL PRIMARY KEY, workspaceId TEXT NOT NULL, entityType TEXT NOT NULL,
                    entityId TEXT NOT NULL, operation TEXT NOT NULL, baseVersion INTEGER NOT NULL,
                    targetVersion INTEGER NOT NULL, payloadJson TEXT NOT NULL, status TEXT NOT NULL, createdAt INTEGER NOT NULL)""")
                sql.execSQL("CREATE INDEX index_pending_mutations_workspaceId_status_createdAt ON pending_mutations(workspaceId,status,createdAt)")
                sql.execSQL("CREATE INDEX index_pending_mutations_entityId ON pending_mutations(entityId)")
                sql.execSQL("INSERT INTO pending_mutations VALUES ('q1',?,'ASSET','shared','ARCHIVE',3,4,?,'PENDING',25)",
                    arrayOf(owner, queued.payloadJson))
            }
            sql.version = version
        }
    }

    @Test fun v1PreservesColumnsAndCreatesAnEmptyQueue() = runBlocking {
        seed(1)
        withDatabase { db ->
            assertEquals(original, db.assetDao().getAssetById(owner, "shared"))
            assertTrue(db.assetDao().pendingByVersion(owner).isEmpty())
        }
    }

    @Test fun v2PreservesArchivedAssetAndQueueAcrossRestoreAndReopen() = runBlocking {
        seed(2)
        val archived = original.copy(isArchived = true, archivedAt = 24)
        val session = OutboxSession("two")
        val incoming = original.copy(workspaceId = other, model = "Other")
        withDatabase { db ->
            val result = AccountRestore(db) { session }.restore(session,
                AccountSnapshot("two", true, true, false, listOf(incoming)))
            assertEquals(RestoreResult.Success(1, 0), result)
        }
        withDatabase { db ->
            val dao = db.assetDao()
            assertEquals(archived, dao.getAssetById(owner, "shared"))
            assertEquals(incoming, dao.getAssetById(other, "shared"))
            assertEquals(listOf(queued), dao.pendingByVersion(owner))
            assertTrue(db.custodyDao().observeEvents(owner).first().isEmpty())
            assertTrue(db.custodyDao().observeActive(owner).first().isEmpty())
            assertTrue(dao.pendingByVersion(other).isEmpty())
            assertEquals(0, dao.deleteConfirmed("q1", other, "shared", "ARCHIVE", 3, 4, queued.payloadJson, 25))
            assertEquals(listOf(queued), dao.pendingByVersion(owner))
        }
    }

    @Test fun sameIdAcrossAccountsDoesNotLeakEditsArchivesOrReceipts() = runBlocking {
        withDatabase { db ->
            val dao = db.assetDao()
            dao.insertAsset(original)
            val copy = original.copy(workspaceId = other, model = "Other")
            dao.insertAsset(copy)
            val repo = AssetRepository(dao, clock = { 55L })
            assertTrue(repo.updateAsset(owner, "shared", 4, AssetDraft("IT-1", "Maker", "Changed")) is AssetWriteResult.Success)
            assertEquals(copy, dao.getAssetById(other, "shared"))
            assertTrue(repo.setArchived(other, "shared", 4, true) is AssetWriteResult.Success)
            assertEquals(false, dao.getAssetById(owner, "shared")?.isArchived)
            assertEquals("Changed", dao.getAssetById(owner, "shared")?.model)
            val untouched = dao.pendingByVersion(other).single()
            val session = OutboxSession("one")
            val queue = AccountOutbox(dao, { session }) { _, row ->
                assertEquals(owner, row.workspaceId)
                SyncAck(row.mutationId, owner, row.entityId, row.targetVersion, true)
            }
            assertEquals(FlushSummary(1, 0, false), queue.flush(session))
            assertEquals(listOf(untouched), dao.pendingByVersion(other))
            assertTrue(dao.pendingByVersion(owner).isEmpty())
        }
    }

    @Test fun invalidOldIndexRollsBackUpgradeWithoutDiscardingRecords() {
        seed(2)
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { sql ->
            sql.execSQL("DROP INDEX index_assets_workspaceId_normalizedTag")
            sql.execSQL("""INSERT INTO assets SELECT 'duplicate',workspaceId,assetTag,normalizedTag,
                manufacturer,model,serialNumber,location,category,availability,isArchived,archivedAt,
                version,createdAt,updatedAt FROM assets""")
        }
        withDatabase { db ->
            assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) {
                db.openHelper.writableDatabase
            }
        }
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READONLY).use { sql ->
            assertEquals(2, sql.version)
            assertEquals(2L, android.database.DatabaseUtils.queryNumEntries(sql, "assets"))
            assertEquals(1L, android.database.DatabaseUtils.queryNumEntries(sql, "pending_mutations"))
        }
    }
}
