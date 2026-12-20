package com.example.data

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AccountRestoreTest {
    private lateinit var db: AppDatabase
    private val dao get() = db.assetDao()
    private val session = OutboxSession("owner")
    private val workspace = WorkspaceScope.Account(session.uid).id
    private val restore get() = AccountRestore(db) { session }
    private val a = AssetEntity("a", workspace, "IT-1", "it-1", "Maker", "Book",
        "00035", "Lab", "LAPTOP", "AVAILABLE", createdAt = 10, updatedAt = 20)
    private val b = a.copy(id = "b", assetTag = "IT-2", normalizedTag = "it-2",
        isArchived = true, archivedAt = 19, version = 2)

    @Before fun open() { db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext()) }
    @After fun close() { db.close() }

    private fun snapshot(vararg items: AssetEntity) = AccountSnapshot(session.uid, true, true, false, items.toList())
    private suspend fun local() = dao.observeAssetsForWorkspace(workspace).first().toSet()

    @Test fun secondDeviceKeepsArchivesAndLeadingZerosWithoutReupload() = runBlocking {
        assertEquals(RestoreResult.Success(2, 0), restore.restore(session, snapshot(a, b)))
        assertEquals(setOf(a, b), local())
        assertEquals("00035", dao.getAssetById(workspace, "a")!!.serialNumber)
        assertEquals(RestoreResult.Success(0, 2), restore.restore(session, snapshot(b, a)))
        assertEquals(RestoreResult.Success(0, 0), restore.restore(session, snapshot()))
        assertEquals(setOf(a, b), local())
        assertTrue(dao.pendingByVersion(workspace).isEmpty())
    }

    @Test fun rejectCachePartialResultsUncommittedAndWrongOwner() = runBlocking {
        for (payload in listOf(
            AccountSnapshot("other", true, true, false, listOf(a)),
            AccountSnapshot("owner", false, true, false, listOf(a)),
            AccountSnapshot("owner", true, false, false, listOf(a)),
            AccountSnapshot("owner", true, true, true, listOf(a)),
            snapshot(a.copy(workspaceId = "guest")), snapshot(a, b.copy(workspaceId = "account_other"))
        )) assertTrue(restore.restore(session, payload) is RestoreResult.Failed)
        assertTrue(local().isEmpty())
    }

    @Test fun snapshotCannotChangeWhileWaitingForStorage() = runBlocking {
        val input = mutableListOf(a)
        val payload = AccountSnapshot("owner", true, true, false, input)
        input[0] = b.copy(workspaceId = "guest")
        assertEquals(RestoreResult.Success(1, 0), restore.restore(session, payload))
        assertEquals(setOf(a), local())
    }

    @Test fun invalidBatchWritesNothing() = runBlocking {
        for (bad in listOf(b.copy(id="a"), b.copy(assetTag="it-1", normalizedTag="it-1"),
            b.copy(normalizedTag="wrong"), b.copy(archivedAt=25), b.copy(archivedAt=null),
            b.copy(version=0), b.copy(availability="??"), b.copy(category="??"),
            b.copy(updatedAt=9), b.copy(model=""), b.copy(id="../private"))) {
            assertEquals(RestoreResult.Failed.INVALID, restore.restore(session, snapshot(a, bad)))
        }
        assertTrue(local().isEmpty())
    }

    @Test fun sessionChangeAfterFirstInsertRollsBackEveryRow() = runBlocking {
        var checks = 0
        val scoped = AccountRestore(db) { if (++checks <= 3) session else OutboxSession("owner") }
        assertEquals(RestoreResult.Failed.SESSION, scoped.restore(session, snapshot(a, b)))
        assertTrue(checks >= 4)
        assertTrue(local().isEmpty())
    }

    @Test fun pendingLocalEditPreservesBothAssetAndQueue() = runBlocking {
        dao.insertAsset(a)
        val repo = AssetRepository(dao)
        val edited = repo.updateAsset(workspace, a.id, 1, AssetDraft("IT-1","Maker","Local")) as AssetWriteResult.Success
        val pending = dao.pendingByVersion(workspace)
        assertEquals(1, pending.size)
        assertEquals(RestoreResult.Failed.CONFLICT, restore.restore(session, snapshot(b, edited.asset)))
        assertEquals(setOf(edited.asset), local())
        assertEquals(pending, dao.pendingByVersion(workspace))
    }

    @Test fun divergenceAndTagCollisionRollBackEarlierInsert() = runBlocking {
        dao.insertAsset(a)
        for (bad in listOf(a.copy(model="Remote"), a.copy(id="other"))) {
            assertEquals(RestoreResult.Failed.CONFLICT, restore.restore(session, snapshot(b, bad)))
            assertEquals(setOf(a), local())
        }
    }

    @Test fun matchingIdAndTagRestoreIndependentlyOfGuest() = runBlocking {
        val guest = a.copy(workspaceId="guest", model="Guest only")
        dao.insertAsset(guest)
        assertEquals(RestoreResult.Success(2, 0), restore.restore(session, snapshot(b, a)))
        assertEquals(RestoreResult.Success(0, 2), restore.restore(session, snapshot(a, b)))
        assertEquals(setOf(a, b), local())
        assertEquals(guest, dao.getAssetById("guest", "a"))
    }

    @Test fun concurrentReplayOnlyInsertsOnce() = runBlocking {
        val results = List(2) { async(Dispatchers.IO) {
            restore.restore(session, snapshot(a, b)) as RestoreResult.Success
        } }.awaitAll()
        assertEquals(2, results.sumOf { it.inserted })
        assertEquals(2, results.sumOf { it.unchanged })
        assertEquals(setOf(a,b), local())
    }

    @Test fun oversizedRestoreIsAtomicAndCorrectedBatchCanBeRetried() = runBlocking {
        val existing = a.copy(id = "keep", assetTag = "KEEP", normalizedTag = "keep")
        assertEquals(RestoreResult.Success(1, 0), restore.restore(session, snapshot(existing)))
        val edge = b.copy(assetTag = "T".repeat(80), normalizedTag = "t".repeat(80),
            manufacturer = "M".repeat(120), model = "B".repeat(160),
            serialNumber = "0".repeat(128), location = "L".repeat(200))
        for (bad in listOf(
            edge.copy(assetTag = edge.assetTag + "T", normalizedTag = edge.normalizedTag + "t"),
            edge.copy(manufacturer = edge.manufacturer + "M"),
            edge.copy(model = edge.model + "B"),
            edge.copy(serialNumber = edge.serialNumber + "0"),
            edge.copy(location = edge.location + "L")
        )) {
            assertEquals(RestoreResult.Failed.INVALID, restore.restore(session, snapshot(a, bad)))
            assertEquals(setOf(existing), local())
            assertTrue(dao.pendingByVersion(workspace).isEmpty())
        }
        assertEquals(RestoreResult.Success(2, 0), restore.restore(session, snapshot(a, edge)))
        assertEquals(RestoreResult.Success(0, 2), restore.restore(session, snapshot(edge, a)))
        assertEquals(setOf(existing, a, edge), local())
        assertTrue(dao.pendingByVersion(workspace).isEmpty())
    }

    @Test fun legacyReadbackPreservesCreationTimeAndRejectsRealDifferences() = runBlocking {
        assertEquals(RestoreResult.Success(1, 0), restore.restore(session, snapshot(a)))
        val echo = a.copy(createdAt = a.updatedAt)
        fun legacy(row: AssetEntity) = AccountSnapshot(session.uid, true, true, false, listOf(row),
            legacyDerivedCreationTime = true)
        assertEquals(RestoreResult.Failed.CONFLICT, restore.restore(session, snapshot(echo)))
        assertEquals(RestoreResult.Success(0, 1), restore.restore(session, legacy(echo)))
        assertEquals(RestoreResult.Failed.CONFLICT, restore.restore(session, legacy(echo.copy(location = "Other"))))
        assertEquals(RestoreResult.Failed.CONFLICT, restore.restore(session, legacy(echo.copy(version = 2))))
        assertEquals(setOf(a), local())
        assertTrue(dao.pendingByVersion(workspace).isEmpty())
    }

    @Test fun newRecordCanArriveBeforeTwoConfirmedTagMoves() = runBlocking {
        fun batch(vararg rows: AssetEntity) = AccountSnapshot(session.uid, true, true, false,
            rows.toList(), legacyDerivedCreationTime = true)
        val first = a.copy(createdAt = 20)
        val second = first.copy(id = "b", assetTag = "IT-2", normalizedTag = "it-2")
        assertEquals(RestoreResult.Success(2, 0), restore.restore(session, batch(first, second)))
        val moved = first.copy(assetTag = "IT-2", normalizedTag = "it-2", version = 2, createdAt = 30, updatedAt = 30)
        val last = second.copy(assetTag = "IT-3", normalizedTag = "it-3", version = 2, createdAt = 31, updatedAt = 31)
        val added = first.copy(id = "c", createdAt = 32, updatedAt = 32)
        assertEquals(RestoreResult.Success(1, 0, 2), restore.restore(session, batch(added, moved, last)))
        assertEquals(setOf(added, moved.copy(createdAt = 20), last.copy(createdAt = 20)), local())
        assertEquals(RestoreResult.Success(0, 3), restore.restore(session, batch(last, moved, added)))
        assertTrue(dao.pendingByVersion(workspace).isEmpty())
    }

    @Test fun cyclicTagSwapRequiresReviewWithoutPartialChanges() = runBlocking {
        fun batch(vararg rows: AssetEntity) = AccountSnapshot(session.uid, true, true, false,
            rows.toList(), legacyDerivedCreationTime = true)
        val first = a.copy(createdAt = 20)
        val second = first.copy(id = "b", assetTag = "IT-2", normalizedTag = "it-2")
        assertEquals(RestoreResult.Success(2, 0), restore.restore(session, batch(first, second)))
        val swappedA = second.copy(id = "a", version = 2, createdAt = 40, updatedAt = 40)
        val swappedB = first.copy(id = "b", version = 2, createdAt = 41, updatedAt = 41)
        val extra = first.copy(id = "c", assetTag = "IT-3", normalizedTag = "it-3")
        assertEquals(RestoreResult.Failed.CONFLICT, restore.restore(session, batch(extra, swappedA, swappedB)))
        assertEquals(setOf(first, second), local())
        assertEquals(setOf(first, second), session.confirmedAssets.values.toSet())
        assertTrue(dao.pendingByVersion(workspace).isEmpty())
    }

    @Test fun cloudStatusAndArchiveMovesApplyButCustodyMovesDoNot() = runBlocking {
        fun batch(vararg rows: AssetEntity) = AccountSnapshot(session.uid, true, true, false,
            rows.toList(), legacyDerivedCreationTime = true)
        val first = a.copy(createdAt = 20)
        assertEquals(RestoreResult.Success(1, 0), restore.restore(session, batch(first)))
        // Another phone moved the device to maintenance.
        val maintenance = first.copy(availability = "MAINTENANCE", version = 2, createdAt = 30, updatedAt = 30)
        assertEquals(RestoreResult.Success(0, 0, 1), restore.restore(session, batch(maintenance)))
        assertEquals("MAINTENANCE", dao.getAssetById(workspace, "a")!!.availability)
        // ...then archived it.
        val archived = maintenance.copy(isArchived = true, archivedAt = 40, version = 3, createdAt = 40, updatedAt = 40)
        assertEquals(RestoreResult.Success(0, 0, 1), restore.restore(session, batch(archived)))
        val local = dao.getAssetById(workspace, "a")!!
        assertTrue(local.isArchived)
        assertEquals(40L, local.archivedAt)
        assertEquals(20L, local.createdAt)
        // The same archived record again is an echo.
        assertEquals(RestoreResult.Success(0, 1), restore.restore(session, batch(archived)))
        // ...and restored.
        val restored = archived.copy(isArchived = false, archivedAt = null, version = 4, createdAt = 50, updatedAt = 50)
        assertEquals(RestoreResult.Success(0, 0, 1), restore.restore(session, batch(restored)))
        assertFalse(dao.getAssetById(workspace, "a")!!.isArchived)
        // A move into custody never arrives as a plain status change.
        val assigned = restored.copy(availability = "ASSIGNED", version = 5, createdAt = 60, updatedAt = 60)
        assertEquals(RestoreResult.Failed.CONFLICT, restore.restore(session, batch(assigned)))
        assertEquals("MAINTENANCE", dao.getAssetById(workspace, "a")!!.availability)
        assertTrue(dao.pendingByVersion(workspace).isEmpty())
    }
}
