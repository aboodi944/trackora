package com.example

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.AssetRepository
import com.example.data.OutboxSession
import com.example.data.SyncOutcome
import com.example.data.RestoreResult
import com.example.ui.AssetViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RequestCancellationTest {
    private val auth = FakeAuthGateway("first")
    private val clock = TestCoroutineScheduler()
    private val attempts = mutableListOf<OutboxSession>()
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun scenario(check: (AssetViewModel) -> Unit) {
        Dispatchers.setMain(UnconfinedTestDispatcher(clock))
        val db = AppDatabase.createInMemory(context)
        val store = ViewModelStore()
        val factory = AssetViewModel.provideFactory(AssetRepository(db.assetDao()), auth) { session, active ->
            assertSame(session, active())
            attempts.add(session)
            if (attempts.size == 1) suspendCancellableCoroutine<Unit> { it.cancel() }
            SyncOutcome.CHECKED
        }
        val vm = ViewModelProvider(store, factory)[AssetViewModel::class.java]
        val job = vm.viewModelScope.coroutineContext[Job]
        try {
            assertEquals(1, attempts.size)
            assertEquals(AssetViewModel.TestSync.PENDING, vm.testSync.value)
            check(vm)
        } finally {
            store.clear()
            runBlocking { job?.join() }
            db.close()
            Dispatchers.resetMain()
        }
    }

    @Test fun cancelledRequestRetriesOnceAtNormalInterval() = scenario { vm ->
        clock.advanceTimeBy(59_999)
        clock.runCurrent()
        assertEquals(1, attempts.size)
        clock.advanceTimeBy(1)
        clock.runCurrent()
        assertEquals(2, attempts.size)
        assertSame(attempts[0], attempts[1])
        assertEquals(AssetViewModel.TestSync.CHECKED, vm.testSync.value)
    }

    @Test fun restoreOutcomesDistinguishConflictFromRetry() {
        val applied = RestoreResult.Success(0, 0)
        assertEquals(SyncOutcome.CONFLICT, SyncOutcome.from(RestoreResult.Failed.CONFLICT, 1))
        assertEquals(SyncOutcome.LOCAL_ONLY, SyncOutcome.from(RestoreResult.NeedsReview(applied, 1), 0))
        assertEquals(SyncOutcome.RETRY, SyncOutcome.from(RestoreResult.NeedsReview(applied, 0, 1), 0))
        assertEquals(SyncOutcome.RETRY, SyncOutcome.from(RestoreResult.Failed.STORAGE, 0))
        assertEquals(SyncOutcome.RETRY, SyncOutcome.from(applied, 1))
        assertEquals(SyncOutcome.CHECKED, SyncOutcome.from(applied, 0))
    }

    @Test fun newOwnerDoesNotInheritConflictOrOldRetry() {
        Dispatchers.setMain(UnconfinedTestDispatcher(clock))
        val db = AppDatabase.createInMemory(context)
        val store = ViewModelStore()
        val factory = AssetViewModel.provideFactory(AssetRepository(db.assetDao()), auth) { session, _ ->
            attempts.add(session)
            if (session.uid == "first") SyncOutcome.CONFLICT else SyncOutcome.CHECKED
        }
        val vm = ViewModelProvider(store, factory)[AssetViewModel::class.java]
        val job = vm.viewModelScope.coroutineContext[Job]
        try {
            assertEquals(AssetViewModel.TestSync.CONFLICT, vm.testSync.value)
            auth.currentUid = "second"
            auth.listener!!.invoke("second", null)
            clock.advanceTimeBy(60_001)
            assertEquals(listOf("first", "second"), attempts.map { it.uid })
            assertEquals(AssetViewModel.TestSync.CHECKED, vm.testSync.value)
        } finally {
            store.clear()
            runBlocking { job?.join() }
            db.close()
            Dispatchers.resetMain()
        }
    }

    @Test fun manualStopPreventsRetry() = scenario { vm ->
        vm.stopTestSync()
        clock.advanceTimeBy(300_001)
        assertEquals(1, attempts.size)
        assertEquals(AssetViewModel.TestSync.OFF, vm.testSync.value)
    }

    @Test fun signingOutPreventsRetry() = scenario { vm ->
        vm.signOut(context)
        clock.advanceTimeBy(300_001)
        assertEquals(1, attempts.size)
        assertEquals(AssetViewModel.TestSync.OFF, vm.testSync.value)
    }

    @Test fun switchingOwnersCancelsOldTimer() = scenario { vm ->
        auth.currentUid = "second"
        auth.listener!!.invoke("second", null)
        clock.advanceTimeBy(60_001)
        assertEquals(listOf("first", "second"), attempts.map { it.uid })
        assertEquals(AssetViewModel.TestSync.CHECKED, vm.testSync.value)
    }

    private fun scenario(transport: com.example.ui.AccountSyncTransport, check: (AssetViewModel) -> Unit) {
        Dispatchers.setMain(UnconfinedTestDispatcher(clock))
        val db = AppDatabase.createInMemory(context)
        val store = ViewModelStore()
        val factory = AssetViewModel.provideFactory(AssetRepository(db.assetDao()), auth, transport)
        val vm = ViewModelProvider(store, factory)[AssetViewModel::class.java]
        val job = vm.viewModelScope.coroutineContext[Job]
        try {
            check(vm)
        } finally {
            store.clear()
            runBlocking { job?.join() }
            db.close()
            Dispatchers.resetMain()
        }
    }

    @Test fun stalledAttemptExpiresAndRetriesWithoutReopeningItsGuard() {
        val reply = CompletableDeferred<SyncOutcome>()
        lateinit var expired: () -> OutboxSession?
        scenario({ session, active ->
            assertSame(session, active())
            attempts.add(session)
            if (attempts.size == 1) {
                expired = active
                reply.await()
            } else {
                assertNull(expired())
                SyncOutcome.CHECKED
            }
        }) { vm ->
            clock.advanceTimeBy(119_999)
            clock.runCurrent()
            assertEquals(AssetViewModel.TestSync.RUNNING, vm.testSync.value)
            assertSame(attempts.single(), expired())
            clock.advanceTimeBy(1)
            clock.runCurrent()
            assertEquals(AssetViewModel.TestSync.PENDING, vm.testSync.value)
            assertNull(expired())
            clock.advanceTimeBy(59_999)
            clock.runCurrent()
            assertEquals(1, attempts.size)
            clock.advanceTimeBy(1)
            clock.runCurrent()
            assertEquals(2, attempts.size)
            assertSame(attempts[0], attempts[1])
            reply.complete(SyncOutcome.CONFLICT)
            clock.runCurrent()
            assertNull(expired())
            assertEquals(AssetViewModel.TestSync.CHECKED, vm.testSync.value)
        }
    }

    @Test fun ownerSwitchDuringStallInvalidatesReplyAndTimeout() {
        val reply = CompletableDeferred<SyncOutcome>()
        lateinit var old: () -> OutboxSession?
        scenario({ session, active ->
            attempts.add(session)
            if (session.uid == "first") {
                old = active
                reply.await()
            } else SyncOutcome.CHECKED
        }) { vm ->
            clock.advanceTimeBy(30_000)
            auth.currentUid = "second"
            auth.listener!!.invoke("second", null)
            reply.complete(SyncOutcome.RETRY)
            clock.advanceTimeBy(180_001)
            clock.runCurrent()
            assertNull(old())
            assertEquals(listOf("first", "second"), attempts.map { it.uid })
            assertEquals(AssetViewModel.TestSync.CHECKED, vm.testSync.value)
        }
    }
}
