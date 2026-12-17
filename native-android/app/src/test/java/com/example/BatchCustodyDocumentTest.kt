package com.example

import com.example.data.CustodyEvent
import com.example.ui.screens.BatchCustodyDocument
import org.junit.Assert.*
import org.junit.Test

class BatchCustodyDocumentTest {
    private val signature = "0.1,0.2;0.3,0.4"
    private val a = CustodyEvent("scope-a", "event-1", CustodyEvent.ASSIGN,
        "asset-1", "LT-0007", "00007", "person-1", "Fixture employee", "E-01", "Good",
        "Charger", signature, "Fixture issuer", signature, 100, batchId = "batch-a")
    private val b = a.copy(id = "event-2", assetId = "asset-2", assetTag = "LT-0008", serialNumber = "00008")

    private fun batch(rows: List<CustodyEvent>) = BatchCustodyDocument.prepare("scope-a", "batch-a", rows)
    private fun reject(rows: List<CustodyEvent>) {
        try { batch(rows); fail("Unsafe batch was accepted") }
        catch (_: IllegalArgumentException) { }
    }

    @Test fun deterministicCodeAndItemOrderingMatchExactEvents() {
        val one = batch(listOf(a,b))
        val two = batch(listOf(b,a))
        assertEquals(one.code, two.code)
        assertEquals(listOf(a,b), one.events)
        assertTrue(one.code.matches(Regex("T2B-[0-9A-F]{24}")))
        assertNotEquals(one.code, batch(listOf(a,b.copy(serialNumber = "00009"))).code)
    }

    @Test fun rejectsForeignMixedOrDuplicateEventsAndDifferentSignatures() {
        reject(listOf(a))
        reject(listOf(a,a))
        reject(listOf(a,b.copy(assetId = a.assetId)))
        reject(listOf(a,b.copy(workspaceId = "scope-b")))
        reject(listOf(a,b.copy(batchId = "batch-b")))
        reject(listOf(a,b.copy(personId = "different")))
        reject(listOf(a,b.copy(issuerSignature = "0,0;1,1")))
        reject(listOf(a,b.copy(notes = "Different")))
        reject(listOf(a,b.copy(brandingName = "Different company")))
        reject(listOf(a,b.copy(kind = CustodyEvent.RETURN, assignmentEventId = "assign-2")))
    }

    @Test fun returnPreservesEachDistinctOriginalAssignmentAndHistoricalPersonName() {
        val first = a.copy(kind = CustodyEvent.RETURN, assignmentEventId = "assign-1")
        val second = b.copy(kind = CustodyEvent.RETURN, assignmentEventId = "assign-2", personName = "Updated name")
        assertEquals(listOf("assign-1","assign-2"), batch(listOf(first, second)).events.map { it.assignmentEventId })
        reject(listOf(first, second.copy(assignmentEventId = "assign-1")))
        reject(listOf(first, second.copy(assignmentEventId = null)))
    }
}
