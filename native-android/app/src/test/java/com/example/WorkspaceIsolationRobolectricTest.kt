package com.example

import android.content.Context
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelProvider
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.AssetDraft
import com.example.data.AssetRepository
import com.example.data.AssetWriteResult
import com.example.data.WorkspaceScope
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
}
