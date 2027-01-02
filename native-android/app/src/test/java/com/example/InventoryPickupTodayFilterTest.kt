package com.example

import com.example.data.AssetAvailability
import com.example.data.AssetCategory
import com.example.data.AssetEntity
import com.example.data.AssetReservation
import com.example.data.ReservationKind
import com.example.data.ReservationState
import com.example.data.WorkspaceScope
import com.example.ui.WorkspaceInventoryState
import com.example.ui.screens.inventoryPickupTodayIds
import org.junit.Assert.assertEquals
import org.junit.Test

class InventoryPickupTodayFilterTest {
    private val scope = WorkspaceScope.Account("pickup-fixture")
    private val foreign = WorkspaceScope.Account("pickup-other-fixture")
    private val today = "2027-01-10"

    private fun asset(id: String, workspace: String = scope.id, archived: Boolean = false,
                      availability: AssetAvailability = AssetAvailability.AVAILABLE) = AssetEntity(
        id = id, workspaceId = workspace, assetTag = id, normalizedTag = id,
        manufacturer = "Fixture", model = "Device", serialNumber = "000042",
        category = AssetCategory.LAPTOP.storageKey, availability = availability.storageKey,
        isArchived = archived, createdAt = 0L, updatedAt = 0L
    )

    private fun booking(id: String, pickup: String = today, due: String = today,
                        workspace: String = scope.id, status: String = ReservationState.BOOKED.key,
                        bookingId: String = "booking-$id") = AssetReservation(
        workspaceId = workspace, id = bookingId, assetId = id, assetTag = id, serialNumber = "000042",
        kind = ReservationKind.EMPLOYEE.key, recipient = "Fixture recipient",
        pickupDate = pickup, dueDate = due, state = status, revision = 1L, createdAt = 0L, updatedAt = 0L
    )

    @Test fun onlyCanonicalScheduledPickupDayAndExactBookedStateCount() {
        val rows = listOf(
            booking("same-day"), booking("later-return", due = "2027-01-12"),
            booking("open-since-yesterday", pickup = "2027-01-09"),
            booking("tomorrow", pickup = "2027-01-11", due = "2027-01-12"),
            booking("cancelled", status = ReservationState.CANCELLED.key),
            booking("issued", status = ReservationState.ISSUED.key),
            booking("unknown", status = "UNRECOGNIZED"),
            booking("lowercase", status = "booked"),
            booking("blank-pickup", pickup = ""),
            booking("bad-pickup", pickup = "2027-1-10"),
            booking("blank-due", due = ""),
            booking("bad-due", due = "2027-02-30"),
            booking("backward-range", due = "2027-01-09")
        )
        val state = WorkspaceInventoryState(scope, 1L, assets = rows.map { asset(it.assetId) })
        assertEquals(setOf("same-day", "later-return"), inventoryPickupTodayIds(state, rows, today))
        assertEquals(setOf("tomorrow"), inventoryPickupTodayIds(state, rows, "2027-01-11"))
        assertEquals(emptySet<String>(), inventoryPickupTodayIds(state, rows, "2027-02-30"))
        assertEquals(emptySet<String>(), inventoryPickupTodayIds(state, rows, ""))
    }

    @Test fun exactWorkspaceAndLiveAssetJoinCountsUniqueIdsWithoutAvailabilityRestriction() {
        val state = WorkspaceInventoryState(scope, 1L, assets = listOf(
            asset("available"), asset("assigned", availability = AssetAvailability.ASSIGNED),
            asset("archived", archived = true), asset("foreign-collision"), asset("foreign-asset", foreign.id)
        ))
        val rows = listOf(
            booking("available"), booking("available", bookingId = "second-booking"),
            booking("assigned"), booking("archived"), booking("foreign-collision", workspace = foreign.id),
            booking("foreign-asset"), booking("orphan")
        )
        assertEquals(setOf("available", "assigned"), inventoryPickupTodayIds(state, rows, today))
        assertEquals(emptySet<String>(), inventoryPickupTodayIds(state.copy(showArchived = true), rows, today))
        assertEquals(emptySet<String>(), inventoryPickupTodayIds(
            state.copy(scope = foreign, generation = 2L), rows, today
        ))
    }

    @Test fun countsIgnoreOrdinaryFiltersAndPreserveExactIdentifiers() {
        val state = WorkspaceInventoryState(scope, 1L, assets = listOf(asset("000007")))
        val rows = listOf(booking("000007").copy(assetTag = "previous-tag", serialNumber = "000000"))
        val filtered = state.copy(searchQuery = "missing", selectedCategory = AssetCategory.DESKTOP)
        assertEquals(emptyList<AssetEntity>(), filtered.computeFilteredAssets())
        assertEquals(setOf("000007"), inventoryPickupTodayIds(filtered, rows, today))
        assertEquals("000007", state.assets.single().assetTag)
        assertEquals("000042", state.assets.single().serialNumber)
    }
}
