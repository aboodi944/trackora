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
class LoanRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var loans: LoanRepository
    private val scope = WorkspaceScope.Account("loans-a")
    private val other = WorkspaceScope.Account("loans-b")
    private var today = "2027-01-10"

    @Before fun open() {
        db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext())
        loans = LoanRepository(db, clock = { 100L }, today = { today })
    }

    @After fun close() = db.close()

    private fun event(id: String, kind: String, asset: String, assignment: String? = null, at: Long = 10L) = CustodyEvent(
        workspaceId = scope.id, id = id, kind = kind, assetId = asset, assetTag = "TAG-$asset", serialNumber = "SN",
        personId = "person-1", personName = "Sara", employeeId = "E1", condition = "Good", notes = "",
        custodianSignature = "0,0;1,1", issuerName = "IT", issuerSignature = "0,0;1,1", createdAt = at,
        assignmentEventId = assignment)

    private suspend fun handOver(asset: String, assignment: String) {
        db.custodyDao().insertEvent(event(assignment, CustodyEvent.ASSIGN, asset))
        db.custodyDao().insertActive(ActiveCustody(scope.id, asset, assignment, "person-1", 10L))
    }

    @Test fun setsDueDateOnActiveAssignmentOnly() = runBlocking {
        assertEquals(LoanResult.NotOnLoan, loans.setDueDate(scope, "assign-1", null, "2027-01-20") { true })
        handOver("asset-1", "assign-1")
        val saved = (loans.setDueDate(scope, "assign-1", null, "٢٠٢٧-٠١-٢٠") { true } as LoanResult.Saved).loan
        assertEquals("2027-01-20", saved.dueDate)
        assertEquals("2027-01-20", saved.originalDueDate)
        assertEquals("TAG-asset-1", saved.assetTag)
        assertEquals("Sara", saved.personName)
        assertEquals(0, saved.extensions)
        assertEquals(listOf(saved), loans.loans(scope).first())
        assertTrue(loans.loans(other).first().isEmpty())
        assertEquals(LoanResult.NotOnLoan, loans.setDueDate(other, "assign-1", null, "2027-01-20") { true })
    }

    @Test fun rejectsPastOrInvalidDates() = runBlocking {
        handOver("asset-1", "assign-1")
        assertEquals(LoanResult.InvalidDate, loans.setDueDate(scope, "assign-1", null, "2027-01-09") { true })
        assertEquals(LoanResult.InvalidDate, loans.setDueDate(scope, "assign-1", null, "2027-02-30") { true })
        assertEquals(LoanResult.InvalidDate, loans.setDueDate(scope, "assign-1", null, "") { true })
        assertTrue(loans.setDueDate(scope, "assign-1", null, "2027-01-10") { true } is LoanResult.Saved)
    }

    @Test fun extendingCountsOnlyLaterDatesAndNeedsExactRevision() = runBlocking {
        handOver("asset-1", "assign-1")
        val first = (loans.setDueDate(scope, "assign-1", null, "2027-01-20") { true } as LoanResult.Saved).loan
        assertEquals(LoanResult.Stale, loans.setDueDate(scope, "assign-1", null, "2027-01-25") { true })
        val later = (loans.setDueDate(scope, "assign-1", first.revision, "2027-01-27") { true } as LoanResult.Saved).loan
        assertEquals(1, later.extensions)
        assertEquals("2027-01-20", later.originalDueDate)
        val earlier = (loans.setDueDate(scope, "assign-1", later.revision, "2027-01-24") { true } as LoanResult.Saved).loan
        assertEquals(1, earlier.extensions)
        assertEquals(LoanResult.NothingChanged, loans.setDueDate(scope, "assign-1", earlier.revision, "2027-01-24") { true })
        assertEquals(LoanResult.Stale, loans.setDueDate(scope, "assign-1", first.revision, "2027-02-01") { true })
    }

    @Test fun clearWhileOutAndHistoryKeptAfterReturn() = runBlocking {
        handOver("asset-1", "assign-1")
        val loan = (loans.setDueDate(scope, "assign-1", null, "2027-01-12") { true } as LoanResult.Saved).loan
        assertEquals(LoanResult.Stale, loans.clearDueDate(scope, "assign-1", loan.revision + 1) { true })
        assertEquals(LoanResult.Removed, loans.clearDueDate(scope, "assign-1", loan.revision) { true })
        val again = (loans.setDueDate(scope, "assign-1", null, "2027-01-12") { true } as LoanResult.Saved).loan
        // Signed return through custody ends the assignment; the loan stays as history.
        db.custodyDao().insertEvent(event("return-1", CustodyEvent.RETURN, "asset-1", "assign-1", at = 500L))
        assertEquals(1, db.custodyDao().finish(scope.id, "asset-1", "assign-1"))
        assertEquals(LoanResult.NotOnLoan, loans.clearDueDate(scope, "assign-1", again.revision) { true })
        assertEquals(LoanResult.NotOnLoan, loans.setDueDate(scope, "assign-1", again.revision, "2027-02-01") { true })
        assertEquals(listOf(again), loans.loans(scope).first())
    }

    @Test fun rulesForStandingLatenessAndDates() {
        val loan = CustodyLoan(scope.id, "a", "asset", "TAG", "Sara", "2027-01-12", "2027-01-12", 0, 1, 0, 0)
        assertEquals(LoanStanding.DUE_SOON, LoanRules.standing(loan, "2027-01-10"))
        assertEquals(LoanStanding.ON_TIME, LoanRules.standing(loan, "2027-01-08"))
        assertEquals(LoanStanding.OVERDUE, LoanRules.standing(loan, "2027-01-13"))
        assertEquals(0L, LoanRules.daysLate(loan, "2027-01-12"))
        assertEquals(3L, LoanRules.daysLate(loan, "2027-01-15"))
        assertEquals("2027-03-01", LoanRules.addDays("2027-02-22", 7))
        assertEquals("2028-01-05", LoanRules.addDays("2027-12-29", 7))
    }

    @Test fun workspaceChangeFailsClosed() = runBlocking {
        handOver("asset-1", "assign-1")
        assertEquals(LoanResult.WorkspaceChanged, loans.setDueDate(scope, "assign-1", null, "2027-01-20") { false })
        assertTrue(loans.loans(scope).first().isEmpty())
    }
}
