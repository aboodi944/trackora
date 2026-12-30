package com.example.ui

import android.content.Context
import com.example.data.SyncOutcome
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import com.example.data.AccountSessionGate
import com.example.data.AppDatabase
import com.example.data.AssetAvailability
import com.example.data.AssetCategory
import com.example.data.AssetDraft
import com.example.data.SavedAssetView
import com.example.data.AssetEntity
import com.example.data.AssetRepository
import com.example.data.InventoryCustodianName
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class WorkspaceSummary(
    val activeCount: Int = 0,
    val availableCount: Int = 0,
    val assignedCount: Int = 0,
    val maintenanceCount: Int = 0,
    val archivedCount: Int = 0,
    val pendingMutationCount: Int = 0,
    val reservedCount: Int = 0,
    val retiredCount: Int = 0,
    val missingCount: Int = 0
)

data class WorkspaceInventoryState(
    val scope: WorkspaceScope,
    val generation: Long,
    val assets: List<AssetEntity> = emptyList(),
    val pendingMutationCount: Int = 0,
    val searchQuery: String = "",
    val selectedCategory: AssetCategory? = null,
    val selectedAvailability: AssetAvailability? = null,
    val showArchived: Boolean = false,
    val currentCustodians: List<InventoryCustodianName> = emptyList()
) {
    fun computeSummary(): WorkspaceSummary {
        val scopedAssets = assets.filter { it.workspaceId == scope.id }
        val active = scopedAssets.filter { !it.isArchived }
        return WorkspaceSummary(
            activeCount = active.size,
            availableCount = active.count { it.availability == AssetAvailability.AVAILABLE.storageKey },
            assignedCount = active.count { it.availability == AssetAvailability.ASSIGNED.storageKey },
            maintenanceCount = active.count { it.availability == AssetAvailability.MAINTENANCE.storageKey },
            archivedCount = scopedAssets.count { it.isArchived },
            pendingMutationCount = pendingMutationCount,
            reservedCount = active.count { it.availability == AssetAvailability.RESERVED.storageKey },
            retiredCount = active.count { it.availability == AssetAvailability.RETIRED.storageKey },
            missingCount = active.count { it.availability == AssetAvailability.MISSING.storageKey }
        )
    }

    /** Dashboard recent records are from the open workspace only and never include archives. */
    fun recentAssets(limit: Int = 4): List<AssetEntity> = assets.asSequence()
        .filter { it.workspaceId == scope.id && !it.isArchived }
        .sortedWith(compareByDescending<AssetEntity> { it.updatedAt }.thenBy { it.id })
        .take(limit.coerceIn(0, 4))
        .toList()

    /** A dashboard tile replaces unrelated search/category/status/archive filters atomically. */
    fun dashboardInventory(availability: AssetAvailability? = null, archived: Boolean = false) =
        copy(searchQuery = "", selectedCategory = null, selectedAvailability = if (archived) null else availability, showArchived = archived)

    fun computeFilteredAssets(): List<AssetEntity> {
        val trimmedQuery = searchQuery.trim()
        val matchingCustodianAssetIds = if (trimmedQuery.isEmpty()) emptySet() else currentCustodians.asSequence()
            .filter { it.workspaceId == scope.id && it.personName.isNotBlank() &&
                it.personName.contains(trimmedQuery, ignoreCase = true) }
            .map { it.assetId }.toSet()
        return assets.filter { asset ->
            val matchesArchive = if (showArchived) asset.isArchived else !asset.isArchived
            val matchesCategory = selectedCategory == null || asset.category == selectedCategory.storageKey
            val matchesAvailability = selectedAvailability == null || asset.availability == selectedAvailability.storageKey
            val matchesQuery = trimmedQuery.isEmpty() ||
                asset.assetTag.contains(trimmedQuery, ignoreCase = true) ||
                asset.manufacturer.contains(trimmedQuery, ignoreCase = true) ||
                asset.model.contains(trimmedQuery, ignoreCase = true) ||
                asset.serialNumber.contains(trimmedQuery, ignoreCase = true) ||
                asset.location.contains(trimmedQuery, ignoreCase = true) ||
                (!asset.isArchived && asset.availability == AssetAvailability.ASSIGNED.storageKey &&
                    asset.id in matchingCustodianAssetIds)
            asset.workspaceId == scope.id && matchesArchive && matchesCategory && matchesAvailability && matchesQuery
        }
    }
}

typealias AccountSyncTransport = suspend (com.example.data.OutboxSession, () -> com.example.data.OutboxSession?) -> SyncOutcome

class AssetViewModel(
    private val repository: AssetRepository,
    private val authGateway: AuthGateway = RealAuthGateway(),
    private val syncTransport: AccountSyncTransport? = null,
    /** Current subscription plan, or null when plans are not enforced (debug builds and tests). */
    private val currentPlan: (() -> com.example.data.Plan)? = null
) : ViewModel() {

    /** Active (not archived) devices in the open workspace. */
    fun activeDeviceCount(): Int = _inventoryState.value.assets.count { !it.isArchived }

    /** The device limit of the current plan, or null when unlimited or not enforced. */
    fun planLimit(): Int? = currentPlan?.invoke()?.deviceLimit

    private fun planAllows(adding: Int = 1): Boolean {
        val plan = currentPlan?.invoke() ?: return true
        return com.example.data.PlanRules.canAdd(plan, activeDeviceCount(), adding)
    }

    enum class TestSync { OFF, RUNNING, CHECKED, PENDING, CONFLICT, LOCAL_ONLY }
    private val sync = MutableStateFlow(TestSync.OFF)
    val testSync = sync.asStateFlow()
    private var syncJob: Job? = null

    @Volatile private var runningSession: com.example.data.OutboxSession? = null

    fun stopTestSync() {
        runningSession = null
        syncJob?.cancel()
        syncJob = null
        sync.value = TestSync.OFF
    }

    fun startTestSync(expected: WorkspaceScope.Account, generation: Long) {
        val syncOnce = syncTransport ?: return
        if (syncJob != null) return
        val session = com.example.data.OutboxSession(expected.uid)
        fun matchesWorkspace() = session.takeIf {
            val state = inventoryState.value
            state.scope == expected && state.generation == generation &&
                (authState.value as? AuthState.SignedIn)?.uid == expected.uid
        }
        if (matchesWorkspace() == null) return
        runningSession = session
        fun active() = matchesWorkspace()?.takeIf { runningSession === session }
        syncJob = viewModelScope.launch {
            while (active() != null) {
                sync.value = TestSync.RUNNING
                val outcome = try {
                    // A stalled request must not suppress all future pulls and pushes.
                    kotlinx.coroutines.withTimeoutOrNull(120_000L) {
                        val attempt = coroutineContext[Job]!!
                        syncOnce(session) { if (attempt.isCancelled) null else active() }
                    } ?: SyncOutcome.RETRY
                } catch (_: kotlinx.coroutines.CancellationException) {
                    // A cancelled Firebase task may leave the parent session active.
                    // Respect lifecycle cancellation, otherwise use the pending retry interval.
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    SyncOutcome.RETRY
                } catch (_: Exception) { SyncOutcome.RETRY }
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (active() == null) break
                val count = inventoryState.value.pendingMutationCount
                val clean = outcome == SyncOutcome.CHECKED && count == 0
                sync.value = when (outcome) {
                    SyncOutcome.CONFLICT -> TestSync.CONFLICT
                    SyncOutcome.LOCAL_ONLY -> TestSync.LOCAL_ONLY
                    SyncOutcome.CHECKED -> if (clean) TestSync.CHECKED else TestSync.PENDING
                    SyncOutcome.RETRY -> TestSync.PENDING
                }
                kotlinx.coroutines.withTimeoutOrNull(if (clean) 300_000L else 60_000L) {
                    inventoryState.first { it.pendingMutationCount != count }
                }
            }
        }
    }

    private val accountSessionGate = AccountSessionGate()
    private val _authState = MutableStateFlow<AuthState>(AuthState.SignedOut)
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    /** Falls back to an email already known for this same UID, then to the UID. Never uses another account's. */
    private fun emailFor(uid: String, reported: String?): String =
        reported?.takeIf { it.isNotBlank() && it != uid }
            ?: (_authState.value as? AuthState.SignedIn)?.takeIf { it.uid == uid }?.email
            ?: uid

    private var activeTicket: Long? = null

    // Firebase can publish a completed login before its suspended caller resumes.
    // Keep superseded attempts visible until the SDK has returned, even across logout.
    private var unfinishedLogins = 0

    private fun rejectSupersededOwner(uid: String?): Boolean {
        if (unfinishedLogins == 0 || activeTicket != null || uid == null ||
            (_authState.value as? AuthState.SignedIn)?.uid == uid) return false
        accountSessionGate.signOut()
        _authState.value = AuthState.SignedOut
        if (_inventoryState.value.scope is WorkspaceScope.Account) setWorkspace(WorkspaceScope.DEFAULT)
        try {
            if (uid == authGateway.getCurrentUserUid()) authGateway.forceClearStaleUser()
        } catch (_: Exception) {
            // Stay signed out until an explicit login succeeds.
        }
        return true
    }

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
            if (activeTicket != null) {
                return@addAuthStateListener
            }
            if (!accountSessionGate.acceptsListener()) {
                if (uid != null && _authState.value is AuthState.SignedOut && uid == authGateway.getCurrentUserUid()) {
                    authGateway.forceClearStaleUser()
                }
                return@addAuthStateListener
            }
            // A delayed callback must never open the previous account's Room workspace.
            if (uid != null) {
                val liveUid = try { authGateway.getCurrentUserUid() } catch (_: Exception) { null }
                if (uid != liveUid) {
                    if (liveUid == null || (_authState.value as? AuthState.SignedIn)?.uid != liveUid) {
                        _authState.value = AuthState.SignedOut
                        if (_inventoryState.value.scope is WorkspaceScope.Account) setWorkspace(WorkspaceScope.DEFAULT)
                    }
                    return@addAuthStateListener
                }
                if (rejectSupersededOwner(uid)) return@addAuthStateListener
                val sameAccount = (_authState.value as? AuthState.SignedIn)?.uid == uid
                // Startup restores only the UID, so the same account may still need its email.
                _authState.value = AuthState.SignedIn(emailFor(uid, email), uid)
                if (!sameAccount) setAuthenticatedWorkspace(uid)
            } else {
                _authState.value = AuthState.SignedOut
                if (_inventoryState.value.scope is WorkspaceScope.Account) {
                    setWorkspace(WorkspaceScope.DEFAULT)
                }
            }
        }
    }

    override fun onCleared() {
        stopTestSync()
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
            startTestSync(scope, nextGen)
        }
    }

    private fun launchInventoryCollector(scope: WorkspaceScope, generation: Long) {
        stopTestSync()
        inventoryCollectorJob?.cancel()
        inventoryCollectorJob = viewModelScope.launch {
            repository.observeInventorySnapshot(scope.id).collect { (assets, pendingCount, currentCustodians) ->
                // Retry against the latest state. A late Room emission cannot reinstate an old session.
                _inventoryState.update { current ->
                    if (current.scope == scope && current.generation == generation) {
                        current.copy(assets = assets, pendingMutationCount = pendingCount, currentCustodians = currentCustodians)
                    } else current
                }
            }
        }
    }

    private fun updateFilters(change: (WorkspaceInventoryState) -> WorkspaceInventoryState) {
        val opened = _inventoryState.value
        _inventoryState.update { current ->
            if (current.scope == opened.scope && current.generation == opened.generation) change(current)
            else current
        }
    }

    fun showDashboardInventory(
        scope: WorkspaceScope,
        generation: Long,
        availability: AssetAvailability? = null,
        archived: Boolean = false
    ): Boolean {
        while (true) {
            val current = _inventoryState.value
            if (current.scope != scope || current.generation != generation) return false
            if (_inventoryState.compareAndSet(current, current.dashboardInventory(availability, archived))) return true
        }
    }

    fun applySavedView(scope: WorkspaceScope, generation: Long, view: SavedAssetView): Boolean {
        if (!view.valid()) return false
        while (true) {
            val current = _inventoryState.value
            if (current.scope != scope || current.generation != generation) return false
            val updated = current.copy(
                searchQuery = view.query, selectedCategory = view.category,
                selectedAvailability = view.availability, showArchived = view.archived
            )
            if (_inventoryState.compareAndSet(current, updated)) return true
        }
    }

    fun setSearchQuery(query: String) {
        updateFilters { it.copy(searchQuery = query) }
    }

    fun setCategoryFilter(category: AssetCategory?) {
        updateFilters { it.copy(selectedCategory = category) }
    }

    fun setAvailabilityFilter(availability: AssetAvailability?) {
        updateFilters { it.copy(selectedAvailability = availability) }
    }

    fun setShowArchived(show: Boolean) {
        updateFilters { it.copy(showArchived = show) }
    }

    private fun stillOpen(opened: WorkspaceInventoryState): Boolean {
        val current = _inventoryState.value
        return current.generation == opened.generation && current.scope == opened.scope
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun observeAsset(assetId: String): Flow<AssetEntity?> {
        val opened = _inventoryState.value
        // Cancel the Room subscription on workspace change. A reused ID must never retarget this screen.
        return inventoryState.map { it.generation }.distinctUntilChanged().flatMapLatest { generation ->
            if (generation == opened.generation && stillOpen(opened)) {
                repository.observeAsset(opened.scope.id, assetId)
            } else kotlinx.coroutines.flow.flowOf(null)
        }.map { asset ->
            asset?.takeIf { stillOpen(opened) && it.workspaceId == opened.scope.id && it.id == assetId }
        }.distinctUntilChanged()
    }

    /** Creates one imported device in the workspace that was open when the import was reviewed. */
    suspend fun createImported(opened: WorkspaceInventoryState, draft: AssetDraft): AssetWriteResult? {
        if (!stillOpen(opened)) return null
        if (!planAllows()) return AssetWriteResult.PlanLimit(planLimit() ?: 0)
        val result = repository.createAsset(opened.scope.id, draft)
        return result.takeIf { stillOpen(opened) }
    }

    fun isStillOpen(opened: WorkspaceInventoryState): Boolean = stillOpen(opened)

    fun workspaceRestorer(inventory: com.example.data.AppDatabase, others: Map<String, androidx.sqlite.db.SupportSQLiteDatabase>) =
        com.example.data.WorkspaceRestorer(inventory, repository, others)

    suspend fun loadAsset(assetId: String): AssetEntity? {
        val opened = _inventoryState.value
        val asset = repository.getAssetById(opened.scope.id, assetId)
        return asset?.takeIf { stillOpen(opened) && it.workspaceId == opened.scope.id && it.id == assetId }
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
                if (!planAllows()) AssetWriteResult.PlanLimit(planLimit() ?: 0)
                else repository.createAsset(latestState.scope.id, draft)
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
            val result = repository.setDeviceArchived(latestState.scope, assetId, expectedVersion, archive)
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
        if (activeTicket != null || !accountSessionGate.acceptsListener()) return
        val uid = try { authGateway.getCurrentUserUid() } catch (_: Exception) { null }
        if (rejectSupersededOwner(uid)) return
        if (!uid.isNullOrBlank()) {
            _authState.value = AuthState.SignedIn(emailFor(uid, null), uid)
            setAuthenticatedWorkspace(uid)
        } else {
            _authState.value = AuthState.SignedOut
            if (_inventoryState.value.scope is WorkspaceScope.Account) setWorkspace(WorkspaceScope.DEFAULT)
        }
    }

    fun signInWithGoogle(context: Context, onResult: (Boolean, String?) -> Unit) {
        val ticket = accountSessionGate.begin()
        if (ticket == null) {
            onResult(false, "Sign-in already in progress")
            return
        }
        stopTestSync()
        unfinishedLogins++
        activeTicket = ticket
        _authState.value = AuthState.SigningIn

        viewModelScope.launch {
            val result = try {
                authGateway.signIn(context)
            } catch (e: Exception) {
                Result.failure(e)
            }

            if (activeTicket != ticket && result.isSuccess) {
                val live = try { authGateway.getCurrentUserUid() } catch (_: Exception) { null }
                if (live == result.getOrNull()?.first) rejectSupersededOwner(live)
            }
            unfinishedLogins--
            if (activeTicket != ticket) {
                if (result.isFailure) {
                    onResult(false, "Sign-in failed")
                }
                return@launch
            }
            activeTicket = null

            val firebaseUid = try { authGateway.getCurrentUserUid() } catch (_: Exception) { null }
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
            val flags = context.applicationInfo.flags
            val debugBuild = context.packageName == "com.trackora.itassets.debug" &&
                (flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
            // Play builds sync once the production rules include the 2.0 policy (published 2026-12-20).
            val releaseBuild = com.example.data.LegacyFirestoreSource.releaseEligible(
                context.packageName, flags, com.example.BuildConfig.LEGACY_CONFIGURED)
            val transport: AccountSyncTransport? = if (authGateway is RealAuthGateway && (debugBuild || releaseBuild)) {
                { session, current -> com.example.data.LegacyFirestoreSource.syncExisting(db, session, current) }
            } else null
            val plan: (() -> com.example.data.Plan)? = if (authGateway is RealAuthGateway && PlayBilling.enforced(context)) {
                val billing = PlayBilling.get(context).also { it.connect() }
                ({ billing.state.value.plan })
            } else null
            return planFactory(AssetRepository(db.assetDao()), authGateway, transport, plan)
        }

        fun provideFactory(repository: AssetRepository, authGateway: AuthGateway = RealAuthGateway(), transport: AccountSyncTransport? = null): ViewModelProvider.Factory =
            planFactory(repository, authGateway, transport, null)

        fun planFactory(repository: AssetRepository, authGateway: AuthGateway, transport: AccountSyncTransport?,
            plan: (() -> com.example.data.Plan)?): ViewModelProvider.Factory {
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return AssetViewModel(repository, authGateway, transport, plan) as T
                }
            }
        }
    }
}
