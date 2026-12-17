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
}
