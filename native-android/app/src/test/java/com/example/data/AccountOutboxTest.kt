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
@Config(sdk = [36])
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

    @Test fun validLeadingZeroSerialAndEmptyOptionalFields() = runBlocking {
        repo.createAsset(workspace, AssetDraft("TAG-01", "Maker", "Model", "00789", "", AssetCategory.LAPTOP, AssetAvailability.AVAILABLE))
        assertEquals(1, outbox { ack(it) }.flush(session).acknowledged)
    }

    @Test fun rejectMissingAndUnknownFields() = runBlocking {
        val asset1 = repo.createAsset(workspace, draft.copy(assetTag = "MISSING")) as AssetWriteResult.Success
        val m1 = dao.getPendingMutationsForWorkspace(workspace).first { it.entityId == asset1.asset.id }
        val json1 = JSONObject(m1.payloadJson)
        json1.remove("manufacturer")
        dao.deleteConfirmed(m1.mutationId, workspace, m1.entityId, m1.operation, m1.baseVersion, m1.targetVersion, m1.payloadJson, m1.createdAt)
        dao.insertMutation(m1.copy(payloadJson = json1.toString()))

        assertEquals(1, pending().size)
        assertEquals(1, outbox { error("should not upload") }.flush(session).retained)
    }

    @Test fun rejectUnknownField() = runBlocking {
        val asset2 = repo.createAsset(workspace, draft.copy(assetTag = "UNKNOWN")) as AssetWriteResult.Success
        val m2 = dao.getPendingMutationsForWorkspace(workspace).first { it.entityId == asset2.asset.id }
        val json2 = JSONObject(m2.payloadJson)
        json2.put("unknownField", "value")
        dao.deleteConfirmed(m2.mutationId, workspace, m2.entityId, m2.operation, m2.baseVersion, m2.targetVersion, m2.payloadJson, m2.createdAt)
        dao.insertMutation(m2.copy(payloadJson = json2.toString()))

        assertEquals(1, pending().size)
        assertEquals(1, outbox { error("should not upload") }.flush(session).retained)
    }

    @Test fun rejectTrailingJson() = runBlocking {
        val asset = repo.createAsset(workspace, draft.copy(assetTag = "TRAIL")) as AssetWriteResult.Success
        val m = dao.getPendingMutationsForWorkspace(workspace).first { it.entityId == asset.asset.id }
        val badPayload = m.payloadJson + "{\"extra\":true}"
        dao.deleteConfirmed(m.mutationId, workspace, m.entityId, m.operation, m.baseVersion, m.targetVersion, m.payloadJson, m.createdAt)
        dao.insertMutation(m.copy(payloadJson = badPayload))
        assertEquals(1, outbox { error("should not upload") }.flush(session).retained)
    }

    @Test fun rejectUpdatedAtMismatch() = runBlocking {
        val asset = repo.createAsset(workspace, draft.copy(assetTag = "TIME")) as AssetWriteResult.Success
        val m = dao.getPendingMutationsForWorkspace(workspace).first { it.entityId == asset.asset.id }
        val json = JSONObject(m.payloadJson)
        json.put("updatedAt", m.createdAt + 9999L)
        dao.deleteConfirmed(m.mutationId, workspace, m.entityId, m.operation, m.baseVersion, m.targetVersion, m.payloadJson, m.createdAt)
        dao.insertMutation(m.copy(payloadJson = json.toString()))
        assertEquals(1, outbox { error("should not upload") }.flush(session).retained)
    }

    @Test fun rejectInconsistentArchive() = runBlocking {
        val asset = repo.createAsset(workspace, draft.copy(assetTag = "ARCH")) as AssetWriteResult.Success
        val m = pending().single()
        val json = JSONObject(m.payloadJson)
        json.put("isArchived", true)
        json.put("archivedAt", JSONObject.NULL)
        dao.deleteConfirmed(m.mutationId, workspace, m.entityId, m.operation, m.baseVersion, m.targetVersion, m.payloadJson, m.createdAt)
        dao.insertMutation(m.copy(operation = SyncMutationEntity.OP_ARCHIVE, payloadJson = json.toString()))
        assertEquals(1, outbox { error("should not upload") }.flush(session).retained)
    }

    @Test fun rejectWrongNormalizedTag() = runBlocking {
        val asset = repo.createAsset(workspace, draft.copy(assetTag = "NORM")) as AssetWriteResult.Success
        val m = dao.getPendingMutationsForWorkspace(workspace).first { it.entityId == asset.asset.id }
        val json = JSONObject(m.payloadJson)
        json.put("normalizedTag", "wrong_tag")
        dao.deleteConfirmed(m.mutationId, workspace, m.entityId, m.operation, m.baseVersion, m.targetVersion, m.payloadJson, m.createdAt)
        dao.insertMutation(m.copy(payloadJson = json.toString()))
        assertEquals(1, outbox { error("should not upload") }.flush(session).retained)
    }

    @Test fun rejectStringLengthAndBlankViolations() = runBlocking {
        val asset = repo.createAsset(workspace, draft.copy(assetTag = "BLANK")) as AssetWriteResult.Success
        val m = dao.getPendingMutationsForWorkspace(workspace).first { it.entityId == asset.asset.id }
        val json = JSONObject(m.payloadJson)
        json.put("assetTag", "")
        dao.deleteConfirmed(m.mutationId, workspace, m.entityId, m.operation, m.baseVersion, m.targetVersion, m.payloadJson, m.createdAt)
        dao.insertMutation(m.copy(payloadJson = json.toString()))
        assertEquals(1, outbox { error("should not upload") }.flush(session).retained)
    }

    @Test fun rejectUnsupportedCategoryAndAvailability() = runBlocking {
        val asset = repo.createAsset(workspace, draft.copy(assetTag = "CAT")) as AssetWriteResult.Success
        val m = dao.getPendingMutationsForWorkspace(workspace).first { it.entityId == asset.asset.id }
        val json = JSONObject(m.payloadJson)
        json.put("category", "INVALID_CAT")
        dao.deleteConfirmed(m.mutationId, workspace, m.entityId, m.operation, m.baseVersion, m.targetVersion, m.payloadJson, m.createdAt)
        dao.insertMutation(m.copy(payloadJson = json.toString()))
        assertEquals(1, outbox { error("should not upload") }.flush(session).retained)
    }

    @Test fun rejectMismatchedOwnerUid() = runBlocking {
        val asset = repo.createAsset(workspace, draft.copy(assetTag = "OWNER")) as AssetWriteResult.Success
        val m = dao.getPendingMutationsForWorkspace(workspace).first { it.entityId == asset.asset.id }
        val json = JSONObject(m.payloadJson)
        json.put("ownerUid", "intruder")
        dao.deleteConfirmed(m.mutationId, workspace, m.entityId, m.operation, m.baseVersion, m.targetVersion, m.payloadJson, m.createdAt)
        dao.insertMutation(m.copy(payloadJson = json.toString()))
        assertEquals(1, outbox { error("should not upload") }.flush(session).retained)
    }


    @Test fun rejectDuplicateJsonField() = runBlocking {
        val asset = repo.createAsset(workspace, draft.copy(assetTag = "DUP")) as AssetWriteResult.Success
        val m = dao.getPendingMutationsForWorkspace(workspace).first { it.entityId == asset.asset.id }
        val raw = "{\"id\":\"${m.entityId}\",\"id\":\"${m.entityId}\",\"workspaceId\":\"$workspace\",\"assetTag\":\"DUP\",\"normalizedTag\":\"dup\",\"manufacturer\":\"Maker\",\"model\":\"Book\",\"serialNumber\":\"00091\",\"location\":\"Shelf\",\"category\":\"LAPTOP\",\"availability\":\"AVAILABLE\",\"isArchived\":false,\"archivedAt\":null,\"version\":1,\"createdAt\":${m.createdAt},\"updatedAt\":${m.createdAt}}"
        dao.deleteConfirmed(m.mutationId, workspace, m.entityId, m.operation, m.baseVersion, m.targetVersion, m.payloadJson, m.createdAt)
        dao.insertMutation(m.copy(payloadJson = raw))
        assertEquals(1, outbox { error("should not upload") }.flush(session).retained)
    }

    @Test fun rejectWrongJsonTypes() = runBlocking {
        val badTypes = listOf(
            mapOf("key" to "manufacturer", "val" to 123),
            mapOf("key" to "isArchived", "val" to "true"),
            mapOf("key" to "version", "val" to "1"),
            mapOf("key" to "archivedAt", "val" to true)
        )
        for ((idx, item) in badTypes.withIndex()) {
            val asset = repo.createAsset(workspace, draft.copy(assetTag = "TYP$idx")) as AssetWriteResult.Success
            val m = dao.getPendingMutationsForWorkspace(workspace).first { it.entityId == asset.asset.id }
            val json = JSONObject(m.payloadJson).put(item["key"] as String, item["val"])
            dao.deleteConfirmed(m.mutationId, workspace, m.entityId, m.operation, m.baseVersion, m.targetVersion, m.payloadJson, m.createdAt)
            val mut = m.copy(mutationId = "m-type-$idx", payloadJson = json.toString())
            dao.insertMutation(mut)
            assertEquals(1, outbox { error("should not upload") }.flush(session).retained)
            dao.deleteConfirmed(mut.mutationId, workspace, mut.entityId, mut.operation, mut.baseVersion, mut.targetVersion, mut.payloadJson, mut.createdAt)
        }
    }

    @Test fun rejectUnsafeTimestampsAndOrdering() { runBlocking {
        val asset1 = repo.createAsset(workspace, draft.copy(assetTag = "TIM1")) as AssetWriteResult.Success
        val m1 = dao.getPendingMutationsForWorkspace(workspace).first { it.entityId == asset1.asset.id }
        val json1 = JSONObject(m1.payloadJson).put("createdAt", -1L)
        dao.deleteConfirmed(m1.mutationId, workspace, m1.entityId, m1.operation, m1.baseVersion, m1.targetVersion, m1.payloadJson, m1.createdAt)
        val mut1 = m1.copy(payloadJson = json1.toString())
        dao.insertMutation(mut1)
        assertEquals(1, outbox { error("should not upload") }.flush(session).retained)
        dao.deleteConfirmed(mut1.mutationId, workspace, mut1.entityId, mut1.operation, mut1.baseVersion, mut1.targetVersion, mut1.payloadJson, mut1.createdAt)

        val asset2 = repo.createAsset(workspace, draft.copy(assetTag = "TIM2")) as AssetWriteResult.Success
        val m2 = dao.getPendingMutationsForWorkspace(workspace).first { it.entityId == asset2.asset.id }
        val json2 = JSONObject(m2.payloadJson).put("createdAt", 2000L).put("updatedAt", 1000L)
        dao.deleteConfirmed(m2.mutationId, workspace, m2.entityId, m2.operation, m2.baseVersion, m2.targetVersion, m2.payloadJson, m2.createdAt)
        val mut2 = m2.copy(payloadJson = json2.toString())
        dao.insertMutation(mut2)
        assertEquals(1, outbox { error("should not upload") }.flush(session).retained)
        dao.deleteConfirmed(mut2.mutationId, workspace, mut2.entityId, mut2.operation, mut2.baseVersion, mut2.targetVersion, mut2.payloadJson, mut2.createdAt)
    }}

    @Test fun rejectInvalidArchivedAtRange() { runBlocking {
        val asset = repo.createAsset(workspace, draft.copy(assetTag = "ARCHR")) as AssetWriteResult.Success
        val m = pending().single()
        val json = JSONObject(m.payloadJson).put("isArchived", true).put("archivedAt", m.createdAt - 1L)
        dao.deleteConfirmed(m.mutationId, workspace, m.entityId, m.operation, m.baseVersion, m.targetVersion, m.payloadJson, m.createdAt)
        val mut = m.copy(operation = SyncMutationEntity.OP_ARCHIVE, payloadJson = json.toString())
        dao.insertMutation(mut)
        assertEquals(1, outbox { error("should not upload") }.flush(session).retained)
        dao.deleteConfirmed(mut.mutationId, workspace, mut.entityId, mut.operation, mut.baseVersion, mut.targetVersion, mut.payloadJson, mut.createdAt)
    }}

    @Test fun rejectUnsupportedAvailability() { runBlocking {
        val asset = repo.createAsset(workspace, draft.copy(assetTag = "AVAIL")) as AssetWriteResult.Success
        val m = dao.getPendingMutationsForWorkspace(workspace).first { it.entityId == asset.asset.id }
        val json = JSONObject(m.payloadJson).put("availability", "BAD_AVAIL")
        dao.deleteConfirmed(m.mutationId, workspace, m.entityId, m.operation, m.baseVersion, m.targetVersion, m.payloadJson, m.createdAt)
        val mut = m.copy(payloadJson = json.toString())
        dao.insertMutation(mut)
        assertEquals(1, outbox { error("should not upload") }.flush(session).retained)
        dao.deleteConfirmed(mut.mutationId, workspace, mut.entityId, mut.operation, mut.baseVersion, mut.targetVersion, mut.payloadJson, mut.createdAt)
    }}

    @Test fun rejectOverlengthBoundaries() { runBlocking {
        val assets = listOf(
            Triple("LEN1", "assetTag", "A".repeat(81)),
            Triple("LEN2", "manufacturer", "M".repeat(121)),
            Triple("LEN3", "model", "Mo".repeat(81)),
            Triple("LEN4", "serialNumber", "S".repeat(129)),
            Triple("LEN5", "location", "L".repeat(201))
        )
        for ((tag, field, value) in assets) {
            val asset = repo.createAsset(workspace, draft.copy(assetTag = tag)) as AssetWriteResult.Success
            val m = dao.getPendingMutationsForWorkspace(workspace).first { it.entityId == asset.asset.id }
            val json = JSONObject(m.payloadJson).put(field, value)
            dao.deleteConfirmed(m.mutationId, workspace, m.entityId, m.operation, m.baseVersion, m.targetVersion, m.payloadJson, m.createdAt)
            val mut = m.copy(payloadJson = json.toString())
            dao.insertMutation(mut)
            assertEquals(1, outbox { error("should not upload") }.flush(session).retained)
            dao.deleteConfirmed(mut.mutationId, workspace, mut.entityId, mut.operation, mut.baseVersion, mut.targetVersion, mut.payloadJson, mut.createdAt)
        }
    }}

    @Test fun optionalSerialAndLocationNullWithLeadingZero() = runBlocking {
        val asset = repo.createAsset(workspace, AssetDraft("TAG-LZ", "Maker", "Model", "00123", "", AssetCategory.LAPTOP, AssetAvailability.AVAILABLE)) as AssetWriteResult.Success
        val m = dao.getPendingMutationsForWorkspace(workspace).first { it.entityId == asset.asset.id }
        val json = JSONObject(m.payloadJson).put("serialNumber", JSONObject.NULL).put("location", JSONObject.NULL)
        dao.deleteConfirmed(m.mutationId, workspace, m.entityId, m.operation, m.baseVersion, m.targetVersion, m.payloadJson, m.createdAt)
        dao.insertMutation(m.copy(payloadJson = json.toString()))
        assertEquals(1, outbox { ack(it) }.flush(session).acknowledged)
    }

    @Test fun explicitRepositoryShapedCreateUpdateArchiveRestoreChain() = runBlocking {
        val asset = create()
        repo.updateAsset(workspace, asset.id, 1, draft.copy(model = "Updated"))
        repo.setArchived(workspace, asset.id, 2, true)
        repo.setArchived(workspace, asset.id, 3, false)

        val mutations = pending()
        assertEquals(4, mutations.size)
        assertEquals(SyncMutationEntity.OP_CREATE, mutations[0].operation)
        assertEquals(SyncMutationEntity.OP_UPDATE, mutations[1].operation)
        assertEquals(SyncMutationEntity.OP_ARCHIVE, mutations[2].operation)
        assertEquals(SyncMutationEntity.OP_RESTORE, mutations[3].operation)

        val acknowledgedOps = mutableListOf<String>()
        val summary = outbox {
            acknowledgedOps += it.operation
            ack(it)
        }.flush(session)

        assertEquals(FlushSummary(4, 0, false), summary)
        assertEquals(listOf("CREATE", "UPDATE", "ARCHIVE", "RESTORE"), acknowledgedOps)
        assertTrue(pending().isEmpty())
    }

    @Test fun invalidNumericArchiveTimeCannotMasqueradeAsNull() = runBlocking {
        create()
        val original = pending().single()
        var row = original
        var sends = 0
        val queue = outbox { sends++; ack(it) }
        val template = JSONObject(original.payloadJson).put("archivedAt", "TIME").toString()
        for (number in listOf("1.5", "9223372036854775808", "-9223372036854775809")) {
            assertEquals(1, dao.deleteConfirmed(row.mutationId, workspace, row.entityId, row.operation,
                row.baseVersion, row.targetVersion, row.payloadJson, row.createdAt))
            row = original.copy(payloadJson = template.replace("\"TIME\"", number))
            dao.insertMutation(row)
            assertEquals(FlushSummary(0, 1, false), queue.flush(session))
            assertEquals(0, sends)
            assertEquals(row, pending().single())
        }
        assertEquals(1, dao.deleteConfirmed(row.mutationId, workspace, row.entityId, row.operation,
            row.baseVersion, row.targetVersion, row.payloadJson, row.createdAt))
        dao.insertMutation(original)
        assertEquals(FlushSummary(1, 0, false), queue.flush(session))
        assertEquals(1, sends)
        assertTrue(pending().isEmpty())
    }

    @Test fun legacyRetryAfterLostReceiptWritesOnce() = runBlocking {
        val asset = create()
        assertEquals(1, outbox { ack(it) }.flush(session).acknowledged)
        repo.updateAsset(workspace, asset.id, 1, draft.copy(location = "Desk"))
        val row = pending().single()
        var remote = mapOf<String, Any>("id" to asset.id, "ownerUid" to session.uid,
            "version" to 1.0, "updatedAt" to asset.updatedAt.toDouble(), "deleted" to false,
            "status" to "available", "custodyHistory" to emptyList<String>(),
            "maintenanceHistory" to emptyList<String>(), "notes" to "keep")
        var writes = 0
        lateinit var queue: AccountOutbox
        queue = outbox { op ->
            val fields = requireNotNull(queue.legacyTransactionFields(session, op, remote))
            if (fields.isEmpty()) ack(op) else {
                writes++
                remote = remote + fields + mapOf("updatedByDevice" to op.mutationId,
                    "version" to op.targetVersion.toDouble(), "updatedAt" to op.createdAt.toDouble())
                throw java.io.IOException("lost receipt")
            }
        }
        assertEquals(FlushSummary(0, 1, true), queue.flush(session))
        assertEquals(row, pending().single())
        for (change in listOf("version" to 1L, "updatedByDevice" to "other", "ownerUid" to "other",
            "location" to "Elsewhere", "updatedAt" to row.createdAt - 1L, "deleted" to true)) {
            assertNull(queue.legacyTransactionFields(session, row, remote + change))
        }
        assertEquals(FlushSummary(1, 0, false), queue.flush(session))
        assertEquals(1, writes)
        assertEquals("keep", remote["notes"])
        assertTrue(pending().isEmpty())
    }

    @Test fun nonCustodyStatusesUploadOnCreateAndEdit() = runBlocking {
        val asset = (repo.createAsset(workspace, draft.copy(availability = AssetAvailability.MAINTENANCE))
            as AssetWriteResult.Success).asset
        val queue = outbox { ack(it) }
        val create = pending().single()
        val created = requireNotNull(queue.legacyCreateFields(session, create, null, mutableMapOf()))
        assertEquals("maintenance", created["status"])
        assertEquals(1, queue.flush(session).acknowledged)
        repo.updateAsset(workspace, asset.id, 1, draft.copy(availability = AssetAvailability.RETIRED))
        val row = pending().single()
        val remote = mapOf<String, Any>("id" to asset.id, "ownerUid" to session.uid,
            "version" to 1L, "updatedAt" to asset.updatedAt, "deleted" to false,
            "status" to "maintenance", "custodyHistory" to emptyList<String>(),
            "maintenanceHistory" to emptyList<String>())
        val fields = requireNotNull(queue.legacyUpdateFields(session, row, remote))
        assertEquals("retired", fields["status"])
        // An unchanged status is not resent; a device in remote custody never moves from here.
        assertFalse("status" in requireNotNull(queue.legacyUpdateFields(session, row, remote + ("status" to "retired"))))
        assertNull(queue.legacyUpdateFields(session, row, remote + ("status" to "in_use")))
    }

    @Test fun archiveAndRestoreUploadAsReversibleFlags() = runBlocking {
        val asset = create()
        val queue = outbox { ack(it) }
        assertEquals(1, queue.flush(session).acknowledged)
        val base = mapOf<String, Any>("id" to asset.id, "ownerUid" to session.uid,
            "version" to 1L, "updatedAt" to asset.updatedAt, "deleted" to false,
            "status" to "available", "custodyHistory" to emptyList<String>(),
            "maintenanceHistory" to emptyList<String>())
        assertTrue(repo.setDeviceArchived(WorkspaceScope.Account(session.uid), asset.id, 1, true) is AssetWriteResult.Success)
        val archive = pending().single()
        assertEquals(SyncMutationEntity.OP_ARCHIVE, archive.operation)
        val fields = requireNotNull(queue.legacyUpdateFields(session, archive, base))
        assertEquals(true, fields["archived"])
        assertEquals(archive.createdAt, fields["archivedAt"])
        assertEquals(archive.createdAt, fields["updatedAt"])
        // Never archive an already archived record.
        assertNull(queue.legacyUpdateFields(session, archive, base + ("archived" to true)))
        assertEquals(1, queue.flush(session).acknowledged)
        assertTrue(repo.setDeviceArchived(WorkspaceScope.Account(session.uid), asset.id, 2, false) is AssetWriteResult.Success)
        val restore = pending().single()
        val remote = base + mapOf("version" to 2L, "updatedAt" to archive.createdAt, "archived" to true,
            "archivedAt" to archive.createdAt)
        val back = requireNotNull(queue.legacyUpdateFields(session, restore, remote))
        assertEquals(false, back["archived"])
        assertEquals(0L, back["archivedAt"])
        // A restore needs an archived cloud record; an edit never touches an archived one.
        assertNull(queue.legacyUpdateFields(session, restore, base + ("version" to 2L)))
    }

    @Test fun legacyNumbersRejectLossyConversions() {
        assertEquals(1L, legacySafeInteger(1))
        assertEquals(9_007_199_254_740_991L, legacySafeInteger(9_007_199_254_740_991.0))
        for (value in listOf(null, "1", -1L, 1.5, Double.NaN, Double.POSITIVE_INFINITY,
            9_007_199_254_740_992.0, Long.MAX_VALUE)) assertNull(legacySafeInteger(value))
    }

    @Test fun legacyUpdatePreservesHistoryAndRejectsUnsafeMerges() = runBlocking {
        val asset = create()
        val queue = outbox { ack(it) }
        val initial = pending().single()
        val remote = mapOf<String, Any>("id" to asset.id, "ownerUid" to session.uid,
            "version" to 1L, "updatedAt" to asset.updatedAt, "deleted" to false,
            "status" to "available", "custodyHistory" to listOf(mapOf("id" to "transfer")),
            "maintenanceHistory" to listOf(mapOf("id" to "repair")), "notes" to "keep")
        assertNull(queue.legacyUpdateFields(session, initial, remote))
        assertEquals(1, queue.flush(session).acknowledged)
        repo.updateAsset(workspace, asset.id, 1, draft.copy(location = "Desk"))
        val row = pending().single()
        val fields = requireNotNull(queue.legacyUpdateFields(session, row, remote))
        assertEquals(setOf("tag", "serialNumber", "manufacturer", "model", "location", "category",
            "version", "updatedAt"), fields.keys)
        assertEquals("Desk", fields["location"])
        assertEquals("00091", fields["serialNumber"])
        assertEquals("laptop", fields["category"])
        assertEquals(2L, fields["version"])
        for (change in listOf("ownerUid" to "other", "id" to "other", "version" to 2L,
            "deleted" to true, "deletedAt" to 1L, "status" to "in_use",
            "updatedAt" to row.createdAt + 1L, "custodyHistory" to false)) {
            assertNull(queue.legacyUpdateFields(session, row, remote + change))
        }
        current = OutboxSession(session.uid)
        assertNull(queue.legacyUpdateFields(session, row, remote))
        assertEquals(row, pending().single())
    }

    @Test fun newAvailableAssetRetriesOnceAfterLostReceipt() = runBlocking {
        val asset = create()
        val before = pending().single()
        var server: Map<String, Any?>? = null
        var writes = 0
        lateinit var queue: AccountOutbox
        queue = outbox { row ->
            val tags = if (server == null) emptyMap() else mapOf(asset.normalizedTag to asset.id)
            val fields = requireNotNull(queue.legacyCreateFields(session, row, server, tags))
            if (fields.isEmpty()) ack(row) else {
                writes++
                server = fields + mapOf("serverCreatedAt" to 1L, "serverUpdatedAt" to 1L)
                throw java.io.IOException("lost receipt")
            }
        }
        assertEquals(FlushSummary(0, 1, true), queue.flush(session))
        assertEquals(before, pending().single())
        val saved = requireNotNull(server)
        assertEquals(asset.id, saved["id"])
        assertEquals(session.uid, saved["ownerUid"])
        assertEquals("00091", saved["serialNumber"])
        assertEquals("1970-01-01", saved["purchaseDate"])
        assertEquals("available", saved["status"])
        assertEquals("laptop", saved["category"])
        assertEquals(36L, saved["lifespanMonths"])
        assertEquals(before.mutationId, saved["updatedByDevice"])
        assertEquals(FlushSummary(1, 0, false), queue.flush(session))
        assertEquals(1, writes)
        assertTrue(pending().isEmpty())
    }

    @Test fun createRejectsDuplicateTagStaleSessionOrDisappearingRecord() = runBlocking {
        val asset = create()
        val row = pending().single()
        val queue = outbox { null }
        assertNull(queue.legacyCreateFields(session, row, null, mapOf(asset.normalizedTag to "other")))
        assertNull(queue.legacyCreateFields(session, row, null, mapOf("another" to asset.id)))
        assertNull(queue.legacyCreateFields(session, row.copy(workspaceId = "guest"), null, emptyMap()))
        assertNull(queue.legacyCreateFields(session, row.copy(targetVersion = 2), null, emptyMap()))
        current = OutboxSession(session.uid)
        assertNull(queue.legacyCreateFields(session, row, null, emptyMap()))
        assertEquals(row, pending().single())
    }

    @Test fun createNeverReplacesDifferentOrDeletedDocument() = runBlocking {
        create()
        val row = pending().single()
        val queue = outbox { null }
        val first = requireNotNull(queue.legacyCreateFields(session, row, null, emptyMap()))
        val saved = first + mapOf("serverCreatedAt" to 1L, "serverUpdatedAt" to 1L)
        assertNull(queue.legacyCreateFields(session, row, first, emptyMap()))
        for (change in listOf("id" to "other", "ownerUid" to "foreign", "updatedByDevice" to "other",
            "deleted" to true, "deletedAt" to 1L, "location" to "Moved", "version" to 2L,
            "custodyHistory" to listOf("existing"), "updatedAt" to 1.5, "notes" to "keep")) {
            assertNull(queue.legacyCreateFields(session, row, saved + change, emptyMap()))
        }
        assertEquals(row, pending().single())
    }

    @Test fun createDefersCustodyAndRejectsUnsafeTimestamps() = runBlocking {
        create()
        val row = pending().single()
        val queue = outbox { null }
        val assigned = JSONObject(row.payloadJson).put("availability", "ASSIGNED").toString()
        assertNull(queue.legacyCreateFields(session, row.copy(payloadJson = assigned), null, emptyMap()))
        val unsafe = 9_007_199_254_740_992L
        val json = JSONObject(row.payloadJson).put("updatedAt", unsafe).put("createdAt", unsafe)
        assertNull(queue.legacyCreateFields(session, row.copy(createdAt = unsafe, payloadJson = json.toString()), null, emptyMap()))
        assertEquals(row, pending().single())
    }

    @Test fun occupiedRenameStaysQueuedUntilTagIsReleased() = runBlocking {
        val asset = create()
        outbox { ack(it) }.flush(session)
        repo.updateAsset(workspace, asset.id, 1, draft.copy(assetTag = "LT-10"))
        val row = pending().single()
        val remote = mapOf("id" to asset.id, "tag" to "LT-09", "ownerUid" to session.uid,
            "version" to 1L, "updatedAt" to asset.updatedAt, "deleted" to false, "status" to "available",
            "custodyHistory" to emptyList<String>(), "maintenanceHistory" to emptyList<String>())
        val target = AssetValidator.normalizeTag("lt-10")
        val occupied = mutableMapOf(asset.normalizedTag to asset.id, target to "other")
        lateinit var queue: AccountOutbox
        queue = outbox { op ->
            queue.checkedEdit(session, op, remote, occupied)?.let {
                queue.rememberCommit(op, occupied)
                ack(op)
            }
        }
        assertEquals(FlushSummary(0, 1, false), queue.flush(session))
        assertEquals(row, pending().single())
        assertEquals("other", occupied[target])
        occupied.remove(target)
        assertNull(queue.checkedEdit(session, row, remote, emptyMap()))
        assertNull(queue.checkedEdit(session, row, remote + ("tag" to "Moved"), occupied))
        assertEquals(FlushSummary(1, 0, false), queue.flush(session))
        assertEquals(mapOf(target to asset.id), occupied)
    }

    @Test fun createThenRenameTracksConfirmedTagsAndReplay() = runBlocking {
        val asset = create()
        repo.updateAsset(workspace, asset.id, 1, draft.copy(assetTag = "LT-11"))
        val (first, edit) = pending()
        val queue = outbox { null }
        val occupied = mutableMapOf("unrelated" to "other")
        val remote = requireNotNull(queue.legacyCreateFields(session, first, null, occupied))
        queue.rememberCommit(first, occupied)
        val fields = requireNotNull(queue.checkedEdit(session, edit, remote, occupied))
        assertEquals("LT-11", fields["tag"])
        assertEquals(asset.id, occupied[asset.normalizedTag])
        val saved = remote + fields + ("updatedByDevice" to edit.mutationId)
        assertNull(queue.checkedEdit(session, edit, saved, occupied))
        queue.rememberCommit(edit, occupied)
        assertTrue(requireNotNull(queue.checkedEdit(session, edit, saved, occupied)).isEmpty())
        assertEquals("other", occupied["unrelated"])
        assertFalse(occupied.containsKey(asset.normalizedTag))
        assertEquals(asset.id, occupied[AssetValidator.normalizeTag("LT-11")])
    }

    @Test fun clearedOptionalEditFieldsNeverBecomeLiteralNull() = runBlocking {
        val asset = create()
        repo.updateAsset(workspace, asset.id, 1, draft.copy(model = "Revised"))
        val (first, edit) = pending()
        val queue = outbox { null }
        val remote = requireNotNull(queue.legacyCreateFields(session, first, null, emptyMap()))
        val json = JSONObject(edit.payloadJson).put("serialNumber", JSONObject.NULL).put("location", JSONObject.NULL)
        val fields = requireNotNull(queue.checkedEdit(session, edit.copy(payloadJson = json.toString()),
            remote, mapOf(asset.normalizedTag to asset.id)))
        assertEquals("", fields["serialNumber"])
        assertEquals("", fields["location"])
        assertEquals("Revised", fields["model"])
    }

    @Test fun confirmWriteSimulatedReplayAndCollisionRace() = runBlocking {
        val asset = create()
        val row = pending().single()
        val occupied = mutableMapOf<String, String>()
        var attempts = 0
        lateinit var queue: AccountOutbox
        queue = outbox { op ->
            attempts++
            val fields = requireNotNull(queue.legacyCreateFields(session, op, null, occupied))
            val baseDoc = fields + mapOf("serverCreatedAt" to 1L, "serverUpdatedAt" to 1L)
            val postBatch = if (attempts == 1) {
                LegacyAssetBatch(session.uid, false, false, true, listOf(
                    LegacyDocument(op.entityId, baseDoc),
                    LegacyDocument("other_doc", baseDoc + mapOf("id" to "other_doc"))
                ))
            } else if (attempts == 2) {
                LegacyAssetBatch(session.uid, false, false, true, listOf(
                    LegacyDocument(op.entityId, baseDoc + mapOf("updatedByDevice" to "mismatched"))
                ))
            } else {
                LegacyAssetBatch(session.uid, false, false, true, listOf(
                    LegacyDocument(op.entityId, baseDoc)
                ))
            }
            LegacyFirestoreSource.confirmWrite(postBatch, session, op, queue, occupied)
            ack(op)
        }
        assertTrue(queue.flush(session).aborted)
        assertEquals(row, pending().single())

        assertTrue(queue.flush(session).aborted)
        assertEquals(row, pending().single())

        assertEquals(1, queue.flush(session).acknowledged)
        assertTrue(pending().isEmpty())
        assertEquals(0, queue.flush(session).acknowledged)
        assertEquals(3, attempts)
    }
}
