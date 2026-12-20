package com.example.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.ui.WorkspaceInventoryState

/** A single external document-picker request, bound to its original workspace generation.
 * Intentionally not saveable: an unbound result after recreation must not retarget a workspace.
 * Access on the UI thread only.
 */
internal class ScopedDocumentPicker {
    private var opened by mutableStateOf<WorkspaceInventoryState?>(null)
    val isPending: Boolean get() = opened != null

    fun launch(state: WorkspaceInventoryState, openPicker: () -> Unit): Boolean {
        if (isPending) return false
        opened = state
        return try {
            openPicker()
            true
        } catch (_: RuntimeException) {
            opened = null
            false
        }
    }

    fun consume(hasDocument: Boolean, isCurrent: (WorkspaceInventoryState) -> Boolean): WorkspaceInventoryState? {
        val captured = opened
        opened = null
        return captured?.takeIf { hasDocument && isCurrent(it) }
    }
}
