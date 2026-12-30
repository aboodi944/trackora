package com.example

import android.content.Context
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelProvider
import androidx.room.Room
import androidx.room.withTransaction
import com.example.data.ActiveCustody
import com.example.data.AssetAvailability
import com.example.data.CustodyEvent
import com.example.data.InventoryCustodianName
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.AssetDraft
import com.example.data.AssetRepository
import com.example.data.AssetWriteResult
import com.example.data.WorkspaceScope
import com.example.data.SyncMutationEntity
import com.example.ui.AssetViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WorkspaceIsolationRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repository: AssetRepository
    private val store = ViewModelStore()
    private lateinit var viewModel: AssetViewModel

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = AssetRepository(db.assetDao(), clock = { System.currentTimeMillis() })
        viewModel = ViewModelProvider(store, AssetViewModel.provideFactory(repository, FakeAuthGateway()))[AssetViewModel::class.java]
    }

    @After
    fun tearDown() {
        store.clear()
        db.close()
    }

    @Test
    fun `switching immediately clears previous workspace data and filters`() = runBlocking {
        viewModel.setWorkspace(WorkspaceScope.DEFAULT)
        val res = repository.createAsset(
            WorkspaceScope.DEFAULT.id,
            AssetDraft(assetTag = "DEF-01", manufacturer = "Dell", model = "XPS")
        )
        assertTrue(res is AssetWriteResult.Success)

        viewModel.setSearchQuery("DEF-01")
        assertEquals("DEF-01", viewModel.searchQuery.value)

        // Switch immediately to Guest
        viewModel.setWorkspace(WorkspaceScope.GUEST)

        // Filters and state must be synchronously/immediately reset for Guest
        assertEquals("", viewModel.searchQuery.value)
        assertEquals(0, repository.observeAssets(WorkspaceScope.GUEST.id).first().size)
        assertEquals(0, repository.getPendingMutations(WorkspaceScope.GUEST.id).size)
    }

    @Test
    fun `rapid workspace switching A to B to A converges correctly without data leakage`() = runBlocking {
        val resA = repository.createAsset(
            WorkspaceScope.DEFAULT.id,
            AssetDraft(assetTag = "A-1", manufacturer = "Lenovo", model = "ThinkPad")
        )
        val resB = repository.createAsset(
            WorkspaceScope.GUEST.id,
            AssetDraft(assetTag = "B-1", manufacturer = "HP", model = "Pavilion")
        )
        assertTrue(resA is AssetWriteResult.Success)
        assertTrue(resB is AssetWriteResult.Success)

        // Rapid switching A -> B -> A -> B -> A
        viewModel.setWorkspace(WorkspaceScope.DEFAULT)
        viewModel.setWorkspace(WorkspaceScope.GUEST)
        viewModel.setWorkspace(WorkspaceScope.DEFAULT)
        viewModel.setWorkspace(WorkspaceScope.GUEST)
        viewModel.setWorkspace(WorkspaceScope.DEFAULT)

        val assets = repository.observeAssets(WorkspaceScope.DEFAULT.id).first()
        assertEquals(1, assets.size)
        assertEquals("A-1", assets.first().assetTag)
        assertEquals(WorkspaceScope.DEFAULT.id, assets.first().workspaceId)
        assertEquals(1, repository.getPendingMutations(WorkspaceScope.DEFAULT.id).size)
    }

    @Test
    fun `stale edits and pending mutation counts track correctly per workspace in real Room`() = runBlocking {
        viewModel.setWorkspace(WorkspaceScope.DEFAULT)
        val createRes = repository.createAsset(
            WorkspaceScope.DEFAULT.id,
            AssetDraft(assetTag = "PND-01", manufacturer = "Apple", model = "Mac mini")
        )
        assertTrue(createRes is AssetWriteResult.Success)
        val asset = (createRes as AssetWriteResult.Success).asset

        assertEquals(1, repository.getPendingMutations(WorkspaceScope.DEFAULT.id).size)

        // Stale edit attempt with outdated version
        val staleEdit = repository.updateAsset(
            workspaceId = WorkspaceScope.DEFAULT.id,
            assetId = asset.id,
            expectedVersion = 99L,
            draft = AssetDraft(assetTag = "PND-01", manufacturer = "Apple", model = "Stale")
        )
        assertTrue(staleEdit is AssetWriteResult.StaleVersion)
        assertEquals(1, repository.getPendingMutations(WorkspaceScope.DEFAULT.id).size)
    }

    @Test
    fun `assert directly on inventoryState value with bounded wait and immediate guest switch`() = runBlocking {
        viewModel.setWorkspace(WorkspaceScope.DEFAULT)
        val res = repository.createAsset(
            WorkspaceScope.DEFAULT.id,
            AssetDraft(assetTag = "STATE-01", manufacturer = "Dell", model = "Latitude")
        )
        assertTrue(res is AssetWriteResult.Success)
        val created = (res as AssetWriteResult.Success).asset

        val startTime = System.currentTimeMillis()
        while (viewModel.inventoryState.value.assets.none { it.id == created.id } && (System.currentTimeMillis() - startTime) < 3000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            kotlinx.coroutines.delay(20)
        }

        val stateBefore = viewModel.inventoryState.value
        assertEquals(1, stateBefore.assets.size)
        assertEquals(created.id, stateBefore.assets.first().id)
        assertEquals(1, stateBefore.pendingMutationCount)

        viewModel.setWorkspace(WorkspaceScope.GUEST)
        val stateGuest = viewModel.inventoryState.value
        assertEquals(WorkspaceScope.GUEST, stateGuest.scope)
        assertEquals(0, stateGuest.assets.size)
        assertEquals(0, stateGuest.pendingMutationCount)
    }

    @Test
    fun `inventory snapshot reports committed assets and pending count together while observing`() = runBlocking {
        val scope = WorkspaceScope.DEFAULT.id
        val guest = WorkspaceScope.GUEST.id
        val other = repository.createAsset(guest, AssetDraft(assetTag = "GUEST-1", manufacturer = "Dell", model = "Guest"))
        assertTrue(other is AssetWriteResult.Success)
        val observed = mutableListOf<com.example.data.InventorySnapshot>()
        kotlinx.coroutines.withTimeout(8000) {
            repository.observeInventorySnapshot(scope).first { snapshot ->
                observed.add(snapshot)
                if (observed.size == 1) {
                    assertTrue(snapshot.assets.isEmpty())
                    assertEquals(0, snapshot.pendingMutationCount)
                    assertTrue(repository.createAsset(scope, AssetDraft(assetTag = "ATOMIC-1", manufacturer = "Dell", model = "Book")) is AssetWriteResult.Success)
                }
                snapshot.assets.isNotEmpty()
            }
        }
        val firstNonEmpty = observed.first { it.assets.isNotEmpty() }
        assertEquals(listOf("ATOMIC-1"), firstNonEmpty.assets.map { it.assetTag })
        assertEquals(1, firstNonEmpty.pendingMutationCount)
        assertTrue(observed.all { snapshot -> snapshot.assets.size == snapshot.pendingMutationCount })
        assertEquals(listOf("GUEST-1"), repository.observeInventorySnapshot(guest).first().assets.map { it.assetTag })
    }

    @Test
    fun `empty inventory reports its own pending-only snapshot and pending changes`() = runBlocking {
        val scope = WorkspaceScope.DEFAULT.id
        val guest = WorkspaceScope.GUEST.id
        val dao = db.assetDao()
        val pending = SyncMutationEntity("pending-1", scope, entityId = "not-yet-present", operation = "CREATE",
            baseVersion = 0L, targetVersion = 1L, payloadJson = "{}", createdAt = 1L)
        dao.insertMutation(pending)
        val snapshot = repository.observeInventorySnapshot(scope).first()
        assertTrue(snapshot.assets.isEmpty())
        assertEquals(1, snapshot.pendingMutationCount)
        assertEquals(0, repository.observeInventorySnapshot(guest).first().pendingMutationCount)
        // Observe a change to the outbox alone. No unrelated asset query should be required.
        val observed = mutableListOf<com.example.data.InventorySnapshot>()
        kotlinx.coroutines.withTimeout(8000) {
            repository.observeInventorySnapshot(scope).first { state ->
                observed.add(state)
                if (observed.size == 1) {
                    assertEquals(1, dao.deleteConfirmed(pending.mutationId, scope, pending.entityId, pending.operation,
                        pending.baseVersion, pending.targetVersion, pending.payloadJson, pending.createdAt))
                }
                state.pendingMutationCount == 0
            }
        }
        assertTrue(observed.all { it.assets.isEmpty() })
    }

    @Test
    fun `capture initial generation switch guest then default call saveAsset with old generation and assert session mismatch and zero new rows`() = runBlocking {
        viewModel.setWorkspace(WorkspaceScope.DEFAULT)
        val initialGen = viewModel.inventoryState.value.generation

        viewModel.setWorkspace(WorkspaceScope.GUEST)
        viewModel.setWorkspace(WorkspaceScope.DEFAULT)

        val initialCount = repository.observeAssets(WorkspaceScope.DEFAULT.id).first().size
        val initialMutationCount = repository.getPendingMutations(WorkspaceScope.DEFAULT.id).size

        var result: AssetWriteResult? = null
        viewModel.saveAsset(
            assetId = null,
            expectedVersion = null,
            formSessionGeneration = initialGen,
            draft = AssetDraft(assetTag = "STALE-01", manufacturer = "HP", model = "EliteBook")
        ) { res ->
            result = res
        }

        assertTrue(result is AssetWriteResult.WorkspaceSessionMismatch)
        assertEquals(initialCount, repository.observeAssets(WorkspaceScope.DEFAULT.id).first().size)
        assertEquals(initialMutationCount, repository.getPendingMutations(WorkspaceScope.DEFAULT.id).size)
    }

    @Test
    fun inventoryCustodianProjectionRejectsForeignOrBrokenLocksAndReturnedHistory() = runBlocking {
        val a = WorkspaceScope.DEFAULT
        val b = WorkspaceScope.GUEST
        val assets = db.assetDao()
        val custody = db.custodyDao()
        db.withTransaction {
            assets.insertAsset(inventoryCustodianAsset(a, "same", "000071", "000099"))
            assets.insertAsset(inventoryCustodianAsset(b, "same", "000072", "000098"))
            for (id in listOf("orphan", "kind", "wrong-person", "wrong-asset", "returned", "blank", "archive")) {
                assets.insertAsset(inventoryCustodianAsset(a, id, archived = id == "archive"))
            }
            suspend fun assign(scope: WorkspaceScope, assetId: String, eventId: String,
                person: String, name: String, eventAsset: String = assetId,
                eventPerson: String = person, kind: String = CustodyEvent.ASSIGN) {
                custody.insertEvent(inventoryCustodianEvent(scope, eventId, eventAsset, eventPerson, name, kind))
                custody.insertActive(ActiveCustody(scope.id, assetId, eventId, person, 1L))
            }
            assign(a, "same", "same-event", "same-person", "Alice Fixture")
            assign(b, "same", "same-event", "same-person", "Bob Fixture")
            custody.insertActive(ActiveCustody(a.id, "orphan", "missing", "x", 1L))
            assign(a, "kind", "kind-event", "x", "Wrong Kind", kind = CustodyEvent.RETURN)
            assign(a, "wrong-person", "person-event", "x", "Wrong Person", eventPerson = "y")
            assign(a, "wrong-asset", "asset-event", "x", "Wrong Asset", eventAsset = "same")
            assign(a, "returned", "stale-event", "x", "Returned Fixture")
            custody.insertEvent(inventoryCustodianEvent(a, "returned-event", "returned", "x",
                "Returned Fixture", CustodyEvent.RETURN, "stale-event"))
            assign(a, "blank", "blank-event", "x", "   ")
            assign(a, "archive", "archive-event", "x", "Archived Fixture")
        }
        val local = repository.readInventorySnapshot(a.id)
        assertEquals(listOf(InventoryCustodianName(a.id, "same", "Alice Fixture")), local.currentCustodians)
        assertEquals(local, repository.observeInventorySnapshot(a.id).first())
        assertEquals(listOf(InventoryCustodianName(b.id, "same", "Bob Fixture")),
            repository.readInventorySnapshot(b.id).currentCustodians)
        assertEquals("000099", local.assets.single { it.id == "same" }.serialNumber)
        assertEquals(AssetAvailability.ASSIGNED.storageKey, local.assets.single { it.id == "same" }.availability)
        assertEquals(0, local.pendingMutationCount)
        assertTrue(repository.readInventorySnapshot(WorkspaceScope.Account("empty-custody-fixture").id)
            .currentCustodians.isEmpty())
    }

    @Test
    fun inventoryCustodianProjectionUpdatesAtomicallyOnReturnAndReassignment() = runBlocking {
        val scope = WorkspaceScope.DEFAULT
        val custody = db.custodyDao()
        db.withTransaction {
            db.assetDao().insertAsset(inventoryCustodianAsset(scope, "shared", "000071"))
            custody.insertEvent(inventoryCustodianEvent(scope, "first", "shared", "a", "Alice Fixture"))
            custody.insertActive(ActiveCustody(scope.id, "shared", "first", "a", 1L))
        }
        var emitted = false
        val returned = kotlinx.coroutines.withTimeout(8_000) {
            repository.observeInventorySnapshot(scope.id).first { snapshot ->
                if (!emitted) {
                    emitted = true
                    assertEquals(AssetAvailability.ASSIGNED.storageKey, snapshot.assets.single().availability)
                    assertEquals("Alice Fixture", snapshot.currentCustodians.single().personName)
                    db.withTransaction {
                        assertEquals(1, custody.finish(scope.id, "shared", "first"))
                        custody.insertEvent(inventoryCustodianEvent(scope, "return", "shared", "a",
                            "Alice Fixture", CustodyEvent.RETURN, "first"))
                    }
                    false
                } else snapshot.currentCustodians.isEmpty()
            }
        }
        assertEquals(AssetAvailability.AVAILABLE.storageKey, returned.assets.single().availability)
        assertTrue(returned.currentCustodians.isEmpty())
        var emptyEmitted = false
        val reassigned = kotlinx.coroutines.withTimeout(8_000) {
            repository.observeInventorySnapshot(scope.id).first { snapshot ->
                if (!emptyEmitted) {
                    emptyEmitted = true
                    assertTrue(snapshot.currentCustodians.isEmpty())
                    db.withTransaction {
                        custody.insertEvent(inventoryCustodianEvent(scope, "second", "shared", "b", "Bob Fixture"))
                        custody.insertActive(ActiveCustody(scope.id, "shared", "second", "b", 2L))
                    }
                    false
                } else snapshot.currentCustodians.isNotEmpty()
            }
        }
        assertEquals(listOf(InventoryCustodianName(scope.id, "shared", "Bob Fixture")), reassigned.currentCustodians)
        assertEquals(AssetAvailability.ASSIGNED.storageKey, reassigned.assets.single().availability)
        assertEquals(0, reassigned.pendingMutationCount)
    }
}
