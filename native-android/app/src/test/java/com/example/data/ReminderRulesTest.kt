package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ReminderRulesTest {
    private val today = "2027-01-10"

    @Test fun buildsSortedRemindersFromAllSources() {
        val reservations = listOf(
            AssetReservation("w", "r-open", "a1", "LAP-1", "s", "EMPLOYEE", "Sara", "2027-01-09", "2027-01-12", "BOOKED", 1, 0, 0),
            AssetReservation("w", "r-soon", "a2", "LAP-2", "s", "EMPLOYEE", "Omar", "2027-01-15", "2027-01-16", "BOOKED", 1, 0, 0),
            AssetReservation("w", "r-far", "a3", "LAP-3", "s", "EMPLOYEE", "Huda", "2027-02-15", "2027-02-16", "BOOKED", 1, 0, 0),
            AssetReservation("w", "r-cancel", "a4", "LAP-4", "s", "EMPLOYEE", "Ali", "2027-01-10", "2027-01-11", "CANCELLED", 1, 0, 0)
        )
        val loans = listOf(
            CustodyLoan("w", "assign-late", "a5", "LAP-5", "Noor", "2027-01-08", "2027-01-08", 0, 1, 0, 0),
            CustodyLoan("w", "assign-soon", "a6", "LAP-6", "Faisal", "2027-01-12", "2027-01-12", 0, 1, 0, 0),
            CustodyLoan("w", "assign-back", "a7", "LAP-7", "Mona", "2027-01-01", "2027-01-01", 0, 1, 0, 0)
        )
        val licenses = listOf(
            SoftwareLicense("w", "l-expired", "Office", "MS", "PRODUCTIVITY", 5, 1, 0, "2027-01-05", "", false, 1, 0, 0),
            SoftwareLicense("w", "l-soon", "Adobe", "Adobe", "DESIGN", 5, 1, 0, "2027-02-01", "", false, 1, 0, 0),
            SoftwareLicense("w", "l-archived", "Old", "X", "DESIGN", 5, 1, 0, "2027-01-01", "", true, 1, 0, 0)
        )
        val stock = listOf(
            Consumable("w", "c-out", "Toner", "Store", "toner", "store", 2, 0, 1, 0, 0),
            Consumable("w", "c-low", "Cable", "Store", "cable", "store", 5, 3, 1, 0, 0),
            Consumable("w", "c-ok", "Mouse", "Store", "mouse", "store", 1, 9, 1, 0, 0)
        )
        val result = ReminderRules.build(today, reservations, loans, setOf("assign-late", "assign-soon"), licenses, stock)
        assertEquals(
            listOf("l-expired", "assign-late", "r-open", "c-out", "assign-soon", "r-soon", "l-soon", "c-low"),
            result.map { it.id }
        )
        assertEquals(ReminderLevel.URGENT, result.first { it.id == "assign-late" }.level)
        assertEquals(-2L, result.first { it.id == "assign-late" }.days)
        assertEquals(2L, result.first { it.id == "c-low" }.days)
    }
}
