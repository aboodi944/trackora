package com.example.ui

import com.example.data.AssetAvailability
import com.example.data.AssetCategory
import com.example.data.AssetEntity
import com.example.data.WorkspaceScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardInventoryTest {
    private val scope = WorkspaceScope.Account("fixture")
    private fun asset(
        id: String,
        status: AssetAvailability,
        time: Long,
        archived: Boolean = false,
        workspaceId: String = scope.id
    ) = AssetEntity(
        id = id, workspaceId = workspaceId, assetTag = id, normalizedTag = id.lowercase(),
        manufacturer = "Fixture", model = "Test", category = AssetCategory.LAPTOP.storageKey,
        availability = status.storageKey, isArchived = archived, createdAt = 1L, updatedAt = time
    )
    private val available = asset("A", AssetAvailability.AVAILABLE, 9)
    private val maintenance = asset("M", AssetAvailability.MAINTENANCE, 10)
    private val reserved = asset("R", AssetAvailability.RESERVED, 5)
    private val missing = asset("X", AssetAvailability.MISSING, 8)
    private val retired = asset("T", AssetAvailability.RETIRED, 6)
    private val assigned = asset("U", AssetAvailability.ASSIGNED, 7)
    private val archived = asset("ARCHIVE", AssetAvailability.AVAILABLE, 11, archived = true)
    private val foreign = asset("FOREIGN", AssetAvailability.AVAILABLE, 12, workspaceId = "other")
    private val state = WorkspaceInventoryState(scope, 2,
        assets = listOf(available, maintenance, reserved, missing, retired, assigned, archived, foreign),
        searchQuery = "old search", selectedCategory = AssetCategory.SERVER,
        selectedAvailability = AssetAvailability.ASSIGNED, showArchived = true)

    @Test fun countsExcludeArchivesAndOtherWorkspaces() {
        val summary = state.computeSummary()
        assertEquals(6, summary.activeCount)
        assertEquals(1, summary.availableCount)
        assertEquals(1, summary.assignedCount)
        assertEquals(1, summary.maintenanceCount)
        assertEquals(1, summary.reservedCount)
        assertEquals(1, summary.missingCount)
        assertEquals(1, summary.retiredCount)
        assertEquals(1, summary.archivedCount)
    }

    @Test fun recentAssetsAreBoundedSortedAndScoped() {
        assertEquals(listOf("M", "A", "X", "U"), state.recentAssets().map { it.id })
        assertEquals(4, state.recentAssets(100).size)
        assertTrue(state.recentAssets(-1).isEmpty())
    }

    @Test fun eachMetricReplacesExistingFiltersAndMatchesItsCount() {
        AssetAvailability.entries.forEach { availability ->
            val filtered = state.dashboardInventory(availability)
            assertEquals("", filtered.searchQuery)
            assertNull(filtered.selectedCategory)
            assertFalse(filtered.showArchived)
            assertEquals(availability, filtered.selectedAvailability)
            assertEquals(1, filtered.computeFilteredAssets().size)
            assertEquals(availability.storageKey, filtered.computeFilteredAssets().single().availability)
            assertEquals(scope, filtered.scope)
            assertEquals(2L, filtered.generation)
        }
        assertEquals(6, state.dashboardInventory().computeFilteredAssets().size)
        val archiveFilter = state.dashboardInventory(AssetAvailability.MISSING, archived = true)
        assertTrue(archiveFilter.showArchived)
        assertNull(archiveFilter.selectedAvailability)
        assertEquals(listOf("ARCHIVE"), archiveFilter.computeFilteredAssets().map { it.id })
        assertEquals("old search", state.searchQuery)
    }
}
