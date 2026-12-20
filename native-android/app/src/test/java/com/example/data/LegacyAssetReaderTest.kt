package com.example.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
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
@Config(sdk = [36])
class LegacyAssetReaderTest {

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
    fun `legacy reader restores valid statuses, categories and arabic tags successfully`() = runBlocking {
        val uid = "userLegacy"
        val session = OutboxSession(uid)
        var current: OutboxSession? = session
        val restore = AccountRestore(db) { current }
        val reader = LegacyAssetReader(restore, { current }) {
            LegacyAssetBatch(
                ownerUid = uid,
                fromCache = false,
                hasPendingWrites = false,
                complete = true,
                documents = listOf(
                    LegacyDocument(
                        id = "doc-1",
                        fields = mapOf(
                            "id" to "doc-1",
                            "ownerUid" to uid,
                            "tag" to "حاسوب-٠١",
                            "manufacturer" to "ديل",
                            "model" to "لابتوب",
                            "location" to "Lab", "serialNumber" to "00091",
                            "category" to "laptop",
                            "status" to "in_use",
                            "version" to 1L,
                            "updatedAt" to 5000L,
                            "deleted" to false
                        )
                    )
                )
            )
        }

        val result = reader.fetchAndRestore(session)
        assertTrue(result is RestoreResult.Success)
        val asset = dao.getAssetById(WorkspaceScope.Account(uid).id, "doc-1")
        assertEquals("حاسوب-٠١", asset?.assetTag)
        assertEquals(AssetAvailability.ASSIGNED.storageKey, asset?.availability)
    }

    @Test
    fun `tombstones are skipped and deleted records are not imported`() = runBlocking {
        val uid = "userLegacy"
        val session = OutboxSession(uid)
        var current: OutboxSession? = session
        val restore = AccountRestore(db) { current }
        val reader = LegacyAssetReader(restore, { current }) {
            LegacyAssetBatch(
                ownerUid = uid,
                fromCache = false,
                hasPendingWrites = false,
                complete = true,
                documents = listOf(
                    LegacyDocument(
                        id = "doc-del",
                        fields = mapOf(
                            "id" to "doc-del",
                            "ownerUid" to uid,
                            "tag" to "DEL-1",
                            "manufacturer" to "HP",
                            "model" to "Book",
                            "location" to "Lab", "serialNumber" to "00091",
                            "category" to "desktop",
                            "status" to "available",
                            "version" to 1L,
                            "updatedAt" to 5000L,
                            "deleted" to true
                        )
                    )
                )
            )
        }

        val result = reader.fetchAndRestore(session)
        assertTrue(result is RestoreResult.Success)
        val assets = dao.observeAssetsForWorkspace(WorkspaceScope.Account(uid).id)
        // Since it was deleted, it should not be inserted
        assertTrue(assets.first().isEmpty())
    }

    private val user = OutboxSession("reader_owner")
    private var active: OutboxSession? = user
    private val workspace = WorkspaceScope.Account(user.uid).id
    private val good = mapOf<String, Any?>(
        "id" to "first", "tag" to "جهاز-1", "manufacturer" to "Maker", "model" to "Workstation",
        "serialNumber" to "00091", "location" to "المكتب", "category" to "desktop",
        "status" to "reserved", "ownerUid" to user.uid, "version" to 4L, "updatedAt" to 8600L,
        "deleted" to false, "custodyHistory" to listOf(mapOf("role" to "test")), "purchaseCost" to 120.5
    )
    private val first = LegacyDocument("first", good)
    private val second = LegacyDocument("second", good + mapOf("id" to "second", "tag" to "PC-2"))
    private fun batch(vararg docs: LegacyDocument) = LegacyAssetBatch(user.uid, false, false, true, docs.toList())
    private suspend fun read(fetch: suspend (OutboxSession) -> LegacyAssetBatch?) =
        LegacyAssetReader(AccountRestore(db) { active }, { active }, reader = fetch).fetchAndRestore(user)

    @Test fun allBuiltInTypesKeepIdentityAndSerialOnRepeat() = runBlocking {
        val categories = listOf("desktop", "server", "mobile", "laptop", "monitor", "network", "peripheral", "other")
        val statuses = listOf("reserved", "missing", "in_use", "maintenance", "retired", "available")
        val docs = categories.mapIndexed { i, category ->
            val id = "record-$i"
            LegacyDocument(id, good + mapOf("id" to id, "tag" to "جهاز-$i", "category" to category,
                "status" to statuses[i % statuses.size], "version" to 4.0))
        }
        val snapshot = batch(*docs.toTypedArray())
        assertEquals(RestoreResult.Success(8, 0), read { snapshot })
        assertEquals(RestoreResult.Success(0, 8), read { snapshot })
        docs.forEachIndexed { i, doc ->
            val row = requireNotNull(dao.getAssetById(workspace, doc.id))
            assertEquals(categories[i].uppercase(), row.category)
            val status = statuses[i % statuses.size]
            assertEquals(if (status == "in_use") "ASSIGNED" else status.uppercase(), row.availability)
            assertEquals("00091", row.serialNumber)
            assertEquals("جهاز-$i", row.assetTag)
            assertEquals("المكتب", row.location)
            assertEquals(8600L, row.updatedAt)
            assertEquals(4L, row.version)
        }
        assertTrue(dao.pendingByVersion(workspace).isEmpty())
        assertTrue(docs.all { it.fields["custodyHistory"] == good["custodyHistory"] && it.fields["purchaseCost"] == 120.5 })
    }

    @Test fun rejectWholeBatchForInvalidFieldsAndDuplicates() = runBlocking {
        val bad = listOf("id" to "wrong", "ownerUid" to "another", "serialNumber" to 9, "location" to false,
            "version" to 1.5, "version" to "2", "version" to 0L, "version" to 9_007_199_254_740_992L,
            "updatedAt" to -1L, "updatedAt" to Double.NaN, "updatedAt" to Double.POSITIVE_INFINITY,
            "deleted" to "false", "deletedAt" to 3L, "category" to "custom", "status" to "unused",
            "manufacturer" to " ", "model" to 2, "tag" to " جهاز-1 ")
        for (entry in bad) {
            assertEquals(entry.first, RestoreResult.Failed.INVALID, read { batch(first, second.copy(fields = second.fields + entry)) })
        }
        for (key in listOf("id", "deleted", "tag", "ownerUid", "version", "serialNumber", "location")) {
            assertEquals(key, RestoreResult.Failed.INVALID, read { batch(first, second.copy(fields = second.fields - key)) })
        }
        assertEquals(RestoreResult.Failed.INVALID, read { batch(first, first) })
        assertTrue(dao.observeAssetsForWorkspace(workspace).first().isEmpty())
    }

    @Test fun deletionCannotCrossAccountsOrEraseLocalData() = runBlocking {
        assertEquals(RestoreResult.Success(1, 0), read { batch(first) })
        val removed = first.copy(fields = good + mapOf("deleted" to true, "deletedAt" to 8650L))
        assertEquals(RestoreResult.NeedsReview(RestoreResult.Success(0, 0), 1), read { batch(removed) })
        assertEquals(RestoreResult.Failed.INVALID, read { batch(first, removed) })
        assertEquals(RestoreResult.Failed.INVALID, read { batch(removed.copy(fields = removed.fields + ("ownerUid" to "else"))) })
        assertEquals(false, dao.getAssetById(workspace, "first")?.isArchived)
    }

    private fun newer(version: Long = 5L, time: Long = 9000L) = first.copy(fields = good +
        mapOf("version" to version, "updatedAt" to time, "location" to "Lab"))

    @Test fun verifiedEditAdvancesOnlyCleanRowsAndPreservesCreationTime() = runBlocking {
        assertEquals(RestoreResult.Success(1, 0), read { batch(first) })
        assertEquals(RestoreResult.Success(1, 0, 1), read { batch(newer(), second) })
        assertEquals(RestoreResult.Success(0, 2), read { batch(second, newer()) })
        assertEquals(RestoreResult.Success(0, 1, 1), read { batch(second, newer(7, 9500)) })
        val row = requireNotNull(dao.getAssetById(workspace, first.id))
        assertEquals(8600L, row.createdAt)
        assertEquals(9500L, row.updatedAt)
        assertEquals(7L, row.version)
        assertEquals("Lab", row.location)
        assertTrue(dao.pendingByVersion(workspace).isEmpty())
    }

    @Test fun newLoginMustConfirmLocalCopyBeforeAdvancing() = runBlocking {
        assertEquals(RestoreResult.Success(1, 0), read { batch(first) })
        val login = OutboxSession(user.uid)
        active = login
        suspend fun fetch(doc: LegacyDocument) = LegacyAssetReader(AccountRestore(db) { active }, { active }) {
            batch(doc)
        }.fetchAndRestore(login)
        assertEquals(RestoreResult.Failed.CONFLICT, fetch(newer()))
        assertEquals(RestoreResult.Success(0, 1), fetch(first))
        assertEquals(RestoreResult.Success(0, 0, 1), fetch(newer()))
    }

    @Test fun laterConflictRollsBackRemoteUpdateAndItsBaseline() = runBlocking {
        assertEquals(RestoreResult.Success(2, 0), read { batch(first, second) })
        val conflict = second.copy(fields = second.fields + ("model" to "Conflict"))
        assertEquals(RestoreResult.Failed.CONFLICT, read { batch(newer(), conflict) })
        assertEquals(4L, dao.getAssetById(workspace, first.id)?.version)
        assertEquals(RestoreResult.Success(0, 1, 1), read { batch(newer(), second) })
    }

    @Test fun localArchiveAllowsIndependentRecoveryWithoutAcknowledgement() = runBlocking {
        assertEquals(RestoreResult.Success(1, 0), read { batch(first) })
        val repo = AssetRepository(dao, clock = { 8700L })
        val archived = repo.setArchived(workspace, first.id, 4L, true) as AssetWriteResult.Success
        val queue = dao.pendingByVersion(workspace)
        assertEquals(1, queue.size)
        assertEquals(RestoreResult.NeedsReview(RestoreResult.Success(1, 0), 0, 1), read { batch(first, second) })
        assertEquals(RestoreResult.NeedsReview(RestoreResult.Success(0, 1), 0, 1), read { batch(second, first) })
        assertEquals(archived.asset, dao.getAssetById(workspace, first.id))
        assertEquals("00091", dao.getAssetById(workspace, second.id)?.serialNumber)
        assertEquals(queue, dao.pendingByVersion(workspace))
    }

    @Test fun changedRemoteWithPendingEditRollsBackIndependentInsert() = runBlocking {
        assertEquals(RestoreResult.Success(1, 0), read { batch(first) })
        val repo = AssetRepository(dao, clock = { 8700L })
        val local = repo.updateAsset(workspace, first.id, 4L,
            AssetDraft("جهاز-1", "Maker", "Local")) as AssetWriteResult.Success
        val queue = dao.pendingByVersion(workspace)
        val changed = first.copy(fields = good + ("model" to "Changed"))
        assertEquals(RestoreResult.Failed.CONFLICT, read { batch(second, changed) })
        assertEquals(null, dao.getAssetById(workspace, second.id))
        assertEquals(local.asset, dao.getAssetById(workspace, first.id))
        assertEquals(queue, dao.pendingByVersion(workspace))
        assertEquals(RestoreResult.NeedsReview(RestoreResult.Success(1, 0), 0, 1), read { batch(second, first) })
    }

    @Test fun pendingEditBlocksNewerServerVersion() = runBlocking {
        assertEquals(RestoreResult.Success(1, 0), read { batch(first) })
        val repo = AssetRepository(dao, clock = { 8700L })
        val local = repo.updateAsset(workspace, first.id, 4L,
            AssetDraft("جهاز-1", "Maker", "Local")) as AssetWriteResult.Success
        val queue = dao.pendingByVersion(workspace)
        assertEquals(1, queue.size)
        assertEquals(RestoreResult.Failed.CONFLICT, read { batch(newer(6)) })
        assertEquals(local.asset, dao.getAssetById(workspace, first.id))
        assertEquals(queue, dao.pendingByVersion(workspace))
    }

    @Test fun absentRecordRequiresReviewWithoutBlockingNewRecords() = runBlocking {
        assertEquals(RestoreResult.Success(1, 0), read { batch(first) })
        assertEquals(RestoreResult.NeedsReview(RestoreResult.Success(1, 0), 1), read { batch(second) })
        assertEquals(RestoreResult.Failed.CONFLICT, read { batch(newer(), second) })
        assertEquals(RestoreResult.Success(0, 2), read { batch(first, second) })
        assertTrue(dao.pendingByVersion(workspace).isEmpty())
    }

    @Test fun serverEvidenceRequired() = runBlocking {
        val ok = batch(first)
        for (invalid in listOf(ok.copy(fromCache = true), ok.copy(hasPendingWrites = true),
            ok.copy(complete = false), ok.copy(ownerUid = "other"))) {
            assertEquals(RestoreResult.Failed.UNVERIFIED, read { invalid })
        }
        assertTrue(dao.observeAssetsForWorkspace(workspace).first().isEmpty())
    }

    @Test fun sessionRotationSuppressesResultsAndFurtherFetches() = runBlocking {
        assertEquals(RestoreResult.Failed.SESSION, read { active = OutboxSession(user.uid); batch(first) })
        assertEquals(RestoreResult.Failed.SESSION, read { throw AssertionError("stale session fetched") })
        assertTrue(dao.observeAssetsForWorkspace(workspace).first().isEmpty())
    }

    @Test fun offlineAndCancelledReadsNeverWrite() = runBlocking {
        assertEquals(RestoreResult.Failed.STORAGE, read { throw java.io.IOException() })
        try {
            read { throw kotlinx.coroutines.CancellationException() }
            throw AssertionError("cancellation swallowed")
        } catch (_: kotlinx.coroutines.CancellationException) { }
        assertTrue(dao.observeAssetsForWorkspace(workspace).first().isEmpty())
    }

    @Test fun divergentVersionDoesNotPartiallyRestore() = runBlocking {
        assertEquals(RestoreResult.Success(1, 0), read { batch(first) })
        val changed = first.copy(fields = good + ("version" to 5L))
        assertEquals(RestoreResult.Failed.CONFLICT, read { batch(second, changed) })
        assertEquals(4L, dao.getAssetById(workspace, "first")?.version)
        assertEquals(null, dao.getAssetById(workspace, "second"))
    }
    @Test fun productionAndStaleIdentitiesFailClosed() {
        fun allowed(active: OutboxSession? = user, uid: String? = user.uid,
                    project: String = com.example.BuildConfig.LEGACY_PROJECT, pkg: String = "com.trackora.itassets.debug",
                    verified: Boolean = true, anonymous: Boolean = false, google: Boolean = true) =
            canReadLegacy(user, active, project, pkg, uid, verified, anonymous, google)
        assertTrue(allowed())
        assertTrue(!allowed(null) && !allowed(OutboxSession(user.uid)))
        assertTrue(!allowed(uid="another") && !allowed(uid=null))
        assertTrue(!allowed(project="another") && !allowed(pkg="com.trackora.itassets") && !allowed(pkg="com.example"))
        assertTrue(!allowed(verified=false) && !allowed(anonymous=true) && !allowed(google=false))
    }

}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VerifiedReaderTest {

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

    private val uid = "owner_57"
    private val scope = WorkspaceScope.Account(uid).id
    private val original = OutboxSession(uid)
    private var session: OutboxSession? = original
    private val valid = LegacyFirestoreSource.Identity(com.example.BuildConfig.LEGACY_PROJECT,
        "com.trackora.itassets.debug", uid, true, false, true)
    private var identity = valid
    private val evidence = LegacyFirestoreSource.Evidence(uid, "google.com", true)
    private var refreshes = 0
    private var reads = 0
    private val batch = LegacyAssetBatch(uid, false, false, true, listOf(LegacyDocument("id1",
        mapOf("id" to "id1", "ownerUid" to uid, "tag" to "T-57", "manufacturer" to "Test",
            "model" to "Test", "serialNumber" to "", "location" to "", "version" to 1L,
            "updatedAt" to 2L, "deleted" to false, "category" to "laptop", "status" to "available"))))

    private fun reader(token: suspend () -> LegacyFirestoreSource.Evidence? = { evidence },
        server: suspend () -> LegacyAssetBatch = { batch }) =
        LegacyFirestoreSource.guardedReader(db, { session }, { identity }, { refreshes++; token() }) {
            assertEquals("trackoraV2/$uid/assets", it.path)
            assertEquals(uid, it.uid)
            reads++
            server()
        }

    private suspend fun empty() {
        assertEquals(null, dao.getAssetById(scope, "id1"))
        assertTrue(dao.pendingByVersion(scope).isEmpty())
    }

    @Test fun prohibitedIdentitiesNeverStartRefresh() = runBlocking {
        for (bad in listOf(valid.copy(pkg = "com.trackora.itassets"), valid.copy(pkg = "com.example"),
            valid.copy(project = "wrong"), valid.copy(uid = null), valid.copy(uid = "other"),
            valid.copy(anonymous = true), valid.copy(google = false), valid.copy(verified = false))) {
            identity = bad
            assertEquals(RestoreResult.Failed.SESSION, reader().fetchAndRestore(original))
        }
        assertEquals(0, refreshes)
        assertEquals(0, reads)
        empty()
    }

    @Test fun proofMustBeVerifiedGoogleForExactSubject() = runBlocking {
        for (bad in listOf(null, evidence.copy(subject = null), evidence.copy(subject = "other"),
            evidence.copy(provider = "password"), evidence.copy(provider = null), evidence.copy(verified = false))) {
            assertEquals(RestoreResult.Failed.SESSION, reader(token = { bad }).fetchAndRestore(original))
        }
        assertEquals(6, refreshes)
        assertEquals(0, reads)
        empty()
    }

    @Test fun sameUidReloginDuringRefresh() = runBlocking {
        val result = reader(token = { session = OutboxSession(uid); evidence }).fetchAndRestore(original)
        assertEquals(RestoreResult.Failed.SESSION, result)
        assertEquals(0, reads)
        empty()
    }

    @Test fun sameUidReloginDuringQuery() = runBlocking {
        val result = reader { session = OutboxSession(uid); batch }.fetchAndRestore(original)
        assertEquals(RestoreResult.Failed.SESSION, result)
        assertEquals(1, reads)
        empty()
    }

    @Test fun signOutDuringQuery() = runBlocking {
        val result = reader { session = null; batch }.fetchAndRestore(original)
        assertEquals(RestoreResult.Failed.SESSION, result)
        empty()
    }

    @Test fun verificationRevokedDuringQuery() = runBlocking {
        val result = reader { identity = valid.copy(verified = false); batch }.fetchAndRestore(original)
        assertEquals(RestoreResult.Failed.SESSION, result)
        empty()
    }

    @Test fun refreshFailureAndCancellationNeverRead() = runBlocking {
        assertEquals(RestoreResult.Failed.STORAGE,
            reader(token = { throw java.io.IOException() }).fetchAndRestore(original))
        try {
            reader(token = { throw kotlinx.coroutines.CancellationException() }).fetchAndRestore(original)
            throw AssertionError("Cancellation lost")
        } catch (_: kotlinx.coroutines.CancellationException) {}
        assertEquals(0, reads)
        empty()
    }

    @Test fun onlyConfiguredNonDebugPlayInstallsCanStartReleaseRestore() {
        val pkg = "com.trackora.itassets"
        val debug = android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE
        assertTrue(LegacyFirestoreSource.releaseEligible(pkg, 0, true))
        assertTrue(!LegacyFirestoreSource.releaseEligible(pkg, 0, false))
        assertTrue(!LegacyFirestoreSource.releaseEligible(pkg, debug, true))
        assertTrue(!LegacyFirestoreSource.releaseEligible("$pkg.debug", 0, true))
        assertTrue(!LegacyFirestoreSource.releaseEligible("com.example", 0, true))
        // The default write-capable policy must still reject the release package.
        assertTrue(!canReadLegacy(original, original, valid.project, pkg, uid, true, false, true))
    }

    @Test fun releaseRestoreOnlyImportsVerifiedOwnerAndNeverUploads() = runBlocking {
        identity = valid.copy(pkg = "com.trackora.itassets", releaseRestore = true)
        val active = reader()
        assertEquals(RestoreResult.Success(1, 0), active.fetchAndRestore(original))
        assertEquals(RestoreResult.Success(0, 1), active.fetchAndRestore(original))
        assertEquals(2, reads)
        assertEquals(2, refreshes)
        assertEquals("T-57", dao.getAssetById(scope, "id1")?.assetTag)
        assertEquals(null, dao.getAssetById(WorkspaceScope.DEFAULT.id, "id1"))
        assertTrue(dao.pendingByVersion(scope).isEmpty())
    }

    @Test fun releaseRestoreRejectsWrongIdentityAndStaleProof() = runBlocking {
        val play = valid.copy(pkg = "com.trackora.itassets", releaseRestore = true)
        for (bad in listOf(play.copy(pkg = valid.pkg), play.copy(pkg = "com.example"),
            play.copy(uid = "another"), play.copy(anonymous = true), play.copy(verified = false),
            play.copy(google = false), play.copy(project = "other"))) {
            identity = bad
            assertEquals(RestoreResult.Failed.SESSION, reader().fetchAndRestore(original))
        }
        assertEquals(0, refreshes)
        identity = play
        assertEquals(RestoreResult.Failed.SESSION,
            reader(token = { evidence.copy(provider = "password") }).fetchAndRestore(original))
        assertEquals(0, reads)
        assertEquals(RestoreResult.Failed.SESSION,
            reader(server = { session = OutboxSession(uid); batch }).fetchAndRestore(original))
        assertEquals(1, reads)
        empty()
    }

    @Test fun verifiedRecoveryIsIdempotentAndNeverEnqueuesUploads() = runBlocking {
        val active = reader()
        assertEquals(RestoreResult.Success(1, 0), active.fetchAndRestore(original))
        assertEquals(RestoreResult.Success(0, 1), active.fetchAndRestore(original))
        assertEquals(2, refreshes)
        assertEquals(2, reads)
        assertEquals("T-57", dao.getAssetById(scope, "id1")?.assetTag)
        assertEquals(null, dao.getAssetById(WorkspaceScope.DEFAULT.id, "id1"))
        assertTrue(dao.pendingByVersion(scope).isEmpty())
    }
}
