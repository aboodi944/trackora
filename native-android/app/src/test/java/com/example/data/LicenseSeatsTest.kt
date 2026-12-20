package com.example.data

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LicenseSeatsTest {
    private lateinit var db: AppDatabase
    private lateinit var licenses: LicenseRepository
    private lateinit var seats: LicenseSeatRepository
    private val scope = WorkspaceScope.Account("seats-a")
    private var sequence = 0

    @Before fun open() {
        db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext())
        licenses = LicenseRepository(db, clock = { 10L }, id = { "lic-${++sequence}" })
        seats = LicenseSeatRepository(db) { 20L }
    }

    @After fun close() = db.close()

    private fun person(id: String, name: String, archived: Boolean = false, workspace: String = scope.id) =
        PersonRow(workspace, id, name, "", "", "", "", null, null, 0, 0, 1, archived)

    private suspend fun license(total: String, used: String = "0") = (licenses.save(scope, null, null,
        LicenseDraft(name = "Office", vendor = "MS", category = LicenseCategory.PRODUCTIVITY, totalSeats = total,
            usedSeats = used, annualCost = "0", renewalDate = "", notes = "")) { true } as LicenseResult.Saved).license

    @Test fun assignAndRemoveMoveUsedSeats() = runBlocking {
        val l = license("2")
        val a = (seats.assign(scope, l.id, l.revision, person("p1", "Sara")) { true } as SeatResult.Saved).license
        assertEquals(1, a.usedSeats)
        assertEquals(SeatResult.AlreadyAssigned, seats.assign(scope, l.id, a.revision, person("p1", "Sara")) { true })
        assertEquals(SeatResult.Stale, seats.assign(scope, l.id, l.revision, person("p2", "Omar")) { true })
        val b = (seats.assign(scope, l.id, a.revision, person("p2", "Omar")) { true } as SeatResult.Saved).license
        assertEquals(2, b.usedSeats)
        assertEquals(SeatResult.NoSeatsLeft, seats.assign(scope, l.id, b.revision, person("p3", "Huda")) { true })
        assertEquals(listOf("Omar", "Sara"), seats.seats(scope).first().map { it.personName })
        val c = (seats.unassign(scope, l.id, b.revision, "p1") { true } as SeatResult.Saved).license
        assertEquals(1, c.usedSeats)
        assertEquals(SeatResult.NotAssigned, seats.unassign(scope, l.id, c.revision, "p1") { true })
        assertEquals(SeatResult.PersonUnavailable, seats.assign(scope, l.id, c.revision, person("p4", "Old", archived = true)) { true })
        assertEquals(SeatResult.PersonUnavailable, seats.assign(scope, l.id, c.revision, person("p5", "Other", workspace = "x")) { true })
    }

    @Test fun licenseFormCannotDropUsedBelowNamedSeats() = runBlocking {
        val l = license("5")
        val a = (seats.assign(scope, l.id, l.revision, person("p1", "Sara")) { true } as SeatResult.Saved).license
        val b = (seats.assign(scope, l.id, a.revision, person("p2", "Omar")) { true } as SeatResult.Saved).license
        val draft = LicenseDraft(name = "Office", vendor = "MS", category = LicenseCategory.PRODUCTIVITY, totalSeats = "5",
            usedSeats = "1", annualCost = "0", renewalDate = "", notes = "")
        assertEquals(LicenseResult.Invalid(LicenseError.USED_SEATS), licenses.save(scope, l.id, b.revision, draft) { true })
        assertTrue(licenses.save(scope, l.id, b.revision, draft.copy(usedSeats = "3")) { true } is LicenseResult.Saved)
    }

    @Test fun workspaceChangeFailsClosed() = runBlocking {
        val l = license("2")
        assertEquals(SeatResult.WorkspaceChanged, seats.assign(scope, l.id, l.revision, person("p1", "Sara")) { false })
        assertTrue(seats.seats(scope).first().isEmpty())
    }
}
