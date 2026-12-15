package com.example.data

import android.util.JsonReader
import android.util.JsonToken
import java.io.StringReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex

/** Create once per verified login. Never reuse an instance across sign-out. */
class OutboxSession(val uid: String)

data class SyncAck(
    val mutationId: String,
    val workspaceId: String,
    val entityId: String,
    val targetVersion: Long,
    val serverConfirmed: Boolean
)

data class FlushSummary(val acknowledged: Int, val retained: Int, val aborted: Boolean)

/**
 * Each send must atomically check the remote base version and deduplicate mutationId.
 * A null receipt means conflict or offline. Never acknowledge a local cache write.
 */
class AccountOutbox(
    private val dao: AssetDao,
    private val currentSession: () -> OutboxSession?,
    private val send: suspend (OutboxSession, SyncMutationEntity) -> SyncAck?
) {
    private companion object {
        val lock = Mutex()
        val id = Regex("[A-Za-z0-9_-]{1,128}")
    }

    suspend fun flush(session: OutboxSession): FlushSummary {
        if (session !== currentSession() || session.uid == "local" ||
            !id.matches(session.uid) || !lock.tryLock()) return FlushSummary(0, 0, true)
        try {
            val workspace = WorkspaceScope.Account(session.uid).id
            val rows = dao.pendingByVersion(workspace)
            var done = 0
            for (chain in rows.groupBy { it.entityId }.values) {
                // Validate the entire chain before uploading its first edit.
                if (!chain.all { valid(it, workspace, session.uid) } ||
                    chain.zipWithNext().any { (a, b) -> a.targetVersion != b.baseVersion }) continue

                for (row in chain) {
                    currentCoroutineContext().ensureActive()
                    if (session !== currentSession()) return FlushSummary(done, rows.size - done, true)
                    val receipt = try {
                        send(session, row)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: java.io.IOException) {
                        return FlushSummary(done, rows.size - done, true)
                    }
                    currentCoroutineContext().ensureActive()
                    if (session !== currentSession()) return FlushSummary(done, rows.size - done, true)
                    if (receipt == null || !receipt.serverConfirmed ||
                        receipt.mutationId != row.mutationId || receipt.workspaceId != workspace ||
                        receipt.entityId != row.entityId || receipt.targetVersion != row.targetVersion) break
                    val deleted = dao.deleteConfirmed(row.mutationId, workspace, row.entityId,
                        row.operation, row.baseVersion, row.targetVersion, row.payloadJson, row.createdAt)
                    if (deleted != 1) break
                    done++
                }
            }
            return FlushSummary(done, rows.size - done, false)
        } finally {
            lock.unlock()
        }
    }

    private fun valid(row: SyncMutationEntity, workspace: String, uid: String): Boolean {
        if (row.workspaceId != workspace || row.status != SyncMutationEntity.STATUS_PENDING ||
            row.entityType != "ASSET" || !id.matches(row.entityId) || !id.matches(row.mutationId) ||
            row.baseVersion !in 0L until Long.MAX_VALUE || row.targetVersion != row.baseVersion + 1L ||
            (row.baseVersion == 0L) != (row.operation == SyncMutationEntity.OP_CREATE)) return false
        val archived = when (row.operation) {
            SyncMutationEntity.OP_ARCHIVE -> true
            SyncMutationEntity.OP_CREATE, SyncMutationEntity.OP_UPDATE, SyncMutationEntity.OP_RESTORE -> false
            else -> return false
        }
        return try {
            JsonReader(StringReader(row.payloadJson)).use { json ->
                val seen = hashSetOf<String>()
                json.beginObject()
                while (json.hasNext()) {
                    val field = json.nextName()
                    check(seen.add(field))
                    when (field) {
                        "workspaceId" -> check(json.string() == workspace)
                        "ownerUid" -> check(json.string() == uid)
                        "id" -> check(json.string() == row.entityId)
                        "version" -> check(json.peek() == JsonToken.NUMBER && json.nextString().toLong() == row.targetVersion)
                        "isArchived" -> check(json.peek() == JsonToken.BOOLEAN && json.nextBoolean() == archived)
                        "assetTag", "manufacturer", "model" -> check(json.string().isNotBlank())
                        else -> json.skipValue()
                    }
                }
                json.endObject()
                json.peek() == JsonToken.END_DOCUMENT && seen.containsAll(listOf(
                    "id", "workspaceId", "version", "isArchived", "assetTag", "manufacturer", "model"
                ))
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun JsonReader.string(): String {
        check(peek() == JsonToken.STRING)
        return nextString()
    }
}
