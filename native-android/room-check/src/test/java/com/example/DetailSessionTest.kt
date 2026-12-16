package com.example

import android.content.Context
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.ui.AssetViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DetailSessionTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val auth = FakeAuthGateway("first")
    private val held = CompletableDeferred<Unit>()
    private val release = CompletableDeferred<Unit>()
    private fun switchTo(uid: String) {
        auth.currentUid = uid
        auth.listener!!.invoke(uid, null)
    }

    private fun checkSession(block: suspend CoroutineScope.(AssetViewModel) -> Unit) = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val db = AppDatabase.createInMemory(context)
        val store = ViewModelStore()
        val dao = db.assetDao()
        val delayed = object : AssetDao by dao {
            override suspend fun deviceRow(workspaceId: String, id: String): DeviceAsset? {
                val result = dao.deviceRow(workspaceId, id)
                held.complete(Unit)
                release.await()
                return result
            }
        }
        val vm = ViewModelProvider(store, AssetViewModel.provideFactory(AssetRepository(delayed), auth))[AssetViewModel::class.java]
        val job = vm.viewModelScope.coroutineContext[Job]
        try {
            for (uid in listOf("first", "second")) {
                dao.insertAsset(AssetEntity("shared", WorkspaceScope.Account(uid).id, "IT-1", "it-1",
                    "Maker", "Book", "001", uid, "LAPTOP", "AVAILABLE", createdAt = 5, updatedAt = 5))
            }
            withTimeout(8000) { block(vm) }
        } finally {
            release.complete(Unit)
            store.clear()
            job?.join()
            db.close()
            Dispatchers.resetMain()
        }
    }

    @Test fun existingStreamClearsOnSwitchAndFreshStreamUsesNewOwner() = checkSession { vm ->
        val stream = vm.observeAsset("shared")
        val seen = mutableListOf<String?>()
        stream.take(2).collect { row ->
            seen.add(row?.location)
            if (seen.size == 1) switchTo("second")
        }
        assertEquals(listOf("first", null), seen)
        assertEquals("second", vm.observeAsset("shared").first()?.location)
    }

    @Test fun deferredSubscriptionCannotReopenAfterSameOwnerReturns() = checkSession { vm ->
        val old = vm.observeAsset("shared")
        switchTo("second")
        switchTo("first")
        assertNull(old.first())
        assertEquals("first", vm.observeAsset("shared").first()?.location)
    }

    @Test fun logoutDiscardsAlreadyReadEditForm() = checkSession { vm ->
        val read = async { vm.loadAsset("shared") }
        held.await()
        vm.signOut(context)
        release.complete(Unit)
        assertNull(read.await())
        assertEquals(WorkspaceScope.DEFAULT, vm.inventoryState.value.scope)
    }

    @Test fun delayedEditCannotCrossAwayAndBack() = checkSession { vm ->
        val read = async { vm.loadAsset("shared") }
        held.await()
        switchTo("second")
        switchTo("first")
        release.complete(Unit)
        assertNull(read.await())
        assertEquals("first", vm.loadAsset("shared")?.location)
    }

    @Test fun rapidSwitchesNeverReopenAnEarlierEdit() = checkSession { vm ->
        val read = async { vm.loadAsset("shared") }
        held.await()
        val opened = vm.inventoryState.value.generation
        repeat(12) { index ->
            val uid = if (index % 2 == 0) "second" else "first"
            vm.setSearchQuery("private filter")
            switchTo(uid)
            yield()
            val state = vm.inventoryState.value
            assertEquals(opened + index + 1L, state.generation)
            assertEquals(WorkspaceScope.Account(uid), state.scope)
            assertEquals("", state.searchQuery)
            assertTrue(state.assets.all { it.workspaceId == state.scope.id })
        }
        release.complete(Unit)
        assertNull(read.await())
        assertEquals("first", vm.loadAsset("shared")?.location)
    }

    private fun supersedeLogin(vm: AssetViewModel): CompletableDeferred<Result<Pair<String, String>>> {
        vm.signOut(context)
        val first = CompletableDeferred<Result<Pair<String, String>>>()
        auth.signInQueue.add(first)
        vm.signInWithGoogle(context) { _, _ -> }
        vm.signOut(context)
        auth.signInQueue.add(CompletableDeferred(Result.success("second" to "second")))
        vm.signInWithGoogle(context) { ok, _ -> assertTrue(ok) }
        assertEquals(WorkspaceScope.Account("second"), vm.inventoryState.value.scope)
        return first
    }

    @Test fun lateSuccessBeforeListenerRequiresExplicitLogin() = checkSession { vm ->
        val first = supersedeLogin(vm)
        first.complete(Result.success("first" to "first"))
        assertEquals(WorkspaceScope.DEFAULT, vm.inventoryState.value.scope)
        assertEquals(AssetViewModel.AuthState.SignedOut, vm.authState.value)
        assertNull(auth.currentUid)
        auth.listener!!.invoke("first", null)
        assertNull(vm.loadAfterRelease())
        auth.signInQueue.add(CompletableDeferred(Result.success("second" to "second")))
        vm.signInWithGoogle(context) { ok, _ -> assertTrue(ok) }
        assertEquals("second", vm.loadAsset("shared")?.location)
    }

    private suspend fun AssetViewModel.loadAfterRelease(): AssetEntity? {
        release.complete(Unit)
        return loadAsset("shared")
    }

    @Test fun listenerBeforeStaleCompletionCannotOpenFirstAccount() = checkSession { vm ->
        val first = supersedeLogin(vm)
        switchTo("first")
        assertEquals(WorkspaceScope.DEFAULT, vm.inventoryState.value.scope)
        first.complete(Result.success("first" to "first"))
        assertNull(auth.currentUid)
        assertEquals(WorkspaceScope.DEFAULT, vm.inventoryState.value.scope)
    }

    @Test fun resumingDuringSupersededLoginCannotSelectOldOwner() = checkSession { vm ->
        val first = supersedeLogin(vm)
        auth.currentUid = "first"
        vm.checkCurrentUser()
        assertEquals(WorkspaceScope.DEFAULT, vm.inventoryState.value.scope)
        first.complete(Result.failure(IllegalStateException()))
        assertNull(auth.currentUid)
    }

    @Test fun lateSameOwnerResultKeepsCurrentSession() = checkSession { vm ->
        val first = supersedeLogin(vm)
        val before = vm.inventoryState.value.generation
        first.complete(Result.success("second" to "second"))
        assertEquals(before, vm.inventoryState.value.generation)
        assertEquals(0, auth.forceClearCount)
        assertEquals("second", vm.loadAfterRelease()?.location)
    }
}
