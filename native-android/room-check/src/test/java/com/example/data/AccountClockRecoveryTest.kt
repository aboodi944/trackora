package com.example.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccountClockRecoveryTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var dao: AssetDao
    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        db = AppDatabase.createInMemory(context)
        dao = db.assetDao()
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `clock regression during edits archive and restore is clamped forward monotonically`() = runBlocking {
        var clockVal = 5000L
        val repository = AssetRepository(dao, clock = { clockVal })
        val uid = "userClock"
        val workspaceId = WorkspaceScope.Account(uid).id
        val session = OutboxSession(uid)

        // 1. Create at 5000
        val draft = AssetDraft(assetTag = "LT-09", manufacturer = "Dell", model = "XPS", serialNumber = "00091")
        val res1 = repository.createAsset(workspaceId, draft)
        assertTrue(res1 is AssetWriteResult.Success)
        val asset1 = (res1 as AssetWriteResult.Success).asset
        assertEquals(5000L, asset1.createdAt)
        assertEquals(5000L, asset1.updatedAt)
        assertEquals(1L, asset1.version)

        // 2. Edit at 4000 (clock reverses)
        clockVal = 4000L
        val res2 = repository.updateAsset(workspaceId, asset1.id, 1L, draft.copy(model = "XPS 15"))
        assertTrue(res2 is AssetWriteResult.Success)
        val asset2 = (res2 as AssetWriteResult.Success).asset
        assertTrue(asset2.updatedAt >= asset1.createdAt)
        assertEquals(2L, asset2.version)

        // 3. Archive at 3000 (clock reverses further)
        clockVal = 3000L
        val res3 = repository.setArchived(workspaceId, asset2.id, 2L, true)
        assertTrue(res3 is AssetWriteResult.Success)
        val asset3 = (res3 as AssetWriteResult.Success).asset
        assertTrue(asset3.updatedAt >= asset2.updatedAt)
        assertTrue(asset3.archivedAt != null && asset3.archivedAt!! >= asset3.createdAt)
        assertEquals(3L, asset3.version)

        // 4. Restore at 2000 (clock reverses again)
        clockVal = 2000L
        val res4 = repository.setArchived(workspaceId, asset3.id, 3L, false)
        assertTrue(res4 is AssetWriteResult.Success)
        val asset4 = (res4 as AssetWriteResult.Success).asset
        assertTrue(asset4.updatedAt >= asset3.updatedAt)
        assertEquals(false, asset4.isArchived)
        assertEquals(4L, asset4.version)

        val expected = listOf(asset1, asset2, asset3, asset4)
        val mutations = dao.pendingByVersion(workspaceId)
        assertEquals(4, mutations.size)
        for ((asset, mut) in expected.zip(mutations)) {
            val payload = JSONObject(mut.payloadJson)
            assertEquals(asset.version, mut.targetVersion)
            assertEquals(asset.version, payload.getLong("version"))
            assertEquals(asset.updatedAt, mut.createdAt)
            assertEquals(asset.updatedAt, payload.getLong("updatedAt"))
            assertEquals(asset.createdAt, payload.getLong("createdAt"))
            assertEquals(asset.isArchived, payload.getBoolean("isArchived"))
            assertEquals(asset.archivedAt, if (payload.isNull("archivedAt")) null else payload.getLong("archivedAt"))
            assertEquals("00091", payload.getString("serialNumber"))
            val fresh = AppDatabase.createInMemory(context)
            try {
                val result = AccountRestore(fresh) { session }.restore(session,
                    AccountSnapshot(session.uid, true, true, false, listOf(asset)))
                assertEquals(RestoreResult.Success(1, 0), result)
                assertEquals(asset, fresh.assetDao().getAssetById(workspaceId, asset.id))
                assertTrue(fresh.assetDao().pendingByVersion(workspaceId).isEmpty())
            } finally { fresh.close() }
        }
    }

    @Test
    fun `negative initial clock clamps creation to zero or monotonic forward`() = runBlocking {
        var clockVal = -5000L
        val repository = AssetRepository(dao, clock = { clockVal })
        val uid = "userNeg"
        val workspaceId = WorkspaceScope.Account(uid).id

        val draft = AssetDraft(assetTag = "NEG-01", manufacturer = "HP", model = "Book", serialNumber = "00012")
        val res = repository.createAsset(workspaceId, draft)
        assertTrue(res is AssetWriteResult.Success)
        val asset = (res as AssetWriteResult.Success).asset
        assertTrue(asset.createdAt >= 0L)
        assertTrue(asset.updatedAt >= 0L)
    }
}
