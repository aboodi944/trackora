package com.example

import com.example.data.WorkspaceScope
import com.example.ui.WorkspaceInventoryState
import com.example.ui.screens.ScopedDocumentPicker
import org.junit.Assert.*
import org.junit.Test

class ScopedDocumentPickerTest {
    private val a = WorkspaceInventoryState(WorkspaceScope.Account("synthetic-a"), 1L)
    private val b = WorkspaceInventoryState(WorkspaceScope.Account("synthetic-b"), 2L)
    private fun sameSession(opened: WorkspaceInventoryState, now: WorkspaceInventoryState) =
        opened.scope == now.scope && opened.generation == now.generation

    @Test fun successfulResultUsesOriginalStateExactlyOnce() {
        val picker = ScopedDocumentPicker()
        var launches = 0
        assertTrue(picker.launch(a) { launches++ })
        assertTrue(picker.isPending)
        assertFalse(picker.launch(b) { launches++ })
        assertEquals(1, launches)
        // The same workspace may acquire new inventory while the file chooser is open.
        val current = a.copy(searchQuery = "updated")
        assertSame(a, picker.consume(true) { sameSession(it, current) })
        assertFalse(picker.isPending)
        assertNull(picker.consume(true) { true })
    }

    @Test fun changedWorkspaceOrReopenedGenerationIsRejected() {
        val picker = ScopedDocumentPicker()
        assertTrue(picker.launch(a) {})
        assertNull(picker.consume(true) { sameSession(it, b) })
        assertFalse(picker.isPending)
        assertTrue(picker.launch(a) {})
        val reopened = a.copy(generation = 3L)
        assertNull(picker.consume(true) { sameSession(it, reopened) })
        assertFalse(picker.isPending)
    }

    @Test fun canceledOrUnboundCallbackCannotStartWork() {
        val picker = ScopedDocumentPicker()
        assertTrue(picker.launch(a) {})
        assertNull(picker.consume(false) { error("Canceled result must not be used") })
        assertNull(picker.consume(true) { error("Duplicate result must not be used") })
        assertFalse(picker.isPending)
        // Non-saveable capture: a fresh instance after Activity recreation has no pending request.
        assertNull(ScopedDocumentPicker().consume(true) { error("Unbound result must not be used") })
    }

    @Test fun pickerLaunchFailureClearsCaptureAndAllowsNewRequest() {
        val picker = ScopedDocumentPicker()
        assertFalse(picker.launch(a) { throw IllegalStateException("synthetic launch failure") })
        assertFalse(picker.isPending)
        assertNull(picker.consume(true) { true })
        assertTrue(picker.launch(b) {})
        assertSame(b, picker.consume(true) { sameSession(it, b) })
    }
}
