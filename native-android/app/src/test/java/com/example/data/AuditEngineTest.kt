package com.example.data

import org.junit.Assert.*
import org.junit.Test

class AuditEngineTest {
    private val scope = WorkspaceScope.Account("audit-fixture")
    private val other = WorkspaceScope.Account("other-fixture")
    private fun asset(id: String, tag: String, serial: String, location: String, workspace: WorkspaceScope = scope, archived: Boolean = false) =
        AssetEntity(id, workspace.id, tag, AssetValidator.normalizeTag(tag), "Fixture", "Test", serial, location,
            AssetCategory.LAPTOP.storageKey, AssetAvailability.AVAILABLE.storageKey, archived,
            version = 1, createdAt = 1, updatedAt = 1)

    private val a = asset("a", "IT-01", "000112", "Lab")
    private val b = asset("b", "IT-02", "000113", "Office")
    private val c = asset("c", "IT-03", "000114", "Lab")
    private val foreign = asset("foreign", "IT-01", "000112", "Lab", other)
    private val archived = asset("archived", "IT-04", "000115", "Lab", archived = true)
    private val assets = listOf(a, b, c, foreign, archived)
    private fun draft(location: String? = "Lab") = AuditEngine.start(scope, location, 100, "fixture-draft")

    @Test fun scanTagAndLeadingZeroSerialDeduplicateByAssetId() {
        val first = AuditEngine.scan(scope, draft(), "it-01", assets)
        assertEquals(AuditScanStatus.VERIFIED, first.status)
        val second = AuditEngine.scan(scope, first.draft, "000112", assets)
        assertEquals(AuditScanStatus.ALREADY_VERIFIED, second.status)
        assertEquals(1, second.draft.observations.size)
        val reviewed = AuditEngine.review(scope, second.draft, assets, 101)!!
        assertEquals(2, reviewed.expected.size)
        assertEquals(1, reviewed.verifiedCount)
        assertEquals(1, reviewed.missingCount)
        assertEquals(listOf("IT-03"), reviewed.expected.filterNot { it.verified }.map { it.tag })
    }

    @Test fun locationMismatchAndRescanNeverChangeInventory() {
        val result = AuditEngine.scan(scope, draft(), "IT-02", assets)
        assertEquals(AuditScanStatus.LOCATION_MISMATCH, result.status)
        assertEquals(listOf("Office"), result.draft.mismatches.map { it.observedLocation })
        assertTrue(result.draft.observations.isEmpty())
        assertEquals("Office", b.location)
        val moved = listOf(a, b.copy(location = "Lab"), c)
        val resolved = AuditEngine.scan(scope, result.draft, "IT-02", moved)
        assertEquals(AuditScanStatus.VERIFIED, resolved.status)
        assertTrue(resolved.draft.mismatches.isEmpty())
    }

    @Test fun ambiguousUnknownInvalidAndForeignScansAreSafe() {
        val start = draft()
        assertEquals(AuditScanStatus.AMBIGUOUS, AuditEngine.scan(scope, start, "000112", assets + c.copy(serialNumber = "000112")).status)
        val unknown = AuditEngine.scan(scope, start, "unknown", assets)
        assertEquals(AuditScanStatus.UNKNOWN, unknown.status)
        assertEquals(unknown.draft, AuditEngine.scan(scope, unknown.draft, "UNKNOWN", assets).draft)
        assertEquals(AuditScanStatus.INVALID, AuditEngine.scan(scope, start, "\nIT-01", assets).status)
        assertEquals(AuditScanStatus.WRONG_SCOPE, AuditEngine.scan(other, start, "IT-01", assets).status)
        assertNull(AuditEngine.review(other, start, assets, 101))
        assertEquals(AuditScanStatus.UNKNOWN, AuditEngine.scan(scope, start, "IT-04", assets).status)
    }

    @Test fun movedRenamedOrArchivedRecordsInvalidateScanBeforeCommit() {
        val verified = AuditEngine.scan(scope, draft(null), "IT-01", assets).draft
        assertEquals(1, AuditEngine.review(scope, verified, assets, 101)!!.verifiedCount)
        assertEquals(0, AuditEngine.review(scope, verified, listOf(a.copy(location = "New room")), 101)!!.verifiedCount)
        assertEquals(0, AuditEngine.review(scope, verified, listOf(a.copy(assetTag = "NEW-TAG")), 101)!!.verifiedCount)
        assertEquals(0, AuditEngine.review(scope, verified, listOf(a.copy(isArchived = true)), 101)!!.expected.size)
        assertNull(AuditEngine.review(scope, verified, assets, 99))
    }

    @Test fun compareReportsByStableIdNotTagAndEnforceSameScopeAndLocation() {
        val prior = AuditEngine.review(scope, AuditEngine.scan(scope, draft(), "IT-01", assets).draft, assets, 101)!!
        val nextAssets = listOf(a.copy(assetTag = "RENAMED"), c, asset("d", "IT-05", "000116", "Lab"))
        val next = AuditEngine.review(scope, AuditEngine.scan(scope, draft(), "IT-03", nextAssets).draft, nextAssets, 102)!!
        val result = AuditEngine.compare(next, prior)!!
        assertEquals(listOf("IT-03"), result.foundAgain)
        assertEquals(listOf("RENAMED"), result.newlyUnverified)
        assertEquals(listOf("IT-05"), result.addedToScope)
        assertNull(AuditEngine.compare(next.copy(workspaceId = other.id), prior))
        assertNull(AuditEngine.compare(next.copy(location = null), prior))
    }
}
