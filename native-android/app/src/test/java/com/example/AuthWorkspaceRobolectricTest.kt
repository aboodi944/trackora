package com.example

import android.content.Context
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.AssetDraft
import com.example.data.AssetRepository
import com.example.data.AssetWriteResult
import com.example.data.AuthGateway
import com.example.data.WorkspaceScope
import com.example.ui.AssetViewModel
import kotlinx.coroutines.CompletableDeferred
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
import java.util.LinkedList

class FakeAuthGateway(
    var currentUid: String? = null
) : AuthGateway {
    var listener: ((String?, String?) -> Unit)? = null
    var forceClearCount = 0
    val signInQueue = LinkedList<CompletableDeferred<Result<Pair<String, String>>>>()

    override suspend fun signIn(context: Context): Result<Pair<String, String>> {
        val deferred = synchronized(signInQueue) {
            signInQueue.poll() ?: CompletableDeferred(Result.success(Pair("uid_alpha", "alpha@example.com")))
        }
        val res = deferred.await()
        if (res.isSuccess) {
            currentUid = res.getOrNull()?.first
        }
        return res
    }

    override suspend fun signOut(context: Context) {
        currentUid = null
        listener?.invoke(null, null)
    }

    override fun addAuthStateListener(onAuthChanged: (String?, String?) -> Unit): () -> Unit {
        listener = onAuthChanged
        return { listener = null }
    }

    override fun getCurrentUserUid(): String? = currentUid

    override fun forceClearStaleUser() {
        forceClearCount++
        currentUid = null
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AuthWorkspaceRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repository: AssetRepository
    private lateinit var fakeGateway: FakeAuthGateway
    private val store = ViewModelStore()
    private lateinit var viewModel: AssetViewModel
    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = AssetRepository(db.assetDao(), clock = { System.currentTimeMillis() })
        fakeGateway = FakeAuthGateway()
        viewModel = ViewModelProvider(store, AssetViewModel.provideFactory(repository, fakeGateway))[AssetViewModel::class.java]
    }

    private fun withSync(uid: String? = null, fail: Boolean = false,
        check: (AssetViewModel, List<String>, List<() -> com.example.data.OutboxSession?>) -> Unit) {
        val owner = ViewModelStore()
        fakeGateway.currentUid = uid
        val starts = mutableListOf<String>()
        val sessions = mutableListOf<() -> com.example.data.OutboxSession?>()
        val factory = AssetViewModel.provideFactory(repository, fakeGateway) { session, current ->
            assertTrue(current() === session)
            starts.add(session.uid)
            sessions.add(current)
            if (fail) throw java.io.IOException()
            com.example.data.SyncOutcome.CHECKED
        }
        val vm = ViewModelProvider(owner, factory)[AssetViewModel::class.java]
        val job = vm.viewModelScope.coroutineContext[Job]
        try { check(vm, starts, sessions) } finally {
            owner.clear()
            runBlocking { job?.join() }
        }
        assertTrue(sessions.all { it() == null })
    }

    @Test fun syncStartsOnlyAfterLoginAndStopsOnLogout() = withSync { vm, starts, sessions ->
        assertTrue(starts.isEmpty())
        vm.signInWithGoogle(context) { ok, _ -> assertTrue(ok) }
        assertEquals(listOf("uid_alpha"), starts)
        vm.signOut(context)
        fakeGateway.currentUid = "uid_alpha"
        vm.checkCurrentUser()
        assertTrue(sessions.single()() == null)
        assertEquals(WorkspaceScope.DEFAULT, vm.inventoryState.value.scope)
        assertEquals(AssetViewModel.TestSync.OFF, vm.testSync.value)
    }

    @Test fun restoredLoginStartsOnceAndAccountSwitchRevokesPreviousSession() = withSync("uid_A") { vm, starts, sessions ->
        fakeGateway.listener?.invoke("uid_A", null)
        vm.checkCurrentUser()
        assertEquals(listOf("uid_A"), starts)
        fakeGateway.currentUid = "uid_B"
        fakeGateway.listener?.invoke("uid_B", null)
        assertEquals(listOf("uid_A", "uid_B"), starts)
        assertTrue(sessions.first()() == null)
        assertEquals("uid_B", sessions.last()()?.uid)
    }

    @Test fun restoredLoginAdoptsEmailWithoutReopeningWorkspace() = withSync("uid_A") { vm, starts, sessions ->
        val generation = vm.inventoryState.value.generation
        fakeGateway.listener?.invoke("uid_A", "a@example.com")
        assertEquals(AssetViewModel.AuthState.SignedIn("a@example.com", "uid_A"), vm.authState.value)
        assertEquals(WorkspaceScope.Account("uid_A"), vm.inventoryState.value.scope)
        assertEquals(generation, vm.inventoryState.value.generation)
        assertEquals(listOf("uid_A"), starts)
        assertEquals("uid_A", sessions.single()()?.uid)
    }

    @Test fun laterChecksAndMissingEmailKeepKnownEmail() = withSync { vm, starts, _ ->
        vm.signInWithGoogle(context) { ok, _ -> assertTrue(ok) }
        val signedIn = AssetViewModel.AuthState.SignedIn("alpha@example.com", "uid_alpha")
        val generation = vm.inventoryState.value.generation
        vm.checkCurrentUser()
        assertEquals(signedIn, vm.authState.value)
        // The real gateway reports the UID when Firebase has no email.
        for (missing in listOf(null, "", " ", "uid_alpha")) {
            fakeGateway.listener?.invoke("uid_alpha", missing)
            assertEquals(signedIn, vm.authState.value)
        }
        assertEquals(generation, vm.inventoryState.value.generation)
        assertEquals(listOf("uid_alpha"), starts)
    }

    @Test fun missingEmailFallsBackToOwnUidAfterAccountSwitch() = withSync("uid_A") { vm, starts, _ ->
        fakeGateway.listener?.invoke("uid_A", "a@example.com")
        fakeGateway.currentUid = "uid_B"
        fakeGateway.listener?.invoke("uid_B", " ")
        assertEquals(AssetViewModel.AuthState.SignedIn("uid_B", "uid_B"), vm.authState.value)
        fakeGateway.currentUid = "uid_C"
        vm.checkCurrentUser()
        assertEquals(AssetViewModel.AuthState.SignedIn("uid_C", "uid_C"), vm.authState.value)
        assertEquals(WorkspaceScope.Account("uid_C"), vm.inventoryState.value.scope)
        assertEquals(listOf("uid_A", "uid_B", "uid_C"), starts)
    }

    @Test fun delayedCallbackCannotAssignAnotherAccountsEmail() = withSync("uid_A") { vm, starts, _ ->
        fakeGateway.listener?.invoke("uid_A", "a@example.com")
        fakeGateway.currentUid = "uid_B"
        fakeGateway.listener?.invoke("uid_B", "b@example.com")
        val generation = vm.inventoryState.value.generation
        fakeGateway.listener?.invoke("uid_A", "a@example.com")
        assertEquals(AssetViewModel.AuthState.SignedIn("b@example.com", "uid_B"), vm.authState.value)
        assertEquals(generation, vm.inventoryState.value.generation)
        assertEquals(listOf("uid_A", "uid_B"), starts)

        vm.signOut(context)
        fakeGateway.currentUid = "uid_B"
        fakeGateway.listener?.invoke("uid_B", "b@example.com")
        assertEquals(AssetViewModel.AuthState.SignedOut, vm.authState.value)
        assertEquals(WorkspaceScope.DEFAULT, vm.inventoryState.value.scope)
    }

    @Test fun delayedAccountCallbackDoesNotReopenSignedOutWorkspace() = withSync { vm, starts, _ ->
        fakeGateway.listener?.invoke("uid_A", null)
        assertEquals(WorkspaceScope.DEFAULT, vm.inventoryState.value.scope)
        assertEquals(AssetViewModel.AuthState.SignedOut, vm.authState.value)
        assertTrue(starts.isEmpty())
    }

    @Test fun lateCallbackLeavesVerifiedNewOwnerAlone() = withSync("uid_B") { vm, starts, sessions ->
        val before = vm.authState.value
        fakeGateway.listener?.invoke("uid_A", null)
        assertEquals(before, vm.authState.value)
        assertEquals(WorkspaceScope.Account("uid_B"), vm.inventoryState.value.scope)
        assertEquals(listOf("uid_B"), starts)
        assertEquals("uid_B", sessions.single()()?.uid)
    }

    @Test fun mismatchedSessionRevokesOldWorkspaceUntilVerified() = withSync("uid_A") { vm, starts, sessions ->
        fakeGateway.currentUid = "uid_B"
        fakeGateway.listener?.invoke("uid_A", null)
        assertEquals(WorkspaceScope.DEFAULT, vm.inventoryState.value.scope)
        assertTrue(sessions.single()() == null)
        assertEquals(AssetViewModel.TestSync.OFF, vm.testSync.value)
        fakeGateway.listener?.invoke("uid_B", null)
        assertEquals(listOf("uid_A", "uid_B"), starts)
        assertEquals("uid_B", sessions.last()()?.uid)
    }

    @Test fun manualStopSurvivesRepeatedAuthCallbacks() = withSync("uid_A") { vm, starts, sessions ->
        vm.stopTestSync()
        fakeGateway.listener?.invoke("uid_A", null)
        assertEquals(AssetViewModel.TestSync.OFF, vm.testSync.value)
        vm.startTestSync(WorkspaceScope.Account("uid_A"), vm.inventoryState.value.generation)
        assertEquals(2, starts.size)
        assertTrue(sessions.first()() == null)
        assertEquals(AssetViewModel.TestSync.CHECKED, vm.testSync.value)
    }

    @Test fun failedTransportStaysPendingUntilSessionLoss() = withSync("uid_A", true) { vm, starts, sessions ->
        assertEquals(AssetViewModel.TestSync.PENDING, vm.testSync.value)
        assertEquals(1, starts.size)
        fakeGateway.currentUid = null
        vm.checkCurrentUser()
        assertTrue(sessions.single()() == null)
        assertEquals(WorkspaceScope.DEFAULT, vm.inventoryState.value.scope)
        assertEquals(AssetViewModel.TestSync.OFF, vm.testSync.value)
    }

    @Test fun failedSyncRetriesAfterOneMinuteAndStopsOnPause() = withSync("uid_A", true) { vm, starts, _ ->
        val clock = testDispatcher.scheduler
        clock.advanceTimeBy(59_999L)
        clock.runCurrent()
        assertEquals(1, starts.size)
        clock.advanceTimeBy(1L)
        clock.runCurrent()
        assertEquals(listOf("uid_A", "uid_A"), starts)
        vm.stopTestSync()
        clock.advanceTimeBy(300_001L)
        assertEquals(2, starts.size)
        assertEquals(AssetViewModel.TestSync.OFF, vm.testSync.value)
    }

    @Test fun onlyTheNewAccountPollsAfterASwitch() = withSync("uid_A") { vm, starts, sessions ->
        val clock = testDispatcher.scheduler
        clock.advanceTimeBy(299_999L)
        assertEquals(1, starts.size)
        fakeGateway.currentUid = "uid_B"
        fakeGateway.listener?.invoke("uid_B", null)
        clock.advanceTimeBy(300_001L)
        assertEquals(listOf("uid_A", "uid_B", "uid_B"), starts)
        assertTrue(sessions.first()() == null)
        vm.signOut(context)
        clock.advanceTimeBy(300_001L)
        assertEquals(3, starts.size)
        assertTrue(sessions.all { it() == null })
    }

    @Test fun delayedSyncCompletionCannotChangeNewGenerationAfterReturningToSameAccount() {
        val owner = ViewModelStore()
        fakeGateway.currentUid = "uid_A"
        val starts = mutableListOf<String>()
        val sessions = mutableListOf<() -> com.example.data.OutboxSession?>()
        val delayedOutcome = CompletableDeferred<com.example.data.SyncOutcome>()
        var obsoleteTransportFinished = false
        val factory = AssetViewModel.provideFactory(repository, fakeGateway) { session, current ->
            assertTrue(current() === session)
            starts.add(session.uid)
            sessions.add(current)
            when (starts.size) {
                // Model a transport that completes after its caller has canceled the old session.
                1 -> kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    delayedOutcome.await().also { obsoleteTransportFinished = true }
                }
                2 -> com.example.data.SyncOutcome.CHECKED
                3 -> com.example.data.SyncOutcome.LOCAL_ONLY
                else -> error("Unexpected sync attempt")
            }
        }
        val vm = ViewModelProvider(owner, factory)[AssetViewModel::class.java]
        val job = vm.viewModelScope.coroutineContext[Job]
        try {
            val firstGeneration = vm.inventoryState.value.generation
            assertEquals(listOf("uid_A"), starts)
            assertEquals(AssetViewModel.TestSync.RUNNING, vm.testSync.value)

            fakeGateway.currentUid = "uid_B"
            fakeGateway.listener?.invoke("uid_B", "b@example.com")
            assertEquals(WorkspaceScope.Account("uid_B"), vm.inventoryState.value.scope)
            assertTrue(vm.inventoryState.value.generation > firstGeneration)
            assertEquals(AssetViewModel.TestSync.CHECKED, vm.testSync.value)
            assertTrue(sessions[0]() == null)

            fakeGateway.currentUid = "uid_A"
            fakeGateway.listener?.invoke("uid_A", "a@example.com")
            val reopened = vm.inventoryState.value
            assertEquals(WorkspaceScope.Account("uid_A"), reopened.scope)
            assertTrue(reopened.generation > firstGeneration)
            assertEquals(listOf("uid_A", "uid_B", "uid_A"), starts)
            assertEquals(AssetViewModel.TestSync.LOCAL_ONLY, vm.testSync.value)
            assertTrue(sessions.take(2).all { it() == null })
            assertEquals("uid_A", sessions[2]()?.uid)

            // The previous A transport must not change the status of the new A generation.
            delayedOutcome.complete(com.example.data.SyncOutcome.CONFLICT)
            testDispatcher.scheduler.runCurrent()
            assertTrue(obsoleteTransportFinished)
            assertEquals(reopened.scope, vm.inventoryState.value.scope)
            assertEquals(reopened.generation, vm.inventoryState.value.generation)
            assertEquals(AssetViewModel.TestSync.LOCAL_ONLY, vm.testSync.value)
            assertTrue(sessions.take(2).all { it() == null })
            assertEquals("uid_A", sessions[2]()?.uid)
        } finally {
            delayedOutcome.complete(com.example.data.SyncOutcome.CONFLICT)
            owner.clear()
            runBlocking { job?.join() }
        }
    }

    @After
    fun tearDown() {
        // Drain Room collectors before replacing Dispatchers.Main for the next test.
        val job = viewModel.viewModelScope.coroutineContext[Job]
        try {
            store.clear()
            runBlocking { job?.join() }
        } finally {
            db.close()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `synchronous restoration and active A to B via listener`() = runBlocking {
        fakeGateway.currentUid = "uid_A"
        fakeGateway.listener?.invoke("uid_A", "a@example.com")
        assertEquals(WorkspaceScope.Account("uid_A"), viewModel.inventoryState.value.scope)

        fakeGateway.currentUid = "uid_B"
        fakeGateway.listener?.invoke("uid_B", "b@example.com")
        assertEquals(WorkspaceScope.Account("uid_B"), viewModel.inventoryState.value.scope)
    }

    @Test
    fun `signOut with delayed cleanup and immediate empty state`() = runBlocking {
        fakeGateway.currentUid = "uid_A"
        fakeGateway.listener?.invoke("uid_A", "a@example.com")
        assertEquals(WorkspaceScope.Account("uid_A"), viewModel.inventoryState.value.scope)

        viewModel.signOut(context)

        assertEquals(WorkspaceScope.DEFAULT, viewModel.inventoryState.value.scope)
        assertEquals(AssetViewModel.AuthState.SignedOut, viewModel.authState.value)
    }

    @Test
    fun `explicitly inject listener uid_late AFTER signOut and assert remains signed out and no assets then login`() = runBlocking {
        fakeGateway.currentUid = "uid_A"
        fakeGateway.listener?.invoke("uid_A", "a@example.com")

        viewModel.signOut(context)
        assertEquals(WorkspaceScope.DEFAULT, viewModel.inventoryState.value.scope)

        fakeGateway.currentUid = "uid_late"
        fakeGateway.listener?.invoke("uid_late", "late@example.com")

        assertEquals(WorkspaceScope.DEFAULT, viewModel.inventoryState.value.scope)
        assertEquals(AssetViewModel.AuthState.SignedOut, viewModel.authState.value)
        assertEquals(0, repository.observeAssets(WorkspaceScope.DEFAULT.id).first().size)

        val deferredLogin = CompletableDeferred<Result<Pair<String, String>>>()
        deferredLogin.complete(Result.success(Pair("uid_valid", "valid@example.com")))
        fakeGateway.signInQueue.add(deferredLogin)

        var loginSuccess = false
        viewModel.signInWithGoogle(context) { success, _ ->
            loginSuccess = success
        }
        assertTrue(loginSuccess)
        assertEquals(WorkspaceScope.Account("uid_valid"), viewModel.inventoryState.value.scope)
    }

    @Test
    fun `unauthorized manual account access when authenticated is rejected`() = runBlocking {
        fakeGateway.currentUid = "uid_auth"
        fakeGateway.listener?.invoke("uid_auth", "auth@example.com")
        assertEquals(WorkspaceScope.Account("uid_auth"), viewModel.inventoryState.value.scope)

        viewModel.setWorkspace(WorkspaceScope.GUEST)
        assertEquals(WorkspaceScope.Account("uid_auth"), viewModel.inventoryState.value.scope)
    }

    @Test
    fun `same-tag isolation in Room across distinct account workspaces`() = runBlocking {
        fakeGateway.currentUid = "uid_A"
        fakeGateway.listener?.invoke("uid_A", "a@example.com")
        val resA = repository.createAsset(
            WorkspaceScope.Account("uid_A").id,
            AssetDraft(assetTag = "TAG-01", manufacturer = "Dell", model = "XPS")
        )
        assertTrue(resA is AssetWriteResult.Success)

        fakeGateway.currentUid = "uid_B"
        fakeGateway.listener?.invoke("uid_B", "b@example.com")
        val resB = repository.createAsset(
            WorkspaceScope.Account("uid_B").id,
            AssetDraft(assetTag = "TAG-01", manufacturer = "HP", model = "EliteBook")
        )
        assertTrue(resB is AssetWriteResult.Success)

        val assetsA = repository.observeAssets(WorkspaceScope.Account("uid_A").id).first()
        val assetsB = repository.observeAssets(WorkspaceScope.Account("uid_B").id).first()

        assertEquals(1, assetsA.size)
        assertEquals("Dell", assetsA.first().manufacturer)
        assertEquals(1, assetsB.size)
        assertEquals("HP", assetsB.first().manufacturer)
    }

    @Test
    fun `non-null listener during pending valid login does not force-clear`() = runBlocking {
        val deferredA = CompletableDeferred<Result<Pair<String, String>>>()
        fakeGateway.signInQueue.add(deferredA)

        var success = false
        viewModel.signInWithGoogle(context) { s, _ -> success = s }

        fakeGateway.listener?.invoke("uid_pending", "pending@example.com")

        deferredA.complete(Result.success(Pair("uid_new", "new@example.com")))

        assertTrue(success)
        assertEquals(0, fakeGateway.forceClearCount)
    }

    @Test
    fun `sign in cancellation or superseding ignores stale result`() = runBlocking {
        val deferredA = CompletableDeferred<Result<Pair<String, String>>>()
        fakeGateway.signInQueue.add(deferredA)

        viewModel.signInWithGoogle(context) { _, _ -> }
        viewModel.signOut(context)

        deferredA.complete(Result.success(Pair("uid_stale", "stale@example.com")))

        assertEquals(AssetViewModel.AuthState.SignedOut, viewModel.authState.value)
        assertEquals(WorkspaceScope.DEFAULT, viewModel.inventoryState.value.scope)
    }

    @Test
    fun `delayed failure of A after signOut then successful B keeps B active`() = runBlocking {
        val deferredA = CompletableDeferred<Result<Pair<String, String>>>()
        val deferredB = CompletableDeferred<Result<Pair<String, String>>>()
        fakeGateway.signInQueue.add(deferredA)
        fakeGateway.signInQueue.add(deferredB)

        var successA = true
        var errorA: String? = null
        viewModel.signInWithGoogle(context) { s, err ->
            successA = s
            errorA = err
        }
        viewModel.signOut(context)

        var successB = false
        viewModel.signInWithGoogle(context) { s, _ -> successB = s }

        // Complete B first
        deferredB.complete(Result.success(Pair("uid_B", "b@example.com")))
        assertTrue(successB)
        assertEquals(WorkspaceScope.Account("uid_B"), viewModel.inventoryState.value.scope)

        // Complete A with failure
        deferredA.complete(Result.failure(Exception("Timeout A")))

        // Assert A really returned failure
        assertTrue(!successA)
        assertTrue(errorA != null)

        // Verify B remains active
        assertEquals(WorkspaceScope.Account("uid_B"), viewModel.inventoryState.value.scope)
        assertEquals(AssetViewModel.AuthState.SignedIn("b@example.com", "uid_B"), viewModel.authState.value)
    }

    @Test
    fun `sign-in failure then retry succeeds without real network calls`() = runBlocking {
        val deferredFail = CompletableDeferred<Result<Pair<String, String>>>()
        val deferredSuccess = CompletableDeferred<Result<Pair<String, String>>>()
        fakeGateway.signInQueue.add(deferredFail)
        fakeGateway.signInQueue.add(deferredSuccess)

        var success1 = true
        var error1: String? = null
        viewModel.signInWithGoogle(context) { s, err ->
            success1 = s
            error1 = err
        }
        deferredFail.complete(Result.failure(Exception("Network error")))

        assertTrue(!success1)
        assertTrue(error1 != null)
        assertEquals(AssetViewModel.AuthState.SignedOut, viewModel.authState.value)

        var success2 = false
        viewModel.signInWithGoogle(context) { s, _ ->
            success2 = s
        }
        deferredSuccess.complete(Result.success(Pair("uid_retry", "retry@example.com")))

        assertTrue(success2)
        assertEquals(WorkspaceScope.Account("uid_retry"), viewModel.inventoryState.value.scope)
        assertEquals(AssetViewModel.AuthState.SignedIn("retry@example.com", "uid_retry"), viewModel.authState.value)
    }
}
