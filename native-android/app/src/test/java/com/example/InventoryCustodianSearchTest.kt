package com.example

import com.example.data.AssetAvailability
import com.example.data.AssetCategory
import com.example.data.AssetEntity
import com.example.data.AssetValidator
import com.example.data.CustodyEvent
import com.example.data.InventoryCustodianName
import com.example.data.WorkspaceScope
import com.example.ui.WorkspaceInventoryState
import org.junit.Assert.assertEquals
import org.junit.Test

// Synthetic fixtures shared only by inventory search regression tests.
internal fun inventoryCustodianAsset(scope: WorkspaceScope, id: String, tag: String = id,
    serial: String = "", category: AssetCategory = AssetCategory.LAPTOP,
    availability: AssetAvailability = AssetAvailability.AVAILABLE, archived: Boolean = false) =
    AssetEntity(id = id, workspaceId = scope.id, assetTag = tag,
        normalizedTag = AssetValidator.normalizeTag(tag), manufacturer = "Fixture", model = "Device",
        serialNumber = serial, category = category.storageKey, availability = availability.storageKey,
        isArchived = archived, createdAt = 1L, updatedAt = 1L)

internal fun inventoryCustodianEvent(scope: WorkspaceScope, id: String, assetId: String, personId: String,
    name: String, kind: String = CustodyEvent.ASSIGN, assignmentEventId: String? = null) =
    CustodyEvent(workspaceId = scope.id, id = id, kind = kind, assetId = assetId, assetTag = "TAG",
        serialNumber = "000099", personId = personId, personName = name, employeeId = "",
        condition = "Fixture", notes = "", custodianSignature = "", issuerName = "Fixture",
        issuerSignature = "", createdAt = 1L, assignmentEventId = assignmentEventId)

class InventoryCustodianSearchTest {
    @Test
    fun matchingNamesRespectScopeAvailabilityCategoryAndArchiveWhileIdentifiersRemainExact() {
        val a = WorkspaceScope.DEFAULT
        val b = WorkspaceScope.GUEST
        val active = inventoryCustodianAsset(a, "shared", "000071", "000099",
            availability = AssetAvailability.ASSIGNED)
        val unrelated = inventoryCustodianAsset(a, "unrelated", "000072", "99",
            category = AssetCategory.DESKTOP)
        val archived = inventoryCustodianAsset(a, "archive", "000073", archived = true,
            availability = AssetAvailability.ASSIGNED)
        val foreign = inventoryCustodianAsset(b, "shared", "000074",
            availability = AssetAvailability.ASSIGNED)
        val state = WorkspaceInventoryState(a, 7L,
            assets = listOf(active, unrelated, archived, foreign),
            currentCustodians = listOf(
                InventoryCustodianName(a.id, active.id, "Alice Fixture"),
                InventoryCustodianName(b.id, active.id, "Foreign Fixture"),
                InventoryCustodianName(b.id, unrelated.id, "Alice Fixture"),
                InventoryCustodianName(a.id, archived.id, "Alice Fixture"),
                InventoryCustodianName(a.id, unrelated.id, "Stale Fixture"),
                InventoryCustodianName(a.id, "orphan", "Alice Fixture"),
                InventoryCustodianName(a.id, "blank", "   ")
            ))
        fun result(value: WorkspaceInventoryState) = value.computeFilteredAssets().map { it.assetTag }
        val query = state.copy(searchQuery = "  aLiCe  ")
        assertEquals(listOf("000071"), result(query))
        assertEquals(emptyList<String>(), result(query.copy(selectedCategory = AssetCategory.DESKTOP)))
        assertEquals(emptyList<String>(), result(query.copy(selectedAvailability = AssetAvailability.AVAILABLE)))
        assertEquals(emptyList<String>(), result(query.copy(showArchived = true)))
        assertEquals(emptyList<String>(), result(state.copy(searchQuery = "Foreign Fixture")))
        assertEquals(emptyList<String>(), result(state.copy(searchQuery = "Stale Fixture")))
        assertEquals(listOf("000073"), result(state.copy(searchQuery = "000073", showArchived = true)))
        assertEquals(listOf("000071"), result(state.copy(searchQuery = "000099")))
        assertEquals(listOf("000071"), result(state.copy(searchQuery = "000071")))
        assertEquals(listOf("000071", "000072"), result(state))
        assertEquals(emptyList<String>(), result(query.copy(currentCustodians = emptyList())))
        assertEquals("000099", state.assets.first().serialNumber)
    }
}
