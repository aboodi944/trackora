package com.example.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AuditRepositoryTest {
    private lateinit var db: AuditDatabase
    private lateinit var repo: AuditRepository
    private val scope = WorkspaceScope.Account("fixture-a")
    private val other = WorkspaceScope.Account("fixture-b")
    private val a = AssetEntity("a", scope.id, "IT-001", "it-001", "Test", "Laptop", "00001", "Lab",
        AssetCategory.LAPTOP.storageKey, AssetAvailability.AVAILABLE.storageKey, createdAt = 1, updatedAt = 1)
    private val b = a.copy(id = "b", assetTag = "IT-002", normalizedTag = "it-002", serialNumber = "00002")
    private val assets = listOf(a, b)

    @Before fun setup() {
        db = AuditDatabase.inMemory(ApplicationProvider.getApplicationContext())
        repo = AuditRepository(db)
    }

    @After fun close() { db.close() }

    @Test fun draftsAreScopedResumableAndDeduplicated() = runBlocking {
        val draft = repo.begin(scope, "Lab", 100) { true }!!
        assertEquals(draft, repo.begin(scope, "Other", 101) { true })
        assertNull(repo.load(other) { true }!!.draft)
        assertNull(repo.scan(other, draft.id, a.assetTag, { assets }) { true })
        val scan = repo.scan(scope, draft.id, "00001", { assets }) { true }!!
        assertEquals(AuditScanStatus.VERIFIED, scan.status)
        assertEquals(AuditScanStatus.ALREADY_VERIFIED, repo.scan(scope, draft.id, a.assetTag, { assets }) { true }!!.status)
        assertEquals(listOf(a.id), repo.load(scope) { true }!!.draft!!.observations.map { it.assetId })
        assertNull(repo.load(scope) { false })
        assertNull(repo.scan(scope, draft.id, b.assetTag, { assets }) { false })
    }

    @Test fun finishRequiresUpdatedReviewAndCreatesImmutableScopedReport() = runBlocking {
        val initial = repo.begin(scope, "Lab", 100) { true }!!
        val verified = repo.scan(scope, initial.id, a.assetTag, { assets }) { true }!!.draft
        val prior = AuditEngine.review(scope, verified, assets, 101)!!
        val changedInventory = listOf(a.copy(location = "Office"), b)
        val changed = repo.finish(scope, prior, 102, { changedInventory }) { true } as AuditFinishResult.Changed
        assertEquals(0, changed.review.verifiedCount)
        assertTrue(repo.load(scope) { true }!!.history.isEmpty())
        val completed = repo.finish(scope, changed.review, 103, { changedInventory }) { true } as AuditFinishResult.Completed
        assertEquals(1, completed.report.missingCount)
        assertEquals(AuditFinishResult.Unavailable, repo.finish(scope, changed.review, 104, { changedInventory }) { true })
        assertNull(repo.load(scope) { true }!!.draft)
        assertEquals(1, repo.load(scope) { true }!!.history.size)
        assertNull(repo.report(other, initial.id) { true })
        assertEquals(completed.report, repo.report(scope, initial.id) { true })
        assertFalse(repo.discard(scope, initial.id) { true })
    }

    @Test fun discardUsesExpectedScopeAndIdAndKeepsHistory() = runBlocking {
        val initial = repo.begin(scope, null, 100) { true }!!
        val review = AuditEngine.review(scope, initial, assets, 101)!!
        assertTrue(repo.finish(scope, review, 102, { assets }) { true } is AuditFinishResult.Completed)
        val next = repo.begin(scope, null, 103) { true }!!
        assertFalse(repo.discard(other, next.id) { true })
        assertFalse(repo.discard(scope, initial.id) { true })
        assertFalse(repo.discard(scope, next.id) { false })
        assertTrue(repo.discard(scope, next.id) { true })
        assertEquals(1, repo.load(scope) { true }!!.history.size)
        assertNull(repo.load(scope) { true }!!.draft)
    }

    @Test fun persistsDraftAcrossDatabaseReopen() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "audit_fixture_${java.util.UUID.randomUUID()}.db"
        var disk = Room.databaseBuilder(context, AuditDatabase::class.java, name).build()
        try {
            val firstRepo = AuditRepository(disk)
            val initial = firstRepo.begin(scope, "Lab", 100) { true }!!
            assertEquals(AuditScanStatus.VERIFIED, firstRepo.scan(scope, initial.id, a.assetTag, { assets }) { true }!!.status)
            disk.close()
            disk = Room.databaseBuilder(context, AuditDatabase::class.java, name).build()
            val reopened = AuditRepository(disk).load(scope) { true }!!.draft!!
            assertEquals(initial.id, reopened.id)
            assertEquals(listOf(a.id), reopened.observations.map { it.assetId })
        } finally {
            disk.close()
            context.deleteDatabase(name)
        }
    }
}
