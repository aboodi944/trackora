package com.example

import com.example.data.AssetEntity
import com.example.data.AssetFinancials
import com.example.data.AssetCategory
import com.example.data.WorkspaceScope
import com.example.ui.WorkspaceInventoryState
import com.example.ui.screens.InventoryWarrantyFilter
import com.example.ui.screens.inventoryWarrantyIds
import org.junit.Assert.assertEquals
import org.junit.Test

class InventoryWarrantyFilterTest {
    private val scope = WorkspaceScope.Account("warranty-fixture")
    private val foreign = WorkspaceScope.Account("warranty-other-fixture")
    private val today = "2026-12-01"

    private fun asset(id: String, workspace: String = scope.id, archived: Boolean = false) = AssetEntity(
        id = id, workspaceId = workspace, assetTag = id, normalizedTag = id,
        manufacturer = "Fixture", model = "Device", category = "LAPTOP",
        availability = "AVAILABLE", isArchived = archived, createdAt = 0L, updatedAt = 0L
    )

    private fun financial(id: String, date: String, workspace: String = scope.id) = AssetFinancials(
        workspaceId = workspace, assetId = id, purchaseDate = "", warrantyExpires = date,
        purchaseCostMilli = 0L, residualValueMilli = 0L, lifespanMonths = 36, revision = 1L, updatedAt = 0L
    )

    @Test
    fun separateDateBoundariesKeepExistingSixtyDayCombinedFilter() {
        val records = listOf(
            financial("past", "2026-11-30"), financial("today", today),
            financial("day30", "2026-12-31"), financial("day31", "2027-01-01"),
            financial("day60", "2027-01-30"), financial("day61", "2027-01-31"),
            financial("blank", ""), financial("bad", "invalid")
        )
        val state = WorkspaceInventoryState(scope, 1L, assets = records.map { asset(it.assetId) })
        val ids = inventoryWarrantyIds(state, records, today)
        assertEquals(setOf("past", "today", "day30", "day31", "day60"), ids.ending)
        assertEquals(setOf("past"), ids.expired)
        assertEquals(setOf("today", "day30"), ids.expiring30)
        assertEquals(ids.ending, ids.forFilter(InventoryWarrantyFilter.ENDING))
        assertEquals(ids.expired, ids.forFilter(InventoryWarrantyFilter.EXPIRED))
        assertEquals(ids.expiring30, ids.forFilter(InventoryWarrantyFilter.EXPIRING_30))
    }

    @Test
    fun onlyEligibleScopedAssetsCountInEachArchiveMode() {
        val state = WorkspaceInventoryState(scope, 1L, assets = listOf(
            asset("active"), asset("archived", archived = true), asset("foreign", foreign.id),
            asset("without-local-financial")
        ))
        val records = listOf(
            financial("active", today), financial("archived", "2026-11-30"),
            financial("orphan", today), financial("foreign", today),
            financial("without-local-financial", today, foreign.id)
        )
        val active = inventoryWarrantyIds(state, records, today)
        assertEquals(setOf("active"), active.ending)
        assertEquals(setOf("active"), active.expiring30)
        assertEquals(emptySet<String>(), active.expired)
        val archived = inventoryWarrantyIds(state.copy(showArchived = true), records, today)
        assertEquals(setOf("archived"), archived.ending)
        assertEquals(setOf("archived"), archived.expired)
        assertEquals(emptySet<String>(), archived.expiring30)
        assertEquals(emptySet<String>(), inventoryWarrantyIds(
            state.copy(scope = foreign, generation = 2L, assets = emptyList()), records, today
        ).ending)
    }

    @Test
    fun countsRemainIndependentOfSearchAndCategory() {
        val state = WorkspaceInventoryState(scope, 1L, assets = listOf(asset("A"), asset("B")))
        val records = listOf(financial("A", today), financial("B", "2026-11-30"))
        val filtered = state.copy(searchQuery = "nonmatching", selectedCategory = AssetCategory.DESKTOP)
        assertEquals(emptyList<AssetEntity>(), filtered.computeFilteredAssets())
        assertEquals(inventoryWarrantyIds(state, records, today), inventoryWarrantyIds(filtered, records, today))
    }
}
