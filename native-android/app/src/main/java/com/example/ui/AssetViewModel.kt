package com.example.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import com.example.data.Build43GuestBridge
import com.example.data.LocalUpgradeGeneration
import com.example.data.UpgradeResult
import com.example.data.AccountSessionGate
import com.example.data.AppDatabase
import com.example.data.AssetAvailability
import com.example.data.AssetCategory
import com.example.data.AssetDraft
import com.example.data.AssetEntity
import com.example.data.AssetRepository
import com.example.data.AssetWriteResult
import com.example.data.AuthGateway
import com.example.data.RealAuthGateway
import com.example.data.WorkspaceScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class WorkspaceSummary(
    val activeCount: Int = 0,
    val availableCount: Int = 0,
    val assignedCount: Int = 0,
    val maintenanceCount: Int = 0,
    val archivedCount: Int = 0,
    val pendingMutationCount: Int = 0
)

data class WorkspaceInventoryState(
    val scope: WorkspaceScope,
    val generation: Long,
    val assets: List<AssetEntity> = emptyList(),
    val pendingMutationCount: Int = 0,
    val searchQuery: String = "",
    val selectedCategory: AssetCategory? = null,
    val selectedAvailability: AssetAvailability? = null,
    val showArchived: Boolean = false
) {
    fun computeSummary(): WorkspaceSummary {
        val active = assets.filter { !it.isArchived }
        return WorkspaceSummary(
            activeCount = active.size,
            availableCount = active.count { it.availability == AssetAvailability.AVAILABLE.storageKey },
            assignedCount = active.count { it.availability == AssetAvailability.ASSIGNED.storageKey },
            maintenanceCount = active.count { it.availability == AssetAvailability.MAINTENANCE.storageKey },
            archivedCount = assets.count { it.isArchived },
            pendingMutationCount = pendingMutationCount
        )
    }

    fun computeFilteredAssets(): List<AssetEntity> {
        val trimmedQuery = searchQuery.trim()
        return assets.filter { asset ->
            val matchesArchive = if (showArchived) asset.isArchived else !asset.isArchived
            val matchesCategory = selectedCategory == null || asset.category == selectedCategory.storageKey
            val matchesAvailability = selectedAvailability == null || asset.availability == selectedAvailability.storageKey
            val matchesQuery = trimmedQuery.isEmpty() ||
                asset.assetTag.contains(trimmedQuery, ignoreCase = true) ||
                asset.manufacturer.contains(trimmedQuery, ignoreCase = true) ||
                asset.model.contains(trimmedQuery, ignoreCase = true) ||
                asset.serialNumber.contains(trimmedQuery, ignoreCase = true) ||
                asset.location.contains(trimmedQuery, ignoreCase = true)
            matchesArchive && matchesCategory && matchesAvailability && matchesQuery
        }
    }
}

class AssetViewModel(
    private val repository: AssetRepository,
    private val authGateway: AuthGateway = RealAuthGateway(),
    private val database: AppDatabase? = null
) : ViewModel() {

    enum class TestSync { OFF, RUNNING, CHECKED, PENDING }
    private val sync = MutableStateFlow(TestSync.OFF)
    val testSync = sync.asStateFlow()
    private var syncJob: Job? = null

    fun stopTestSync() {
        syncJob?.cancel()
        syncJob = null
        sync.value = TestSync.OFF
    }

    fun startTestSync(expected: WorkspaceScope.Account, generation: Long) {
        val db = database ?: return
        if (authGateway !is RealAuthGateway || syncJob != null) return
        val session = com.example.data.OutboxSession(expected.uid)
        fun active() = session.takeIf {
            val state = inventoryState.value
            state.scope == expected && state.generation == generation &&
                (authState.value as? AuthState.SignedIn)?.uid == expected.uid
        }
        if (active() == null) return
        syncJob = viewModelScope.launch {
            while (active() != null) {
                sync.value = TestSync.RUNNING
                val ok = try {
                    com.example.data.LegacyFirestoreSource.syncExisting(db, session, ::active)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) { false }
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (active() == null) break
                sync.value = if (ok) TestSync.CHECKED else TestSync.PENDING
                kotlinx.coroutines.withTimeoutOrNull(if (ok) 300_000L else 60_000L) {
                    val count = inventoryState.value.pendingMutationCount
                    inventoryState.first { it.pendingMutationCount != count || (ok && it.pendingMutationCount > 0) }
                }
            }
        }
    }

    // Kept for one authenticated workspace generation. No cloud writes on the Play path.
    @Volatile private var restoreSession: com.example.data.OutboxSession? = null
    private var restoring = false

    suspend fun restoreAccountAssets(expected: WorkspaceScope.Account, generation: Long): com.example.data.RestoreResult {
        val noSession = com.example.data.RestoreResult.Failed.SESSION
        val db = database ?: return noSession
        if (restoring || activeTicket != null || authGateway !is RealAuthGateway) return noSession
        val session = restoreSession?.takeIf { it.uid == expected.uid }
            ?: com.example.data.OutboxSession(expected.uid)
        fun matches(): Boolean {
            val state = inventoryState.value
            return state.scope == expected && state.generation == generation &&
                (authState.value as? AuthState.SignedIn)?.uid == expected.uid
        }
        if (!matches()) return noSession
        restoreSession = session
        restoring = true
        return try {
            com.example.data.LegacyFirestoreSource.restoreAccount(db, session) {
                session.takeIf { restoreSession === session && matches() }
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            com.example.data.RestoreResult.Failed.STORAGE
        } finally {
            restoring = false
        }
    }

    private val accountSessionGate = AccountSessionGate()
    private val _authState = MutableStateFlow<AuthState>(AuthState.SignedOut)
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    @Volatile private var guestImport: LocalUpgradeGeneration? = null

    // Launched by the signed-out Settings screen on main. Never infer sign-out from an SDK failure.
    suspend fun importGuestAssets(context: Context): UpgradeResult {
        val db = database ?: return UpgradeResult.Failed.STORAGE
        if (authGateway !is RealAuthGateway || guestImport != null || activeTicket != null ||
            !Build43GuestBridge.allowed(context.packageName, context.applicationInfo.flags))
            return UpgradeResult.Failed.SESSION
        val token = LocalUpgradeGeneration()
        val generation = inventoryState.value.generation
        guestImport = token
        try {
            val auth = com.google.firebase.auth.FirebaseAuth.getInstance()
            return Build43GuestBridge.run(context, db, token) {
                val state = inventoryState.value
                token.takeIf {
                    guestImport === token && state.scope == WorkspaceScope.DEFAULT &&
                        state.generation == generation && authState.value is AuthState.SignedOut &&
                        auth.currentUser == null
                }
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return UpgradeResult.Failed.STORAGE
        } finally {
            if (guestImport === token) guestImport = null
        }
    }

    private var activeTicket: Long? = null

    private val _inventoryState = MutableStateFlow(
        WorkspaceInventoryState(
            scope = WorkspaceScope.DEFAULT,
            generation = 1L
        )
    )
    val inventoryState: StateFlow<WorkspaceInventoryState> = _inventoryState.asStateFlow()

    val currentWorkspace: StateFlow<WorkspaceScope> = inventoryState
        .map { it.scope }
        .stateIn(viewModelScope, SharingStarted.Eagerly, WorkspaceScope.DEFAULT)

    val workspaceAssets: StateFlow<List<AssetEntity>> = inventoryState
        .map { it.assets }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val pendingMutationCount: StateFlow<Int> = inventoryState
        .map { it.pendingMutationCount }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    val searchQuery: StateFlow<String> = inventoryState
        .map { it.searchQuery }
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    val selectedCategory: StateFlow<AssetCategory?> = inventoryState
        .map { it.selectedCategory }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val selectedAvailability: StateFlow<AssetAvailability?> = inventoryState
        .map { it.selectedAvailability }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val showArchived: StateFlow<Boolean> = inventoryState
        .map { it.showArchived }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val workspaceSummary: StateFlow<WorkspaceSummary> = inventoryState.map { state ->
        state.computeSummary()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, WorkspaceSummary())

    val filteredAssets: StateFlow<List<AssetEntity>> = inventoryState.map { state ->
        state.computeFilteredAssets()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private var inventoryCollectorJob: Job? = null
    private val removeListener: () -> Unit

    init {
        launchInventoryCollector(WorkspaceScope.DEFAULT, 1L)
        checkCurrentUser()
        removeListener = authGateway.addAuthStateListener { uid, email ->
            if (uid != null) guestImport = null
            if (activeTicket != null) {
                return@addAuthStateListener
            }
            if (!accountSessionGate.acceptsListener()) {
                if (uid != null && _authState.value is AuthState.SignedOut && uid == authGateway.getCurrentUserUid()) {
                    authGateway.forceClearStaleUser()
                }
                return@addAuthStateListener
            }
            if (uid != null) {
                if (_authState.value !is AuthState.SignedIn || (_authState.value as AuthState.SignedIn).uid != uid) {
                    _authState.value = AuthState.SignedIn(email ?: uid, uid)
                    setAuthenticatedWorkspace(uid)
                }
            } else {
                _authState.value = AuthState.SignedOut
                if (_inventoryState.value.scope is WorkspaceScope.Account) {
                    setWorkspace(WorkspaceScope.DEFAULT)
                }
            }
        }
    }

    override fun onCleared() {
        guestImport = null
        restoreSession = null
        super.onCleared()
        try {
            removeListener()
        } catch (e: Exception) {}
    }

    fun setWorkspace(scope: WorkspaceScope) {
        if (_authState.value is AuthState.SignedIn) {
            return
        }
        if (scope is WorkspaceScope.Account) {
            return
        }
        if (_inventoryState.value.scope != scope) {
            val nextGen = _inventoryState.value.generation + 1L
            _inventoryState.value = WorkspaceInventoryState(
                scope = scope,
                generation = nextGen,
                assets = emptyList(),
                pendingMutationCount = 0,
                searchQuery = "",
                selectedCategory = null,
                selectedAvailability = null,
                showArchived = false
            )
            launchInventoryCollector(scope, nextGen)
        }
    }

    private fun setAuthenticatedWorkspace(uid: String) {
        val scope = WorkspaceScope.Account(uid)
        if (_inventoryState.value.scope != scope) {
            val nextGen = _inventoryState.value.generation + 1L
            _inventoryState.value = WorkspaceInventoryState(
                scope = scope,
                generation = nextGen,
                assets = emptyList(),
                pendingMutationCount = 0,
                searchQuery = "",
                selectedCategory = null,
                selectedAvailability = null,
                showArchived = false
            )
            launchInventoryCollector(scope, nextGen)
        }
    }

    private fun launchInventoryCollector(scope: WorkspaceScope, generation: Long) {
        restoreSession = null
        stopTestSync()
        inventoryCollectorJob?.cancel()
        inventoryCollectorJob = viewModelScope.launch {
            combine(
                repository.observeAssets(scope.id),
                repository.observePendingMutationCount(scope.id)
            ) { assets, pendingCount ->
                assets to pendingCount
            }.collect { (assets, pendingCount) ->
                val current = _inventoryState.value
                if (current.scope == scope && current.generation == generation) {
                    _inventoryState.value = current.copy(
                        assets = assets,
                        pendingMutationCount = pendingCount
                    )
                }
            }
        }
    }

    fun setSearchQuery(query: String) {
        _inventoryState.value = _inventoryState.value.copy(searchQuery = query)
    }

    fun setCategoryFilter(category: AssetCategory?) {
        _inventoryState.value = _inventoryState.value.copy(selectedCategory = category)
    }

    fun setAvailabilityFilter(availability: AssetAvailability?) {
        _inventoryState.value = _inventoryState.value.copy(selectedAvailability = availability)
    }

    fun setShowArchived(show: Boolean) {
        _inventoryState.value = _inventoryState.value.copy(showArchived = show)
    }

    fun observeAsset(assetId: String): Flow<AssetEntity?> {
        return repository.observeAsset(_inventoryState.value.scope.id, assetId)
    }

    suspend fun loadAsset(assetId: String): AssetEntity? {
        val state = _inventoryState.value
        val asset = repository.getAssetById(state.scope.id, assetId)
        return if (asset != null && asset.workspaceId == state.scope.id) asset else null
    }

    fun saveAsset(
        assetId: String?,
        expectedVersion: Long?,
        formSessionGeneration: Long,
        draft: AssetDraft,
        onResult: (AssetWriteResult) -> Unit
    ) {
        val currentState = _inventoryState.value
        if (currentState.generation != formSessionGeneration) {
            onResult(AssetWriteResult.WorkspaceSessionMismatch)
            return
        }
        viewModelScope.launch {
            val latestState = _inventoryState.value
            if (latestState.generation != formSessionGeneration || latestState.scope.id != currentState.scope.id) {
                onResult(AssetWriteResult.WorkspaceSessionMismatch)
                return@launch
            }
            val result = if (assetId == null) {
                repository.createAsset(latestState.scope.id, draft)
            } else {
                val version = expectedVersion ?: 0L
                repository.updateAsset(latestState.scope.id, assetId, version, draft)
            }
            val postState = _inventoryState.value
            if (postState.generation == formSessionGeneration && postState.scope.id == latestState.scope.id) {
                onResult(result)
            } else {
                onResult(AssetWriteResult.WorkspaceSessionMismatch)
            }
        }
    }

    fun setArchived(
        assetId: String,
        expectedVersion: Long,
        formSessionGeneration: Long,
        archive: Boolean,
        onResult: (AssetWriteResult) -> Unit
    ) {
        val currentState = _inventoryState.value
        if (currentState.generation != formSessionGeneration) {
            onResult(AssetWriteResult.WorkspaceSessionMismatch)
            return
        }
        viewModelScope.launch {
            val latestState = _inventoryState.value
            if (latestState.generation != formSessionGeneration || latestState.scope.id != currentState.scope.id) {
                onResult(AssetWriteResult.WorkspaceSessionMismatch)
                return@launch
            }
            val result = repository.setArchived(latestState.scope.id, assetId, expectedVersion, archive)
            val postState = _inventoryState.value
            if (postState.generation == formSessionGeneration && postState.scope.id == latestState.scope.id) {
                onResult(result)
            } else {
                onResult(AssetWriteResult.WorkspaceSessionMismatch)
            }
        }
    }

    sealed interface AuthState {
        object SignedOut : AuthState
        object SigningIn : AuthState
        data class SignedIn(val email: String, val uid: String) : AuthState
    }

    fun checkCurrentUser() {
        try {
            val uid = authGateway.getCurrentUserUid()
            if (uid != null && uid.isNotEmpty()) {
                _authState.value = AuthState.SignedIn(uid, uid)
                setAuthenticatedWorkspace(uid)
            } else {
                _authState.value = AuthState.SignedOut
            }
        } catch (e: Exception) {
            _authState.value = AuthState.SignedOut
        }
    }

    fun signInWithGoogle(context: Context, onResult: (Boolean, String?) -> Unit) {
        guestImport = null
        val ticket = accountSessionGate.begin()
        if (ticket == null) {
            onResult(false, "Sign-in already in progress")
            return
        }
        restoreSession = null
        stopTestSync()
        activeTicket = ticket
        _authState.value = AuthState.SigningIn

        viewModelScope.launch {
            val result = try {
                authGateway.signIn(context)
            } catch (e: Exception) {
                Result.failure(e)
            }

            if (activeTicket != ticket) {
                if (result.isFailure) {
                    onResult(false, "Sign-in failed")
                }
                return@launch
            }
            activeTicket = null

            val firebaseUid = authGateway.getCurrentUserUid()
            result.fold(
                onSuccess = { (uid, email) ->
                    val accepted = accountSessionGate.finish(ticket, uid, firebaseUid)
                    if (accepted) {
                        _authState.value = AuthState.SignedIn(email, uid)
                        setAuthenticatedWorkspace(uid)
                        onResult(true, null)
                    } else {
                        _authState.value = AuthState.SignedOut
                        onResult(false, "Authentication session mismatch")
                    }
                },
                onFailure = { err ->
                    accountSessionGate.finish(ticket, null, null)
                    _authState.value = AuthState.SignedOut
                    val safeMsg = when {
                        err.message?.contains("unconfigured", true) == true -> "Google Sign-In is not configured."
                        err.message?.contains("not initialized", true) == true -> "Firebase is not initialized."
                        else -> "Sign-in failed. Please try again."
                    }
                    onResult(false, safeMsg)
                }
            )
        }
    }

    fun signOut(context: Context) {
        guestImport = null
        activeTicket = null
        accountSessionGate.signOut()
        _authState.value = AuthState.SignedOut
        setWorkspace(WorkspaceScope.DEFAULT)

        viewModelScope.launch {
            try {
                authGateway.signOut(context)
            } catch (e: Exception) {}
        }
    }

    companion object {
        fun provideFactory(context: Context, authGateway: AuthGateway = RealAuthGateway()): ViewModelProvider.Factory {
            val db = AppDatabase.getDatabase(context)
            return provideFactory(AssetRepository(db.assetDao()), authGateway, db)
        }

        fun provideFactory(repository: AssetRepository, authGateway: AuthGateway = RealAuthGateway(), db: AppDatabase? = null): ViewModelProvider.Factory {
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return AssetViewModel(repository, authGateway, db) as T
                }
            }
        }
    }
}
