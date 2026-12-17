package com.example.data

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CustodyRepositoryTest {
    private lateinit var inventory: AppDatabase
    private lateinit var directory: PeopleDatabase
    private lateinit var people: PeopleRepository
    private lateinit var custody: CustodyRepository
    private val scope = WorkspaceScope.Account("custody-a")
    private val other = WorkspaceScope.Account("custody-b")
    private val signature = "0.1,0.1;0.4,0.5;0.8,0.2"
    private val draft = CustodyDraft("Good", "Charger included", signature, "IT Supervisor", signature)

    @Before fun open() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        inventory = AppDatabase.createInMemory(context)
        directory = PeopleDatabase.inMemory(context)
        people = PeopleRepository(directory) { s, id -> inventory.custodyDao().activeForPerson(s.id, id) }
        var sequence = 0
        custody = CustodyRepository(inventory, people) { "event-${++sequence}" }
    }
    @After fun close() { directory.close(); inventory.close() }

    private suspend fun person(): PersonRow {
        assertEquals(PeopleResult.Saved, people.save(scope, null, PersonDraft("Mina", "E-007"), 1) { true })
        return people.load(scope) { true }!!.single()
    }
    private suspend fun asset(tag: String = "LT-007"): AssetEntity {
        val repo = AssetRepository(inventory.assetDao(), clock = { 10 }, idGenerator = { java.util.UUID.randomUUID().toString() })
        return (repo.createAsset(scope.id, AssetDraft(tag, "Framework", "16")) as AssetWriteResult.Success).asset
    }

    @Test fun assignmentAndReturnAreImmutableScopedEventsWithLocalAvailability() = runBlocking {
        val person = person(); val asset = asset()
        val repository = AssetRepository(inventory.assetDao())
        val assignedProjection = async {
            withTimeout(5_000) {
                repository.observeAssets(scope.id).first {
                    it.singleOrNull()?.availability == AssetAvailability.ASSIGNED.storageKey
                }
            }
        }
        val pendingBefore = inventory.assetDao().pendingByVersion(scope.id)
        val assigned = custody.assign(scope, asset.id, asset.version, person.id, draft, 20) { true }
        assertTrue(assigned is CustodyResult.Saved)
        assertEquals(asset.id, assignedProjection.await().single().id)
        assertEquals(AssetAvailability.ASSIGNED.storageKey,
            inventory.assetDao().deviceRow(scope.id, asset.id)!!.visible().availability)
        assertEquals(pendingBefore, inventory.assetDao().pendingByVersion(scope.id))
        val active = custody.active(scope).first().single()
        val returned = custody.returnAsset(scope, asset.id, active.assignmentEventId,
            draft.copy(condition = "Returned - good"), 30) { true }
        assertTrue(returned is CustodyResult.Saved)
        assertEquals(AssetAvailability.AVAILABLE.storageKey,
            inventory.assetDao().deviceRow(scope.id, asset.id)!!.visible().availability)
        assertTrue(custody.active(scope).first().isEmpty())
        val history = custody.history(scope).first()
        assertEquals(listOf(CustodyEvent.RETURN, CustodyEvent.ASSIGN), history.map { it.kind })
        assertEquals((assigned as CustodyResult.Saved).event.id, history.first().assignmentEventId)
        assertEquals("E-007", history.last().employeeId)
        assertTrue(custody.history(other).first().isEmpty())
    }

    @Test fun duplicateAndConcurrentAssignmentNeverCreateTwoActiveOwners() = runBlocking {
        val person = person(); val asset = asset()
        val results = listOf(1, 2).map { n -> async {
            custody.assign(scope, asset.id, asset.version, person.id, draft.copy(notes = n.toString()), 20L + n) { true }
        } }.awaitAll()
        assertEquals(1, results.count { it is CustodyResult.Saved })
        assertEquals(1, results.count { it == CustodyResult.AssetUnavailable || it == CustodyResult.AlreadyAssigned })
        assertEquals(1, custody.active(scope).first().size)
        assertEquals(1, custody.history(scope).first().size)
    }

    @Test fun staleForeignInvalidAndArchivedInputsDoNotWrite() = runBlocking {
        val person = person(); val asset = asset()
        assertEquals(CustodyResult.Stale, custody.assign(scope, asset.id, asset.version + 1, person.id, draft, 20) { true })
        assertEquals(CustodyResult.PersonUnavailable, custody.assign(other, asset.id, asset.version, person.id, draft, 20) { true })
        assertEquals(CustodyResult.Invalid, custody.assign(scope, asset.id, asset.version, person.id,
            draft.copy(custodianSignature = "typed name"), 20) { true })
        assertEquals(CustodyResult.WorkspaceChanged, custody.assign(scope, asset.id, asset.version, person.id, draft, 20) { false })
        assertTrue(custody.history(scope).first().isEmpty())
    }

    @Test fun activeCustodyBlocksPersonArchiveAndAssetManualAssignmentOrArchive() = runBlocking {
        val person = person(); val asset = asset()
        val repo = AssetRepository(inventory.assetDao(), clock = { 22 })
        assertEquals(AssetWriteResult.CustodyRequired, repo.createAsset(scope.id,
            AssetDraft("LT-MANUAL", "Framework", "16", availability = AssetAvailability.ASSIGNED)))
        assertTrue(custody.assign(scope, asset.id, asset.version, person.id, draft, 20) { true } is CustodyResult.Saved)
        val currentPerson = people.get(scope, person.id) { true }!!
        assertEquals(PeopleResult.InCustody, people.setArchived(scope, currentPerson, true, 21) { true })
        assertEquals(AssetWriteResult.CustodyLocked, repo.setDeviceArchived(scope, asset.id, asset.version, true))
        val visible = repo.getAssetById(scope.id, asset.id)!!
        assertEquals(AssetWriteResult.CustodyLocked, repo.updateAsset(scope.id, asset.id, visible.version,
            AssetDraft(asset.assetTag, asset.manufacturer, asset.model, availability = AssetAvailability.AVAILABLE)))
    }
    @Test fun multiItemHandoverAndReturnCommitTogetherWithSharedReferencesAndNoOutboxWrites() = runBlocking {
        val p = person(); val a = asset("LT-001"); val b = asset("LT-002")
        val pending = inventory.assetDao().pendingByVersion(scope.id)
        val selections = listOf(a, b).map { CustodyRepository.HandoverSelection(it.id, it.version, 0) }
        val assigned = custody.assignAssets(scope, selections, p.id, p.revision, draft, 20) { true } as CustodyResult.SavedBatch
        assertEquals(setOf(a.id, b.id), assigned.events.map { it.assetId }.toSet())
        val batch = assigned.events.first().batchId
        assertNotNull(batch)
        assertTrue(assigned.events.all { it.batchId == batch && it.custodianSignature == signature })
        assertEquals(assigned.events.toSet(), custody.loadBatch(scope, requireNotNull(batch)) { true }!!.toSet())
        assertTrue(custody.loadBatch(other, batch) { true }!!.isEmpty())
        assertNull(custody.loadBatch(scope, batch) { false })
        assertEquals(2, custody.active(scope).first().size)
        val repo = AssetRepository(inventory.assetDao())
        assertTrue(repo.observeAssets(scope.id).first().all { it.availability == AssetAvailability.ASSIGNED.storageKey })
        val returned = custody.returnAssets(scope, assigned.events.map {
            CustodyRepository.ReturnSelection(it.assetId, it.id, selections.first { sel -> sel.assetId == it.assetId }.expectedVersion)
        }, draft.copy(condition = "Returned"), 30) { true } as CustodyResult.SavedBatch
        assertNotNull(returned.events.first().batchId)
        assertNotEquals(batch, returned.events.first().batchId)
        assertEquals(1, returned.events.map { it.batchId }.distinct().size)
        assertEquals(assigned.events.map { it.id }.toSet(), returned.events.mapNotNull { it.assignmentEventId }.toSet())
        assertEquals(4, custody.history(scope).first().size)
        assertTrue(custody.active(scope).first().isEmpty())
        assertTrue(repo.observeAssets(scope.id).first().all { it.availability == AssetAvailability.AVAILABLE.storageKey })
        assertEquals(pending, inventory.assetDao().pendingByVersion(scope.id))
        assertTrue(custody.history(other).first().isEmpty())
    }

    @Test fun staleOrUnavailableSecondItemRejectsEntireHandoverAndReturn() = runBlocking {
        val p = person(); val a = asset("LT-001"); val b = asset("LT-002")
        fun sel(item: AssetEntity, version: Long = item.version) = CustodyRepository.HandoverSelection(item.id, version)
        assertEquals(CustodyResult.Stale, custody.assignAssets(scope, listOf(sel(a), sel(b, b.version + 1)),
            p.id, p.revision, draft, 20) { true })
        assertEquals(CustodyResult.AssetUnavailable, custody.assignAssets(scope, listOf(sel(a),
            CustodyRepository.HandoverSelection("foreign", 1)), p.id, p.revision, draft, 20) { true })
        assertEquals(CustodyResult.Invalid, custody.assignAssets(scope, listOf(sel(a), sel(a)), p.id, p.revision, draft, 20) { true })
        assertTrue(custody.history(scope).first().isEmpty())
        assertTrue(custody.active(scope).first().isEmpty())
        val assigned = custody.assignAssets(scope, listOf(sel(a), sel(b)), p.id, p.revision, draft, 20) { true } as CustodyResult.SavedBatch
        assertEquals(CustodyResult.Stale, custody.returnAssets(scope, listOf(
            CustodyRepository.ReturnSelection(a.id, assigned.events.first { it.assetId == a.id }.id),
            CustodyRepository.ReturnSelection(b.id, "old-assignment")
        ), draft, 30) { true })
        assertEquals(2, custody.active(scope).first().size)
        assertEquals(2, custody.history(scope).first().size)
    }

    @Test fun aCompletedCustodyCycleInvalidatesAnOldAvailableSelection() = runBlocking {
        val p = person(); val a = asset(); val b = asset("LT-008")
        val old = listOf(a,b).map { CustodyRepository.HandoverSelection(it.id, it.version, 0) }
        val assigned = custody.assign(scope, b.id, b.version, p.id, draft, 20) { true } as CustodyResult.Saved
        assertTrue(custody.returnAsset(scope, b.id, assigned.event.id, draft, 30) { true } is CustodyResult.Saved)
        assertEquals(CustodyResult.Stale, custody.assignAssets(scope, old, p.id, p.revision, draft, 40) { true })
        assertTrue(custody.active(scope).first().isEmpty())
        assertEquals(2, custody.history(scope).first().size)
    }

    @Test fun workspaceChangeAtCommitRollsBackEveryEventAndLock() = runBlocking {
        val p = person(); val a = asset("LT-001"); val b = asset("LT-002")
        var generated = 0
        var checks = 0
        val guarded = CustodyRepository(inventory, people) { "guarded-${++generated}" }
        val result = guarded.assignAssets(scope, listOf(a,b).map { CustodyRepository.HandoverSelection(it.id, it.version) },
            p.id, p.revision, draft, 20) { ++checks < 6 }
        assertEquals(CustodyResult.WorkspaceChanged, result)
        assertEquals(6, checks)
        assertEquals(2, generated)
        assertTrue(custody.active(scope).first().isEmpty())
        assertTrue(custody.history(scope).first().isEmpty())
    }

    @Test fun secondInsertFailureRollsBackFirstEventAndAvailabilityLock() = runBlocking {
        val p = person(); val a = asset("LT-001"); val b = asset("LT-002")
        val brokenId = CustodyRepository(inventory, people) { "same-event" }
        val pending = inventory.assetDao().pendingByVersion(scope.id)
        try {
            brokenId.assignAssets(scope, listOf(a,b).map { CustodyRepository.HandoverSelection(it.id, it.version) },
                p.id, p.revision, draft, 20) { true }
            fail("Duplicate event identifier must abort the transaction")
        } catch (_: android.database.sqlite.SQLiteConstraintException) { }
        assertTrue(custody.active(scope).first().isEmpty())
        assertTrue(custody.history(scope).first().isEmpty())
        assertEquals(pending, inventory.assetDao().pendingByVersion(scope.id))
    }

    @Test fun returnCannotCombineDifferentCustodians() = runBlocking {
        val p = person(); val a = asset("LT-001"); val b = asset("LT-002")
        assertEquals(PeopleResult.Saved, people.save(scope, null, PersonDraft("Second person", "E-008"), 1) { true })
        val q = people.load(scope) { true }!!.first { it.id != p.id }
        val one = custody.assign(scope, a.id, a.version, p.id, draft, 20) { true } as CustodyResult.Saved
        val two = custody.assign(scope, b.id, b.version, q.id, draft, 20) { true } as CustodyResult.Saved
        assertEquals(CustodyResult.Invalid, custody.returnAssets(scope, listOf(
            CustodyRepository.ReturnSelection(a.id, one.event.id),
            CustodyRepository.ReturnSelection(b.id, two.event.id)
        ), draft, 30) { true })
        assertEquals(2, custody.active(scope).first().size)
        assertEquals(2, custody.history(scope).first().size)
    }

    @Test fun signedEventsFreezeTheCurrentWorkspaceBrandingSnapshot() = runBlocking {
        val p = person(); val firstAsset = asset("BRAND-1"); val secondAsset = asset("BRAND-2")
        val branding = CompanyBrandingRepository(inventory)
        assertTrue(branding.save(scope, null, "First Company", null, 1) { true } is CompanyBrandingResult.Saved)
        val first = custody.assign(scope, firstAsset.id, firstAsset.version, p.id, draft, 20) { true } as CustodyResult.Saved
        val current = branding.observe(scope).first()!!
        assertTrue(branding.save(scope, current.revision, "Renamed Company", null, 2) { true } is CompanyBrandingResult.Saved)
        val second = custody.assign(scope, secondAsset.id, secondAsset.version, p.id, draft, 30) { true } as CustodyResult.Saved
        assertEquals("First Company", first.event.brandingName)
        assertEquals("Renamed Company", second.event.brandingName)
        assertEquals("First Company", custody.history(scope).first().first { it.id == first.event.id }.brandingName)
        assertTrue(custody.history(other).first().isEmpty())
    }

}
