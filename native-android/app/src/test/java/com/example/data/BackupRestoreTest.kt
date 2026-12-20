package com.example.data

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackupRestoreTest {
    private lateinit var db: AppDatabase
    private lateinit var assets: AssetRepository
    private val source = WorkspaceScope.Account("backup-src")
    private val target = WorkspaceScope.Account("backup-dst")
    private var sequence = 0

    @Before fun open() {
        db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext())
        assets = AssetRepository(db.assetDao(), clock = { 10L }, idGenerator = { "id-${++sequence}" })
    }

    @After fun close() = db.close()

    @Test fun backupRestoresIntoEmptyWorkspaceOnly() = runBlocking {
        val device = (assets.createAsset(source.id, AssetDraft(assetTag = "R-1", manufacturer = "Dell", model = "XPS"))
            as AssetWriteResult.Success).asset
        FinancialsRepository(db).save(source, device.id, null, FinancialsDraft(purchaseCost = "300")) { true }
        ConsumableRepository(db).create(source, "Toner", "Store", "4", "1") { true }
        val text = WorkspaceBackup.document(source.id, 1L, "test",
            mapOf("inventory" to WorkspaceBackup.dump(db.openHelper.readableDatabase, source.id))).toString()
        val restorer = WorkspaceRestorer(db, assets, emptyMap())

        assertEquals(RestoreCheck.NotBackup, restorer.check("{}", target.id))
        assertEquals(RestoreCheck.NotBackup, restorer.check("not json", target.id))
        assertEquals(RestoreCheck.WorkspaceNotEmpty, restorer.check(text, source.id))
        val ready = restorer.check(text, target.id) as RestoreCheck.Ready
        assertEquals(1, ready.counts["assets"])

        val pendingBefore = db.assetDao().observePendingMutationCount(target.id).first()
        val result = restorer.restore(ready.document, target) { true }
        assertEquals(BackupRestoreResult.Restored(4), result)
        val restored = db.assetDao().observeAssetsForWorkspace(target.id).first().single()
        assertEquals("R-1", restored.assetTag)
        assertEquals(device.id, restored.id)
        assertEquals(target.id, restored.workspaceId)
        assertEquals(pendingBefore + 1, db.assetDao().observePendingMutationCount(target.id).first())
        assertEquals(300_000L, FinancialsRepository(db).forAsset(target, device.id).first()!!.purchaseCostMilli)
        assertEquals(4L, ConsumableRepository(db).items(target).first().single().quantity)
        assertEquals(1, ConsumableRepository(db).movements(target).first().size)
        // Source is untouched, and the now-filled target refuses a second restore.
        assertEquals(1, db.assetDao().observeAssetsForWorkspace(source.id).first().size)
        assertEquals(RestoreCheck.WorkspaceNotEmpty, restorer.check(text, target.id))
    }

    @Test fun restoreStopsWhenWorkspaceChanges() = runBlocking {
        assets.createAsset(source.id, AssetDraft(assetTag = "R-2", manufacturer = "HP", model = "Elite"))
        val doc = WorkspaceBackup.document(source.id, 1L, "test",
            mapOf("inventory" to WorkspaceBackup.dump(db.openHelper.readableDatabase, source.id)))
        val result = WorkspaceRestorer(db, assets, emptyMap()).restore(doc, target) { false }
        assertEquals(BackupRestoreResult.WorkspaceChanged, result)
        assertTrue(db.assetDao().observeAssetsForWorkspace(target.id).first().isEmpty())
    }

    @Test fun targetChangedAfterPreviewRefusesRestoreWithoutAddingRecordsOrOutbox() = runBlocking {
        assets.createAsset(source.id, AssetDraft(assetTag = "R-3", manufacturer = "HP", model = "Elite"))
        val text = WorkspaceBackup.document(source.id, 1L, "test",
            mapOf("inventory" to WorkspaceBackup.dump(db.openHelper.readableDatabase, source.id))).toString()
        val restorer = WorkspaceRestorer(db, assets, emptyMap())
        val ready = restorer.check(text, target.id) as RestoreCheck.Ready
        val existing = (assets.createAsset(target.id, AssetDraft(assetTag = "NEW", manufacturer = "Dell", model = "XPS"))
            as AssetWriteResult.Success).asset
        val pendingBefore = db.assetDao().observePendingMutationCount(target.id).first()

        assertEquals(BackupRestoreResult.WorkspaceNotEmpty, restorer.restore(ready.document, target) { true })
        assertEquals(listOf(existing), db.assetDao().observeAssetsForWorkspace(target.id).first())
        assertEquals(pendingBefore, db.assetDao().observePendingMutationCount(target.id).first())
    }

    @Test fun omittedPeopleDatabaseStillPreventsRestoreIntoNonemptyWorkspace() = runBlocking {
        val people = PeopleDatabase.inMemory(ApplicationProvider.getApplicationContext())
        try {
            assertEquals(PeopleResult.Saved, PeopleRepository(people).save(
                target, null, PersonDraft(name = "Existing employee"), 10L) { true })
            assets.createAsset(source.id, AssetDraft(assetTag = "R-4", manufacturer = "HP", model = "Elite"))
            val document = WorkspaceBackup.document(source.id, 1L, "test",
                mapOf("inventory" to WorkspaceBackup.dump(db.openHelper.readableDatabase, source.id)))
            val restorer = WorkspaceRestorer(db, assets, mapOf("people" to people.openHelper.writableDatabase))
            assertEquals(RestoreCheck.WorkspaceNotEmpty, restorer.check(document.toString(), target.id))
            assertEquals(BackupRestoreResult.WorkspaceNotEmpty, restorer.restore(document, target) { true })
            assertTrue(db.assetDao().observeAssetsForWorkspace(target.id).first().isEmpty())
            assertEquals(0, db.assetDao().observePendingMutationCount(target.id).first())
            assertEquals("Existing employee", people.dao().list(target.id).single().name)
        } finally { people.close() }
    }

    @Test fun failureAfterInventoryCommitReportsPartialRestoreHonestly() = runBlocking {
        val people = PeopleDatabase.inMemory(ApplicationProvider.getApplicationContext())
        try {
            assets.createAsset(source.id, AssetDraft(assetTag = "R-5", manufacturer = "HP", model = "Elite"))
            // The people row is missing required columns, so the later transaction must fail.
            val invalidPeople = JSONObject().put("people", JSONArray().put(JSONObject().put("id", "broken")))
            val document = WorkspaceBackup.document(source.id, 1L, "test", mapOf(
                "inventory" to WorkspaceBackup.dump(db.openHelper.readableDatabase, source.id),
                "people" to invalidPeople
            ))
            val restorer = WorkspaceRestorer(db, assets, mapOf("people" to people.openHelper.writableDatabase))
            assertEquals(BackupRestoreResult.Partial(1), restorer.restore(document, target) { true })
            assertEquals("R-5", db.assetDao().observeAssetsForWorkspace(target.id).first().single().assetTag)
            assertEquals(1, db.assetDao().observePendingMutationCount(target.id).first())
            assertTrue(people.dao().list(target.id).isEmpty())
        } finally { people.close() }
    }


    @Test fun syncHistoryWithoutVisibleRowsPreventsRestoreAndOtherScopeDoesNot() = runBlocking {
        assets.createAsset(source.id, AssetDraft(assetTag = "R-6", manufacturer = "HP", model = "Elite"))
        val document = WorkspaceBackup.document(source.id, 1L, "test",
            mapOf("inventory" to WorkspaceBackup.dump(db.openHelper.readableDatabase, source.id)))
        val restorer = WorkspaceRestorer(db, assets, emptyMap())
        val sql = db.openHelper.writableDatabase
        sql.execSQL("INSERT INTO record_sync_state (workspaceId, recordId, tableName, hash, syncedAt) VALUES (?, ?, ?, ?, ?)",
            arrayOf<Any>("account_other", "synthetic-record", "people", "synthetic-hash", 10L))
        assertTrue(restorer.check(document.toString(), target.id) is RestoreCheck.Ready)
        sql.execSQL("INSERT INTO record_sync_state (workspaceId, recordId, tableName, hash, syncedAt) VALUES (?, ?, ?, ?, ?)",
            arrayOf<Any>(target.id, "synthetic-record", "people", "synthetic-hash", 10L))
        assertEquals(RestoreCheck.WorkspaceNotEmpty, restorer.check(document.toString(), target.id))
        assertEquals(BackupRestoreResult.WorkspaceNotEmpty, restorer.restore(document, target) { true })
        assertTrue(db.assetDao().observeAssetsForWorkspace(target.id).first().isEmpty())
        assertEquals(0, db.assetDao().observePendingMutationCount(target.id).first())
        sql.query("SELECT COUNT(*) FROM record_sync_state WHERE recordId = ?", arrayOf("synthetic-record")).use {
            assertTrue(it.moveToFirst())
            assertEquals(2, it.getInt(0))
        }
    }
}
