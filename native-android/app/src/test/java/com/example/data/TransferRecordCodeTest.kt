package com.example.data

import org.junit.Assert.*
import org.junit.Test

class TransferRecordCodeTest {
    private val record = AssetTransferEvent(
        workspaceId = "workspace-a", id = "event-id", assetId = "asset-id",
        assetTag = "0007", serialNumber = "00001234", fromLocationName = "Store",
        toLocationId = "location-id", toLocationName = "Clinic", toLocationCode = "001",
        performedBy = "Operator", notes = "Approved", baseAssetVersion = 1,
        targetAssetVersion = 2, createdAt = 1000
    )

    @Test fun referenceIsDeterministicAndEveryImmutableFieldContributes() {
        val original = record.recordCode()
        assertTrue(original.matches(Regex("T2T-[A-F0-9]{24}")))
        assertEquals(original, record.copy().recordCode())
        val modified = listOf(
            record.copy(workspaceId = "workspace-b"),
            record.copy(id = "other-event"), record.copy(assetId = "other-asset"),
            record.copy(assetTag = "7"), record.copy(serialNumber = "1234"),
            record.copy(fromLocationName = "Room"),
            record.copy(toLocationId = "other-location"), record.copy(toLocationName = "Other clinic"),
            record.copy(toLocationCode = "1"), record.copy(performedBy = "Other operator"),
            record.copy(notes = "Other notes"), record.copy(baseAssetVersion = 2),
            record.copy(targetAssetVersion = 3), record.copy(createdAt = 1001)
        )
        val codes = modified.map { it.recordCode() }
        assertFalse(original in codes)
        assertEquals(modified.size, codes.distinct().size)
    }

    @Test fun fieldBoundariesAreUnambiguous() {
        val first = record.copy(performedBy = "ab", notes = "c")
        val second = record.copy(performedBy = "a", notes = "bc")
        assertNotEquals(first.recordCode(), second.recordCode())
    }
}
