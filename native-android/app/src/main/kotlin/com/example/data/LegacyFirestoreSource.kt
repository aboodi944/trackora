package com.example.data

import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Server query for the authenticated Trackora 2.0 account. */
internal data class LegacyReadRequest(
    val project: String, val database: String, val path: String,
    val field: String, val uid: String, val source: Source
)

internal class LegacyFirestoreSource(
    private val projectId: () -> String?,
    private val authenticatedUid: () -> String?,
    private val currentSession: () -> OutboxSession?,
    private val fetch: suspend (LegacyReadRequest) -> LegacyAssetBatch
) {
    private fun valid(session: OutboxSession): Boolean =
        currentSession() === session && session.uid != "local" && ID.matches(session.uid) &&
            projectId() == PROJECT && authenticatedUid() == session.uid

    suspend fun fetchBatch(session: OutboxSession): LegacyAssetBatch? {
        currentCoroutineContext().ensureActive()
        if (!valid(session)) return null
        val uid = session.uid
        val result = fetch(LegacyReadRequest(PROJECT, DATABASE, "trackoraV2/$uid/assets", "ownerUid", uid, Source.SERVER))
        currentCoroutineContext().ensureActive()
        if (!valid(session)) return null
        // LegacyAssetReader distinguishes an unverified snapshot from a stale session.
        return result
    }

    internal data class Identity(val project: String?, val pkg: String, val uid: String?,
        val verified: Boolean, val anonymous: Boolean, val google: Boolean,
        val releaseRestore: Boolean = false)
    internal data class Evidence(val subject: String?, val provider: String?, val verified: Boolean)

    companion object {
        private val PROJECT = com.example.BuildConfig.LEGACY_PROJECT
        private val DATABASE = com.example.BuildConfig.LEGACY_DATABASE
        private val ID = Regex("[A-Za-z0-9_-]{1,128}")

        private fun isReleasePackage(): Boolean =
            FirebaseApp.getInstance().applicationContext.packageName == "com.trackora.itassets"

        // The debug package keeps its own reader; the Play package uses the release-eligible one.
        fun reader(db: AppDatabase, session: () -> OutboxSession?): LegacyAssetReader =
            createReader(db, session, releaseRestore = isReleasePackage())

        internal fun releaseEligible(pkg: String, flags: Int, configured: Boolean): Boolean =
            configured && pkg == "com.trackora.itassets" &&
                flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0

        suspend fun restoreAccount(db: AppDatabase, expected: OutboxSession,
            session: () -> OutboxSession?): RestoreResult {
            if (session() !== expected) return RestoreResult.Failed.SESSION
            return createReader(db, session, releaseRestore = true).fetchAndRestore(expected)
        }

        private fun createReader(db: AppDatabase, session: () -> OutboxSession?,
            releaseRestore: Boolean): LegacyAssetReader {
            require(com.example.BuildConfig.LEGACY_CONFIGURED) { "Account backend is unconfigured" }
            val app = FirebaseApp.getInstance()
            val context = app.applicationContext
            require(app.options.projectId == PROJECT)
            if (releaseRestore) {
                require(releaseEligible(context.packageName, context.applicationInfo.flags,
                    com.example.BuildConfig.LEGACY_CONFIGURED))
            } else {
                require(context.packageName == "com.trackora.itassets.debug")
            }
            val auth = FirebaseAuth.getInstance(app)
            val originalUser = auth.currentUser
            return guardedReader(db, session, identity = {
                val user = auth.currentUser?.takeIf { it === originalUser }
                Identity(app.options.projectId, context.packageName, user?.uid,
                    user?.isEmailVerified == true, user?.isAnonymous != false,
                    user?.providerData?.any { it.providerId == GoogleAuthProvider.PROVIDER_ID } == true,
                    releaseRestore)
            }, refresh = { expected ->
                val user = auth.currentUser
                if (user == null || user !== originalUser || user.uid != expected.uid) null else
                    suspendCancellableCoroutine<Evidence?> { cont ->
                        user.getIdToken(true).addOnCompleteListener { task ->
                            if (cont.isActive) when {
                                task.isCanceled -> cont.cancel()
                                !task.isSuccessful -> cont.resumeWithException(task.exception ?: java.io.IOException())
                                auth.currentUser !== user -> cont.resume(null)
                                else -> {
                                    val result = task.result
                                    cont.resume(Evidence(result.claims["sub"] as? String,
                                        result.signInProvider, result.claims["email_verified"] == true))
                                }
                            }
                        }
                    }
            }, fetch = { serverBatch(app, it) })
        }

        internal fun guardedReader(db: AppDatabase, session: () -> OutboxSession?,
            identity: () -> Identity, refresh: suspend (OutboxSession) -> Evidence?,
            fetch: suspend (LegacyReadRequest) -> LegacyAssetBatch): LegacyAssetReader {
            val verified: () -> OutboxSession? = {
                session()?.takeIf { current ->
                    val who = identity()
                    canReadLegacy(current, session(), who.project, who.pkg, who.uid,
                        who.verified, who.anonymous, who.google, who.releaseRestore)
                }
            }
            val source = LegacyFirestoreSource({ identity().project }, { identity().uid }, verified, fetch)
            return LegacyAssetReader(AccountRestore(db, verified), verified, FinancialsRepository(db)) { expected ->
                currentCoroutineContext().ensureActive()
                if (verified() !== expected) return@LegacyAssetReader null
                val proof = refresh(expected)
                currentCoroutineContext().ensureActive()
                if (verified() !== expected || proof == null || proof.subject != expected.uid ||
                    !proof.verified || proof.provider != GoogleAuthProvider.PROVIDER_ID) return@LegacyAssetReader null
                source.fetchBatch(expected)
            }
        }

        private suspend fun <T> com.google.android.gms.tasks.Task<T>.resultOrThrow(): T =
            suspendCancellableCoroutine { c ->
                addOnCompleteListener { task ->
                    if (c.isActive) when {
                        task.isCanceled -> c.cancel()
                        task.isSuccessful -> c.resume(task.result)
                        else -> c.resumeWithException(task.exception ?: java.io.IOException())
                    }
                }
            }

        internal val UPLOADED_OPERATIONS = setOf(SyncMutationEntity.OP_CREATE, SyncMutationEntity.OP_UPDATE,
            SyncMutationEntity.OP_ARCHIVE, SyncMutationEntity.OP_RESTORE)

        internal fun confirmedTags(batch: LegacyAssetBatch, uid: String): MutableMap<String, String>? {
            if (batch.ownerUid != uid || !batch.complete || batch.hasPendingWrites || batch.fromCache) return null
            val occupied = mutableMapOf<String, String>()
            val seenIds = mutableSetOf<String>()
            for (doc in batch.documents) {
                val id = doc.id
                if (!ID.matches(id) || !seenIds.add(id)) return null
                val data = doc.fields
                if (data["id"] != id || data["ownerUid"] != uid) return null
                // Never free a tag based on an invalid server record.
                if (legacySafeInteger(data["version"])?.takeIf { it >= 1L } == null ||
                    legacySafeInteger(data["updatedAt"]) == null) return null
                if (data["deleted"] == true) {
                    if ("deletedAt" in data && legacySafeInteger(data["deletedAt"]) == null) return null
                    continue
                }
                if (data["deleted"] != false || "deletedAt" in data) return null
                val tag = data["tag"] as? String ?: return null
                if (tag.isBlank() || tag.trim().length > 80) return null
                val norm = AssetValidator.normalizeTag(tag)
                if (occupied.put(norm, id) != null) return null
            }
            return occupied
        }

        internal fun confirmWrite(
            postBatch: LegacyAssetBatch,
            owner: OutboxSession,
            row: SyncMutationEntity,
            queue: AccountOutbox,
            occupied: MutableMap<String, String>
        ) {
            val create = row.operation == SyncMutationEntity.OP_CREATE
            val freshMap = confirmedTags(postBatch, owner.uid) ?: throw java.io.IOException()
            val postDoc = postBatch.documents.find { it.id == row.entityId }?.fields ?: throw java.io.IOException()
            val replay = if (create) {
                queue.legacyCreateFields(owner, row, postDoc, freshMap)
            } else {
                queue.checkedEdit(owner, row, postDoc, freshMap)
            }
            if (replay?.isEmpty() != true) throw java.io.IOException()
            occupied.clear()
            occupied.putAll(freshMap)
        }

        // Only new or renamed tags need a reservation. Never retry without it.
        internal fun tagDigest(tag: String): String =
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(AssetValidator.normalizeTag(tag).toByteArray(Charsets.UTF_8))
                .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

        internal fun reserveTag(id: String, previous: String?, next: String,
            active: () -> Boolean, read: (String) -> Map<String, Any?>?,
            reserve: (String) -> Unit, release: (String) -> Unit): Boolean {
            if (!active() || !ID.matches(id) || next.isBlank() || next.length > 80 ||
                next != AssetValidator.trimTag(next) || previous?.isBlank() == true) return false
            val destination = tagDigest(next)
            val source = previous?.let { tagDigest(it) }
            if (source == destination) return read(destination) == mapOf("assetId" to id) && active()
            if (read(destination) != null || !active()) return false
            if (source != null && (read(source) != mapOf("assetId" to id) || !active())) return false
            reserve(destination)
            if (source != null) release(source)
            check(active()) { "Stale reservation session" }
            return true
        }

        suspend fun syncExisting(db: AppDatabase, session: OutboxSession,
            active: () -> OutboxSession?): SyncOutcome {
            val reader = reader(db, active)
            val app = FirebaseApp.getInstance()
            val auth = FirebaseAuth.getInstance(app)
            val user = auth.currentUser ?: return SyncOutcome.RETRY
            val job = currentCoroutineContext()[kotlinx.coroutines.Job] ?: return SyncOutcome.RETRY
            fun current() = active()?.takeIf {
                job.isActive && it === session && auth.currentUser === user &&
                    canReadLegacy(session, it, app.options.projectId, app.applicationContext.packageName,
                        user.uid, user.isEmailVerified, user.isAnonymous,
                        user.providerData.any { info -> info.providerId == GoogleAuthProvider.PROVIDER_ID },
                        releaseRestore = isReleasePackage())
            }
            if (current() == null) return SyncOutcome.RETRY
            val proof = user.getIdToken(true).resultOrThrow()
            if (current() == null || proof.claims["sub"] != session.uid ||
                proof.claims["email_verified"] != true || proof.signInProvider != GoogleAuthProvider.PROVIDER_ID) return SyncOutcome.RETRY
            val store = FirebaseFirestore.getInstance(app, DATABASE)
            val occupied = mutableMapOf<String, String>()
            val hasUploads = db.assetDao().pendingByVersion(WorkspaceScope.Account(session.uid).id)
                .any { it.operation in UPLOADED_OPERATIONS }
            if (hasUploads) {
                val batch = serverBatch(app, LegacyReadRequest(PROJECT, DATABASE,
                    "trackoraV2/${session.uid}/assets", "ownerUid", session.uid, Source.SERVER))
                if (current() == null) return SyncOutcome.RETRY
                val initial = confirmedTags(batch, session.uid) ?: return SyncOutcome.RETRY
                occupied.putAll(initial)
            }
            lateinit var queue: AccountOutbox
            queue = AccountOutbox(db.assetDao(), ::current) send@{ owner, row ->
                if (current() !== owner) return@send null
                val create = row.operation == SyncMutationEntity.OP_CREATE
                if (!hasUploads || row.operation !in UPLOADED_OPERATIONS) return@send null
                val ref = store.collection("trackoraV2").document(owner.uid).collection("assets").document(row.entityId)
                val claims = store.collection("trackoraV2").document(owner.uid).collection("tagClaims")
                val attempt = store.runTransaction { tx ->
                    fun replayClaim(data: Map<String, Any?>?): Boolean {
                        val tag = data?.get("tag") as? String ?: return false
                        return reserveTag(row.entityId, tag, tag, { current() === owner },
                            { key -> tx.get(claims.document(key)).data },
                            { error("Replay cannot reserve") }, { error("Replay cannot release") })
                    }
                    fun claim(old: String?, fields: Map<String, Any>): Boolean {
                        val tag = fields["tag"] as? String ?: return false
                        return reserveTag(row.entityId, old, tag, { current() === owner },
                            { key -> tx.get(claims.document(key)).data },
                            { key -> tx.set(claims.document(key), mapOf("assetId" to row.entityId)) },
                            { key -> tx.delete(claims.document(key)) })
                    }
                    if (current() !== owner) return@runTransaction false
                    val snapshot = tx.get(ref)
                    if (current() !== owner) return@runTransaction false
                    if (create) {
                        val existing = if (snapshot.exists()) {
                            snapshot.data ?: return@runTransaction false
                        } else null
                        val fields = queue.legacyCreateFields(owner, row, existing, occupied)
                            ?: return@runTransaction false
                        if (fields.isEmpty()) return@runTransaction replayClaim(existing)
                        if (snapshot.exists() || !claim(null, fields)) return@runTransaction false
                        val stamp = com.google.firebase.firestore.FieldValue.serverTimestamp()
                        tx.set(ref, fields + mapOf("serverCreatedAt" to stamp, "serverUpdatedAt" to stamp))
                        return@runTransaction true
                    }
                    val remote = snapshot.data ?: return@runTransaction false
                    val fields = queue.checkedEdit(owner, row, remote, occupied)
                        ?: return@runTransaction false
                    if (fields.isEmpty()) return@runTransaction replayClaim(remote)
                    val old = remote["tag"] as? String ?: return@runTransaction false
                    if (!claim(old, fields)) return@runTransaction false
                    tx.update(ref, fields + mapOf("updatedByDevice" to row.mutationId,
                        "serverUpdatedAt" to com.google.firebase.firestore.FieldValue.serverTimestamp()))
                    true
                }
                val committed = try {
                    attempt.resultOrThrow()
                } catch (denied: com.google.firebase.firestore.FirebaseFirestoreException) {
                    // If access is denied, fail closed. Keep this chain pending and allow other restores.
                    if (denied.code != com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) throw denied
                    return@send null
                }
                if (!committed || current() !== owner) return@send null
                val normTag = org.json.JSONObject(row.payloadJson).getString("normalizedTag")
                val tagChanged = create || occupied[normTag] != row.entityId
                if (tagChanged) {
                    val postBatch = serverBatch(app, LegacyReadRequest(PROJECT, DATABASE,
                        "trackoraV2/${owner.uid}/assets", "ownerUid", owner.uid, Source.SERVER))
                    if (current() !== owner) throw java.io.IOException()
                    confirmWrite(postBatch, owner, row, queue, occupied)
                } else {
                    queue.rememberCommit(row, occupied)
                }
                SyncAck(row.mutationId, row.workspaceId, row.entityId, row.targetVersion, true)
            }
            val result = queue.flush(session)
            if (result.aborted || current() == null) return SyncOutcome.RETRY
            val restored = reader.fetchAndRestore(session)
            if (current() != null) {
                // Feature records are best effort and never change the device sync outcome.
                try {
                    val context = app.applicationContext
                    val peopleDb = PeopleDatabase.get(context)
                    val people = peopleDb.openHelper.writableDatabase
                    val inventory = db.openHelper.writableDatabase
                    val tables = FeatureSync.TABLES.associateWith { if (it == "people") people else inventory }
                    FeatureSync(db, tables, FirestoreRecordStore(store) { current() != null },
                        onApplied = { peopleDb.invalidationTracker.refreshVersionsAsync() })
                        .sync(WorkspaceScope.Account(session.uid)) { current() != null }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
            }
            return if (current() == null) SyncOutcome.RETRY else SyncOutcome.from(restored, result.retained)
        }

        private suspend fun serverBatch(app: FirebaseApp, request: LegacyReadRequest): LegacyAssetBatch {
            check(app.options.projectId == request.project && request.source == Source.SERVER)
            val query = FirebaseFirestore.getInstance(app, request.database)
                .collection(request.path).whereEqualTo(request.field, request.uid)
            val result = suspendCancellableCoroutine<QuerySnapshot> { cont ->
                query.get(request.source).addOnCompleteListener { task ->
                    if (cont.isActive) when {
                        task.isCanceled -> cont.cancel()
                        task.isSuccessful -> cont.resume(task.result)
                        else -> cont.resumeWithException(task.exception ?: java.io.IOException())
                    }
                }
            }
            var cached = result.metadata.isFromCache
            var pending = result.metadata.hasPendingWrites()
            val docs = result.documents.map { doc ->
                currentCoroutineContext().ensureActive()
                cached = cached || doc.metadata.isFromCache
                pending = pending || doc.metadata.hasPendingWrites()
                LegacyDocument(doc.id, requireNotNull(doc.data))
            }
            return LegacyAssetBatch(request.uid, cached, pending, true, docs)
        }
    }
}

enum class SyncOutcome {
    CHECKED, RETRY, CONFLICT, LOCAL_ONLY;

    companion object {
        fun from(restore: RestoreResult, retained: Int): SyncOutcome = when {
            restore == RestoreResult.Failed.CONFLICT -> CONFLICT
            restore is RestoreResult.NeedsReview && restore.localOnly > 0 -> LOCAL_ONLY
            restore is RestoreResult.Success && retained == 0 -> CHECKED
            else -> RETRY
        }
    }
}
