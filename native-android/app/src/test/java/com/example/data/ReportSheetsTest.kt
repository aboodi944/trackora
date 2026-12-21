package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ReportSheetsTest {
    private fun license(id: String, name: String, archived: Boolean = false, cost: Long = 12500) = SoftwareLicense(
        workspaceId = "ws", id = id, name = name, vendor = "Acme", category = "other",
        totalSeats = 10, usedSeats = 4, annualCostMilli = cost, renewalDate = "2027-01-31",
        notes = "n", archived = archived, revision = 1, createdAt = 1, updatedAt = 1
    )

    private fun loan(event: String, tag: String, due: String, ext: Int = 0) = CustodyLoan(
        workspaceId = "ws", assignmentEventId = event, assetId = "a-$event", assetTag = tag,
        personName = "Sara", dueDate = due, originalDueDate = due, extensions = ext,
        revision = 1, createdAt = 10, updatedAt = 20
    )

    @Test
    fun licenseHeaderThenRowsSortedByName() {
        val rows = ReportSheets.licenseRows(listOf(license("2", "Zoom"), license("1", "adobe")))
        assertEquals(ReportSheets.LICENSE_HEADERS, rows[0])
        assertEquals("adobe", rows[1][0])
        assertEquals("Zoom", rows[2][0])
        assertEquals(3, rows.size)
    }

    @Test
    fun licenseCostUsesThreeDecimalsAndArchivedIsYesOrNo() {
        val rows = ReportSheets.licenseRows(listOf(license("1", "X", archived = true, cost = 12500)))
        assertEquals("12.500", rows[1][5])
        assertEquals("Yes", rows[1][8])
        assertEquals("0.005", ReportSheets.formatMilli(5))
        assertEquals("-1.250", ReportSheets.formatMilli(-1250))
    }

    @Test
    fun custodySortedByDueDateSoOverdueComesFirst() {
        val rows = ReportSheets.custodyRows(listOf(loan("e2", "T-2", "2027-02-01"), loan("e1", "T-1", "2026-12-30", ext = 2)))
        assertEquals(ReportSheets.CUSTODY_HEADERS, rows[0])
        assertEquals("T-1", rows[1][0])
        assertEquals("2", rows[1][4])
        assertEquals("T-2", rows[2][0])
    }

    @Test
    fun auditRowsNewestFirstWithMissingCount() {
        val rows = ReportSheets.auditRows(listOf(
            AuditHistoryEntry("a1", "Warehouse", startedAt = 1, completedAt = 5, expectedCount = 10, verifiedCount = 7),
            AuditHistoryEntry("a2", null, startedAt = 2, completedAt = 9, expectedCount = 3, verifiedCount = 3)
        ))
        assertEquals(ReportSheets.AUDIT_HEADERS, rows[0])
        assertEquals("", rows[1][0])
        assertEquals("0", rows[1][5])
        assertEquals("Warehouse", rows[2][0])
        assertEquals("3", rows[2][5])
    }
}
