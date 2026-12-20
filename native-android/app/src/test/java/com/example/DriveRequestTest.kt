package com.example

import com.example.data.WorkspaceScope
import com.example.ui.AssetViewModel
import com.example.ui.WorkspaceInventoryState
import com.example.ui.screens.DriveAction
import com.example.ui.screens.DriveRequest
import org.junit.Assert.*
import org.junit.Test

class DriveRequestTest {
    private val identity = AssetViewModel.AuthState.SignedIn("synthetic@example.invalid", "synthetic-a")
    private val opened = WorkspaceInventoryState(WorkspaceScope.Account("synthetic-a"), 1L)
    private val request = DriveRequest(DriveAction.LIST, opened, identity)

    @Test fun onlyOriginalAuthenticatedWorkspaceGenerationCanContinue() {
        fun current(state: WorkspaceInventoryState, auth: AssetViewModel.AuthState) =
            request.isCurrent(auth) { it.scope == state.scope && it.generation == state.generation }
        assertTrue(current(opened.copy(searchQuery = "changed"), identity))
        assertFalse(current(opened.copy(generation = 2L), identity))
        assertFalse(current(WorkspaceInventoryState(WorkspaceScope.Account("synthetic-b"), 1L), identity))
        assertFalse(current(opened, AssetViewModel.AuthState.SignedOut))
        assertFalse(current(opened, AssetViewModel.AuthState.SignedIn("other@example.invalid", "synthetic-b")))
        assertFalse(current(opened, identity.copy(email = "changed@example.invalid")))
    }

    @Test fun mismatchedAccountAndScopeCannotContinueEvenIfGenerationIsCurrent() {
        val other = DriveRequest(DriveAction.BACKUP, opened, identity.copy(uid = "synthetic-b"))
        assertFalse(other.isCurrent(other.identity) { true })
        val guest = DriveRequest(DriveAction.ENABLE, WorkspaceInventoryState(WorkspaceScope.DEFAULT, 1L), identity)
        assertFalse(guest.isCurrent(identity) { true })
    }
}
