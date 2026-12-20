package com.example.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeviceArchiveTest {
    private val scope = WorkspaceScope.Account("alice")
    private val ws = scope.id
    private val draft = AssetDraft("LT-09", "Maker", "Book", "00091", "Shelf")
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun archiveRestoreKeepsWireVersionsContiguous() = runBlocking {
        val db = AppDatabase.createInMemory(context)
        try {
            val dao = db.assetDao()
            var time = 200L
            val repo = AssetRepository(dao, clock = { --time })
            assertTrue(repo.observeAssets(ws).first().isEmpty())
            val item = (repo.createAsset(ws, draft) as AssetWriteResult.Success).asset
            val id = item.id
            val pendingBefore = dao.pendingByVersion(ws)
            assertEquals(1, pendingBefore.size)
            assertTrue(repo.setDeviceArchived(scope, id, 1, true) is AssetWriteResult.Success)
            assertTrue(repo.observeAssets(ws).first().single().isArchived)
            assertEquals(2L, repo.observeAsset(ws, id).first()!!.version)
            assertTrue("archive is stored on the device record", dao.getAssetById(ws, id)!!.isArchived)
            val pendingArchived = dao.pendingByVersion(ws)
            assertEquals(pendingBefore, pendingArchived.take(1))
            assertEquals(2, pendingArchived.size)
            assertEquals("ARCHIVE", pendingArchived.last().operation)
            assertEquals(ws, pendingArchived.last().workspaceId)
            assertEquals(id, pendingArchived.last().entityId)
            assertTrue(JSONObject(pendingArchived.last().payloadJson).getBoolean("isArchived"))
            assertTrue(repo.updateAsset(ws, id, 2, draft) is AssetWriteResult.StaleVersion)
            assertTrue(repo.setDeviceArchived(scope, id, 2, true) is AssetWriteResult.StaleVersion)
            assertTrue(repo.setDeviceArchived(scope, id, 2, false) is AssetWriteResult.Success)
            assertTrue(repo.updateAsset(ws, id, 1, draft) is AssetWriteResult.StaleVersion)
            val edit = repo.updateAsset(ws, id, 3, draft.copy(location = "Desk")) as AssetWriteResult.Success
            assertEquals(4L, edit.asset.version)
            assertEquals(edit.asset, repo.getAssetById(ws, id))
            assertEquals(4, repo.observePendingMutationCount(ws).first())
            val session = OutboxSession(scope.uid)
            val sent = mutableListOf<String>()
            val result = AccountOutbox(dao, { session }) { _, row ->
                sent.add(row.operation)
                assertEquals(sent.size.toLong(), row.targetVersion)
                assertEquals(row.targetVersion - 1L, row.baseVersion)
                val payload = JSONObject(row.payloadJson)
                assertEquals(row.targetVersion, payload.getLong("version"))
                assertEquals(row.operation == "ARCHIVE", payload.getBoolean("isArchived"))
                assertEquals(ws, row.workspaceId)
                assertEquals(id, row.entityId)
                SyncAck(row.mutationId, ws, id, row.targetVersion, true)
            }.flush(session)
            assertEquals(listOf("CREATE", "ARCHIVE", "RESTORE", "UPDATE"), sent)
            assertEquals(FlushSummary(4, 0, false), result)
            assertEquals(4L, repo.getAssetById(ws, id)!!.version)
        } finally { db.close() }
    }

    @Test fun phoneOnlyMarkersFromEarlierBuildsStillRestore() = runBlocking {
        val db = AppDatabase.createInMemory(context)
        try {
            val dao = db.assetDao()
            val repo = AssetRepository(dao)
            val item = (repo.createAsset(ws, draft) as AssetWriteResult.Success).asset
            // An earlier build hid this device with a phone-only marker.
            assertTrue(dao.recordVisibility(ws, item.id, 1, true, 500L, "marker1") is AssetWriteResult.Success)
            assertTrue(repo.observeAsset(ws, item.id).first()!!.isArchived)
            assertFalse(dao.getAssetById(ws, item.id)!!.isArchived)
            assertTrue(repo.setDeviceArchived(scope, item.id, 2, false) is AssetWriteResult.Success)
            assertFalse(repo.observeAsset(ws, item.id).first()!!.isArchived)
            assertEquals(1, repo.observePendingMutationCount(ws).first())
        } finally { db.close() }
    }

    @Test fun localVisibilitySurvivesReopenAndStaysScoped() = runBlocking {
        val file = "test-" + java.util.UUID.randomUUID() + ".db"
        fun open() = Room.databaseBuilder(context, AppDatabase::class.java, file).build()
        var db = open()
        try {
            val repo = AssetRepository(db.assetDao())
            val item = (repo.createAsset(ws, draft) as AssetWriteResult.Success).asset
            val other = WorkspaceScope.Account("bob")
            db.assetDao().insertAsset(item.copy(workspaceId = other.id))
            assertTrue(repo.setDeviceArchived(scope, item.id, 1, true) is AssetWriteResult.Success)
            db.close()
            db = open()
            val reopened = AssetRepository(db.assetDao())
            assertTrue(reopened.getAssetById(ws, item.id)!!.isArchived)
            assertEquals(item.copy(workspaceId = other.id), reopened.getAssetById(other.id, item.id))
            assertEquals(0, reopened.observePendingMutationCount(other.id).first())
            assertEquals(2, reopened.observePendingMutationCount(ws).first())
        } finally {
            db.close()
            context.deleteDatabase(file)
        }
    }
}
