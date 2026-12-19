package com.example

import com.example.data.SignatureEncoding
import com.example.data.CustodyEvent
import com.example.ui.screens.CustodyDocument
import org.junit.Assert.*
import org.junit.Test

class CustodyDocumentTest {
    @Test fun vectorSignatureValidationRejectsTypedNamesAndUnsafeInput() {
        val signature = "0.1,0.2;0.3,0.4;0.8,0.7"
        assertTrue(SignatureEncoding.valid(signature))
        assertFalse(SignatureEncoding.valid("Fixture Employee"))
        assertFalse(SignatureEncoding.valid("0.1,0.2"))
        assertFalse(SignatureEncoding.valid("0.1,0.2;1.2,0.4"))
        assertFalse(SignatureEncoding.valid("0.1,0.2;0.3,0.4\u0000"))
    }

    @Test fun immutableRecordCodeIsStableAndSensitiveToDocumentContent() {
        val event = CustodyEvent(
            workspaceId = "workspace-a", id = "event-0007", kind = CustodyEvent.ASSIGN,
            assetId = "asset-7", assetTag = "LT-0007", serialNumber = "00007",
            personId = "person-1", personName = "Mina", employeeId = "E-007",
            condition = "Good", notes = "Charger included",
            custodianSignature = "0.1,0.2;0.3,0.4", issuerName = "IT Supervisor",
            issuerSignature = "0.2,0.1;0.6,0.7", createdAt = 1_735_000_000_000
        )
        val code = CustodyDocument.recordCode(event)
        assertTrue(code.matches(Regex("T2C-[0-9A-F]{24}")))
        assertEquals(code, CustodyDocument.recordCode(event.copy()))
        assertNotEquals(code, CustodyDocument.recordCode(event.copy(notes = "Charger missing")))
        assertNotEquals(code, CustodyDocument.recordCode(event.copy(workspaceId = "workspace-b")))
        assertNotEquals(code, CustodyDocument.recordCode(event.copy(assignmentEventId = "handover-1")))
        val batched = event.copy(batchId = "batch-1")
        assertNotEquals(code, CustodyDocument.recordCode(batched))
        assertNotEquals(CustodyDocument.recordCode(batched), CustodyDocument.recordCode(batched.copy(batchId = "batch-2")))
        assertEquals(code, CustodyDocument.recordCode(event.copy(brandingName = "Trackora")))
        assertNotEquals(code, CustodyDocument.recordCode(event.copy(brandingName = "Fixture Business")))
    }
}
