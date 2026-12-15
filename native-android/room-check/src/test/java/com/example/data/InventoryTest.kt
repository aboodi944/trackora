package com.example.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InventoryTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: AppDatabase
    private val dao get() = db.assetDao()
    private val repo get() = AssetRepository(dao)
    private val file = "inventory-test.db"
    private fun open() = Room.databaseBuilder(context, AppDatabase::class.java, file)
        .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3).build()
    @Before fun start() { context.deleteDatabase(file); db = open() }
    @After fun end() { db.close(); context.deleteDatabase(file) }

    private suspend fun save(id: String = "a", ws: String = "one", tag: String = " T-9 ",
        version: Int? = null, model: String = "Book"): Result<Unit> = runCatching {
        val draft = AssetDraft(tag, "Maker", model, "00091", "Shelf")
        var sequence = 0
        val writer = AssetRepository(dao, idGenerator = {
            if (sequence++ == 0 && version == null) id else java.util.UUID.randomUUID().toString()
        })
        val result = if (version == null) writer.createAsset(ws, draft)
            else writer.updateAsset(ws, id, version.toLong(), draft)
        check(result is AssetWriteResult.Success)
    }

    private suspend fun archive(ws: String, id: String, archived: Boolean, version: Int) = runCatching {
        check(repo.setArchived(ws, id, version.toLong(), archived) is AssetWriteResult.Success)
    }

    @Test fun emptyThenReopen() = runBlocking {
        assertTrue(dao.observeAssetsForWorkspace("one").first().isEmpty())
        save().getOrThrow()
        db.close()
        db = open()
        val row = dao.observeAssetsForWorkspace("one").first().single()
        assertEquals("00091", row.serialNumber)
        assertEquals("T-9", row.assetTag)
        val op = dao.pendingByVersion("one").single()
        assertEquals("00091", JSONObject(op.payloadJson).getString("serialNumber"))
    }

    @Test fun isolationAndDuplicateTags() = runBlocking {
        assertTrue(save(tag = "  ").isFailure)
        assertTrue(save(model = "").isFailure)
        save().getOrThrow()
        assertTrue(save(id = "b", tag = "t-9").isFailure)
        assertNull(repo.getAssetById("two", "a"))
        assertTrue(archive("two", "a", true, 1).isFailure)
        save(id = "b", ws = "two").getOrThrow()
        val op = dao.pendingByVersion("one").single()
        assertEquals(0, dao.deleteConfirmed(op.mutationId, "two", op.entityId, op.operation,
            op.baseVersion, op.targetVersion, op.payloadJson, op.createdAt))
        assertEquals(op, dao.pendingByVersion("one").single())
    }

    @Test fun competingEditsAndArchive() = runBlocking {
        save().getOrThrow()
        val results = listOf("A","B").map { async(Dispatchers.IO) {
            save(version = 1, model = it)
        } }.awaitAll()
        assertEquals(1, results.count { it.isSuccess })
        assertTrue(archive("one", "a", true, 1).isFailure)
        archive("one", "a", true, 2).getOrThrow()
        assertTrue(save(version = 3).isFailure)
        archive("one", "a", false, 3).getOrThrow()
        val queue = dao.pendingByVersion("one")
        assertEquals(listOf("CREATE","UPDATE","ARCHIVE","RESTORE"), queue.map { it.operation })
        assertEquals(listOf(0,1,2,3), queue.map { it.baseVersion.toInt() })
        assertFalse(requireNotNull(repo.getAssetById("one", "a")).isArchived)
    }

    @Test fun failedQueueInsertRollsBackAsset() = runBlocking {
        save().getOrThrow()
        withContext(Dispatchers.IO) {
            db.openHelper.writableDatabase.execSQL("CREATE TRIGGER fail_queue BEFORE INSERT ON pending_mutations BEGIN SELECT RAISE(ABORT, 'test failure'); END")
        }
        assertTrue(save(version = 1, model = "Other").isFailure)
        assertEquals("Book", repo.getAssetById("one", "a")?.model)
        assertEquals(1, dao.pendingByVersion("one").size)
    }

    @Test fun duplicateEditPreservesRowsAndQueue() = runBlocking {
        save().getOrThrow()
        save(id = "b", tag = "T-10").getOrThrow()
        val before = dao.observeAssetsForWorkspace("one").first().associateBy { it.id }
        val pending = dao.pendingByVersion("one")
        assertTrue(save(id = "b", tag = "  t-9 ", version = 1, model = "Changed").isFailure)
        assertEquals(before, dao.observeAssetsForWorkspace("one").first().associateBy { it.id })
        assertEquals(pending, dao.pendingByVersion("one"))
    }

    @Test fun archiveAndRestoreSurviveSeparateRestarts() = runBlocking {
        save().getOrThrow()
        for ((index, archived) in listOf(true, false).withIndex()) {
            archive("one", "a", archived, index + 1).getOrThrow()
            val pending = dao.pendingByVersion("one")
            db.close()
            db = open()
            val asset = requireNotNull(repo.getAssetById("one", "a"))
            assertEquals(archived, asset.isArchived)
            assertEquals(index + 2L, asset.version)
            assertEquals("00091", asset.serialNumber)
            assertEquals(pending, dao.pendingByVersion("one"))
            assertEquals(index + 2, pending.size)
            assertEquals(if (archived) "ARCHIVE" else "RESTORE", pending.last().operation)
            assertEquals("00091", JSONObject(pending.last().payloadJson).getString("serialNumber"))
        }
    }
}

