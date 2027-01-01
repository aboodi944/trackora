package com.example

import com.example.data.ActiveCustody
import com.example.data.AssetAvailability
import com.example.data.AssetCategory
import com.example.data.AssetEntity
import com.example.data.CustodyLoan
import com.example.data.WorkspaceScope
import com.example.ui.WorkspaceInventoryState
import com.example.ui.screens.inventoryOverdueIds
import org.junit.Assert.assertEquals
import org.junit.Test

class InventoryOverdueFilterTest {
    private val scope = WorkspaceScope.Account("overdue-fixture")
    private val foreign = WorkspaceScope.Account("overdue-other-fixture")
    private val today = "2027-01-10"

    private fun asset(id: String, workspace: String = scope.id, archived: Boolean = false,
                      availability: AssetAvailability = AssetAvailability.ASSIGNED) = AssetEntity(
        id = id, workspaceId = workspace, assetTag = id, normalizedTag = id,
        manufacturer = "Fixture", model = "Device", serialNumber = "000042",
        category = AssetCategory.LAPTOP.storageKey, availability = availability.storageKey,
        isArchived = archived, createdAt = 0L, updatedAt = 0L
    )

    private fun loan(id: String, date: String, workspace: String = scope.id, assignment: String = "assign-$id") =
        CustodyLoan(workspace, assignment, id, id, "Fixture custodian", date, date, 0, 1L, 0L, 0L)

    private fun active(id: String, workspace: String = scope.id, assignment: String = "assign-$id") =
        ActiveCustody(workspace, id, assignment, "fixture-person", 0L)

    @Test fun dueDateIsInclusiveAndInvalidCalendarDatesAreExcluded() {
        val loans = listOf(
            loan("past", "2027-01-09"), loan("today", today), loan("future", "2027-01-11"),
            loan("blank", ""), loan("malformed", "invalid"), loan("impossible", "2026-11-31")
        )
        val state = WorkspaceInventoryState(scope, 1L, assets = loans.map { asset(it.assetId) })
        val assignments = loans.map { active(it.assetId) }
        assertEquals(setOf("past"), inventoryOverdueIds(state, loans, assignments, today))
        assertEquals(setOf("past", "today"), inventoryOverdueIds(state, loans, assignments, "2027-01-11"))
        assertEquals(emptySet<String>(), inventoryOverdueIds(state, loans, assignments, "invalid"))
    }

    @Test fun onlyMatchingLiveAssignedAssetsInCurrentWorkspaceCount() {
        val state = WorkspaceInventoryState(scope, 1L, assets = listOf(
            asset("live"), asset("returned"), asset("reloan"), asset("wrong-asset"),
            asset("archived", archived = true), asset("available", availability = AssetAvailability.AVAILABLE),
            asset("foreign"), asset("other-scope", foreign.id)
        ))
        val past = "2027-01-09"
        val loans = listOf(
            loan("live", past), loan("returned", past), loan("reloan", past, assignment = "old"),
            loan("reloan", today, assignment = "new"), loan("wrong-asset", past, assignment = "wrong"),
            loan("archived", past), loan("available", past), loan("foreign", past, foreign.id),
            loan("other-scope", past), loan("orphan", past)
        )
        val assignments = listOf(
            active("live"), active("reloan", assignment = "new"), active("live", assignment = "wrong"),
            active("archived"), active("available"), active("foreign", foreign.id),
            active("other-scope"), active("orphan")
        )
        assertEquals(setOf("live"), inventoryOverdueIds(state, loans, assignments, today))
        assertEquals(emptySet<String>(), inventoryOverdueIds(state.copy(showArchived = true), loans, assignments, today))
        assertEquals(emptySet<String>(), inventoryOverdueIds(
            state.copy(scope = foreign, generation = 2L), loans, assignments, today
        ))
    }

    @Test fun countIsIndependentOfSearchAndCategoryWithoutChangingStoredIdentifiers() {
        val state = WorkspaceInventoryState(scope, 1L, assets = listOf(asset("000007")))
        val loans = listOf(loan("000007", "2027-01-09"))
        val assignments = listOf(active("000007"))
        val filtered = state.copy(searchQuery = "missing", selectedCategory = AssetCategory.DESKTOP)
        assertEquals(emptyList<AssetEntity>(), filtered.computeFilteredAssets())
        assertEquals(setOf("000007"), inventoryOverdueIds(filtered, loans, assignments, today))
        assertEquals("000042", state.assets.single().serialNumber)
    }
}
