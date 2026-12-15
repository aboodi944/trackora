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
        fakeGateway.listener?.invoke("uid_A", "a@example.com")
        assertEquals(WorkspaceScope.Account("uid_A"), viewModel.inventoryState.value.scope)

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
        fakeGateway.listener?.invoke("uid_auth", "auth@example.com")
        assertEquals(WorkspaceScope.Account("uid_auth"), viewModel.inventoryState.value.scope)

        viewModel.setWorkspace(WorkspaceScope.GUEST)
        assertEquals(WorkspaceScope.Account("uid_auth"), viewModel.inventoryState.value.scope)
    }

    @Test
    fun `same-tag isolation in Room across distinct account workspaces`() = runBlocking {
        fakeGateway.listener?.invoke("uid_A", "a@example.com")
        val resA = repository.createAsset(
            WorkspaceScope.Account("uid_A").id,
            AssetDraft(assetTag = "TAG-01", manufacturer = "Dell", model = "XPS")
        )
        assertTrue(resA is AssetWriteResult.Success)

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
