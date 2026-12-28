package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderScopeTest {
    private val today = "2027-01-10"

    private fun asset(workspace: String, id: String, tag: String, archived: Boolean = false) =
        AssetEntity(id = id, workspaceId = workspace, assetTag = tag, normalizedTag = tag,
            manufacturer = "Fixture", model = "Device", serialNumber = "000042",
            category = "LAPTOP", availability = "AVAILABLE", isArchived = archived,
            createdAt = 0L, updatedAt = 0L)

    private fun finance(workspace: String, id: String, expiry: String) =
        AssetFinancials(workspace, id, "", expiry, 0L, 0L, 36, 1L, 0L)

    @Test fun scopedProjectionRetainsAllLocalKindsAndFiltersEveryForeignInput() {
        val reservation = AssetReservation("w", "pickup", "device", "000071", "000042",
            "EMPLOYEE", "Local recipient", "2027-01-10", "2027-01-12", "BOOKED", 1, 0, 0)
        val loan = CustodyLoan("w", "local-event", "device", "000071", "Local custodian",
            "2027-01-08", "2027-01-08", 0, 1, 0, 0)
        val inactiveLoan = loan.copy(assignmentEventId = "foreign-only-event")
        val active = ActiveCustody("w", "device", "local-event", "local-person", 0)
        val foreignActive = active.copy(workspaceId = "W", assignmentEventId = "foreign-only-event")
        val license = SoftwareLicense("w", "license", "Local renewal", "Fixture", "DESIGN",
            5, 1, 0, "2027-01-12", "", false, 1, 0, 0)
        val stock = Consumable("w", "stock", "Local stock", "Store", "local stock", "store", 2, 0, 1, 0, 0)
        val financial = finance("w", "device", "2027-01-20")
        val local = asset("w", "device", "000071")
        val foreign = asset("W", "device", "000099")

        val expected = ReminderRules.build(today, listOf(reservation), listOf(loan, inactiveLoan),
            setOf(active.assignmentEventId), listOf(license), listOf(stock), listOf(financial), listOf(local))
        val actual = ReminderRules.buildForWorkspace(
            "w", today,
            listOf(reservation, reservation.copy(workspaceId = "W", recipient = "Foreign recipient")),
            listOf(loan, inactiveLoan, loan.copy(workspaceId = "W", personName = "Foreign custodian")),
            listOf(active, foreignActive),
            listOf(license, license.copy(workspaceId = "W", name = "Foreign renewal")),
            listOf(stock, stock.copy(workspaceId = "W", name = "Foreign stock")),
            listOf(financial, financial.copy(workspaceId = "W", warrantyExpires = "2027-01-02")),
            listOf(local, foreign)
        )
        assertEquals(ReminderKind.entries.toSet(), actual.map { it.kind }.toSet())
        assertEquals(5, actual.size)
        assertEquals(expected, actual)
        assertEquals("000071 · Fixture Device", actual.single { it.kind == ReminderKind.WARRANTY }.title)
        assertTrue(actual.none { it.id == "foreign-only-event" })
        assertTrue(ReminderRules.buildForWorkspace("missing", today,
            listOf(reservation), listOf(loan), listOf(active), listOf(license), listOf(stock),
            listOf(financial), listOf(local)).isEmpty())
    }

    @Test fun legacyWarrantyJoinRequiresBothWorkspaceAndAssetId() {
        val assets = listOf(
            asset("a", "shared", "000001"), asset("b", "shared", "000002"),
            asset("a", "archived", "000003", archived = true),
            asset("b", "archived", "000004"), asset("b", "orphan", "000005")
        )
        val financials = listOf(
            finance("a", "shared", "2027-01-20"), finance("b", "shared", "2027-01-05"),
            finance("a", "archived", "2027-01-20"), finance("a", "orphan", "2027-01-20")
        )
        val legacy = ReminderRules.build(today, emptyList(), emptyList(), emptySet(), emptyList(), emptyList(),
            financials, assets)
        assertEquals(listOf("000002 · Fixture Device", "000001 · Fixture Device"), legacy.map { it.title })
        assertEquals(listOf(ReminderLevel.URGENT, ReminderLevel.SOON), legacy.map { it.level })
        assertEquals(listOf("000001 · Fixture Device"), ReminderRules.buildForWorkspace("a", today,
            emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), financials, assets).map { it.title })
        // Input order must not decide which workspace's asset supplies the label.
        assertEquals(legacy, ReminderRules.build(today, emptyList(), emptyList(), emptySet(),
            emptyList(), emptyList(), financials.reversed(), assets.reversed()))
    }

    @Test fun scopedWarrantyPreservesExistingInclusiveExpiryWindows() {
        val dates = mapOf("past31" to "2026-12-10", "past30" to "2026-12-11",
            "today" to "2027-01-10", "soon60" to "2027-03-11", "later61" to "2027-03-12")
        val assets = dates.keys.map { asset("a", it, it) }
        val financials = dates.map { (id, date) -> finance("a", id, date) }
        val reminders = ReminderRules.buildForWorkspace("a", today, emptyList(), emptyList(),
            emptyList(), emptyList(), emptyList(), financials, assets)
        assertEquals(listOf("past30", "today", "soon60"), reminders.map { it.id })
        assertEquals(listOf(-30L, 0L, 60L), reminders.map { it.days })
        assertEquals(listOf(ReminderLevel.URGENT, ReminderLevel.SOON, ReminderLevel.SOON),
            reminders.map { it.level })
    }
}
