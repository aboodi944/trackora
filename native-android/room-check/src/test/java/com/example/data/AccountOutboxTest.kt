package com.example.data

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AccountOutboxTest {
    private lateinit var db: AppDatabase
    private val dao get() = db.assetDao()
    private var tick = 200L
    private val repo get() = AssetRepository(dao, clock = { --tick })
    private val session = OutboxSession("owner")
    private var current: OutboxSession? = session
    private val workspace = WorkspaceScope.Account(session.uid).id
    private val draft = AssetDraft("LT-09", "Maker", "Book", "00091", "Shelf")

    @Before fun open() { db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext()) }
    @After fun close() { db.close() }

    private suspend fun create(ws: String = workspace, tag: String = "LT-09") =
        (repo.createAsset(ws, draft.copy(assetTag = tag)) as AssetWriteResult.Success).asset
    private fun ack(op: SyncMutationEntity) =
        SyncAck(op.mutationId, op.workspaceId, op.entityId, op.targetVersion, true)
    private fun outbox(send: suspend (SyncMutationEntity) -> SyncAck?) =
        AccountOutbox(dao, { current }) { active, row ->
            assertSame(current, active)
            send(row)
        }
    private suspend fun pending() = dao.pendingByVersion(workspace)

    @Test fun realEditsDespiteReversingClock() = runBlocking {
        val asset = create()
        repo.updateAsset(workspace, asset.id, 1, draft.copy(location = "Desk"))
        repo.setArchived(workspace, asset.id, 2, true)
        repo.setArchived(workspace, asset.id, 3, false)
        val versions = mutableListOf<Long>()
        val result = outbox {
            versions += it.targetVersion
            assertEquals("00091", JSONObject(it.payloadJson).getString("serialNumber"))
            ack(it)
        }.flush(session)
        assertEquals(listOf(1L, 2L, 3L, 4L), versions)
        assertEquals(FlushSummary(4, 0, false), result)
        assertTrue(pending().isEmpty())
        assertFalse(dao.getAssetById(workspace, asset.id)!!.isArchived)
    }

    @Test fun noGuestDefaultOrOtherOwner() = runBlocking {
        val isolated = listOf("guest","default","account_someone")
        for (ws in isolated) create(ws)
        create()
        assertEquals(1, outbox { assertEquals(workspace, it.workspaceId); ack(it) }.flush(session).acknowledged)
        for (ws in isolated) assertEquals(1, dao.pendingByVersion(ws).size)
    }

    @Test fun offlineThenRetryWithSameMutationId() = runBlocking {
        create()
        val before = pending().single()
        val sent = mutableSetOf<String>()
        val queue = outbox {
            if (sent.add(it.mutationId)) throw java.io.IOException("response lost")
            ack(it)
        }
        assertTrue(queue.flush(session).aborted)
        assertEquals(before, pending().single())
        assertEquals(1, queue.flush(session).acknowledged)
        assertEquals(0, queue.flush(session).acknowledged)
        assertEquals(1, sent.size)
    }

    @Test fun rejectCachedAndMismatchedReceipts() = runBlocking {
        create()
        val before = pending().single()
        val good = ack(before)
        for (bad in listOf(null, good.copy(serverConfirmed = false), good.copy(workspaceId = "guest"),
            good.copy(entityId = "wrong"), good.copy(targetVersion = 2), good.copy(mutationId = "other"))) {
            assertEquals(1, outbox { bad }.flush(session).retained)
            assertEquals(before, pending().single())
        }
    }

    @Test fun switchedSessionAndReloginCannotAcknowledgeOldWork() = runBlocking {
        create()
        val queue = outbox {
            current = null
            current = OutboxSession(session.uid)
            ack(it)
        }
        assertTrue(queue.flush(session).aborted)
        assertTrue(queue.flush(session).aborted)
        current = OutboxSession("other")
        assertTrue(queue.flush(session).aborted)
        assertEquals(1, pending().size)
    }

    @Test fun concurrentFlushAndLateEdit() = runBlocking {
        val asset = create()
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val upload = async { outbox { started.complete(Unit); finish.await(); ack(it) }.flush(session) }
        try {
            withTimeout(10000) { started.await() }
            assertTrue(outbox { error("parallel upload") }.flush(session).aborted)
            repo.updateAsset(workspace, asset.id, 1, draft.copy(model = "Later"))
        } finally { finish.complete(Unit) }
        assertEquals(1, upload.await().acknowledged)
        assertEquals(2L, pending().single().targetVersion)
    }

    @Test fun cancelledTransportLeavesWorkAndReleasesLock() = runBlocking {
        create()
        val failed = runCatching { outbox { throw CancellationException("cancelled") }.flush(session) }
        assertTrue(failed.exceptionOrNull() is CancellationException)
        assertEquals(1, pending().size)
        assertEquals(1, outbox { ack(it) }.flush(session).acknowledged)
    }

    @Test fun rejectForeignOrMalformedPayloadAndVersionGaps() = runBlocking {
        create()
        val first = pending().single()
        val second = first.copy(mutationId = "next", baseVersion = 1, targetVersion = 2, operation = "UPDATE",
            payloadJson = JSONObject(first.payloadJson).put("version", 2).toString())
        val invalid = listOf(second.copy(payloadJson = "{}"),
            second.copy(payloadJson = JSONObject(second.payloadJson).put("ownerUid", "other").toString()),
            second.copy(payloadJson = JSONObject(second.payloadJson).put("workspaceId", "guest").toString()),
            second.copy(payloadJson = JSONObject(second.payloadJson).put("id", "other").toString()),
            second.copy(baseVersion = 2, targetVersion = 3, payloadJson = JSONObject(second.payloadJson).put("version", 3).toString()))
        for (bad in invalid) {
            dao.insertMutation(bad)
            assertEquals(2, outbox { error("unsafe chain") }.flush(session).retained)
            assertEquals(1, dao.deleteConfirmed(bad.mutationId, workspace, bad.entityId, bad.operation,
                bad.baseVersion, bad.targetVersion, bad.payloadJson, bad.createdAt))
        }
    }

    @Test fun conflictBlocksOnlyThatAsset() = runBlocking {
        val asset = create()
        repo.updateAsset(workspace, asset.id, 1, draft.copy(model = "Edited"))
        create(tag = "ASSET-2")
        var sent = 0
        val summary = outbox {
            sent++
            if (it.entityId == asset.id) null else ack(it)
        }.flush(session)
        assertEquals(2, sent)
        assertEquals(FlushSummary(1, 2, false), summary)
        assertTrue(pending().all { it.entityId == asset.id })
    }
}
