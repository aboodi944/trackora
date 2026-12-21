package com.example.data

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LoanExtensionHistoryTest {
    private lateinit var db: AppDatabase
    private lateinit var loans: LoanRepository
    private val scope = WorkspaceScope.Account("ext-a")

    @Before fun open() {
        db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext())
        loans = LoanRepository(db, clock = { 100L }, today = { "2027-01-10" })
    }

    @After fun close() = db.close()

    private fun event(id: String, kind: String, asset: String, assignment: String? = null, at: Long = 10L) = CustodyEvent(
        workspaceId = scope.id, id = id, kind = kind, assetId = asset, assetTag = "TAG-$asset", serialNumber = "SN",
        personId = "person-1", personName = "Sara", employeeId = "E1", condition = "Good", notes = "",
        custodianSignature = "0,0;1,1", issuerName = "IT", issuerSignature = "0,0;1,1", createdAt = at,
        assignmentEventId = assignment)

    /** Hands a device over and sets the first return-by date; returns the saved loan. */
    private suspend fun loanOn(due: String): CustodyLoan {
        db.custodyDao().insertEvent(event("assign-1", CustodyEvent.ASSIGN, "a1"))
        db.custodyDao().insertActive(ActiveCustody(scope.id, "a1", "assign-1", "person-1", 10L))
        return (loans.setDueDate(scope, "assign-1", null, due) { true } as LoanResult.Saved).loan
    }

    private suspend fun history() = db.loanExtensionDao().observe(scope.id, "assign-1").first()

    @Test
    fun extensionWithReasonIsRecorded() = runBlocking {
        val first = loanOn("2027-01-20")
        loans.setDueDate(scope, "assign-1", first.revision, "2027-01-27", reason = "  Still on the project  ") { true }
        val rows = history()
        assertEquals(1, rows.size)
        assertEquals(1, rows[0].seq)
        assertEquals("2027-01-20", rows[0].fromDate)
        assertEquals("2027-01-27", rows[0].toDate)
        assertEquals("Still on the project", rows[0].reason)
    }

    @Test
    fun secondExtensionGetsNextSequence() = runBlocking {
        val first = loanOn("2027-01-20")
        val second = (loans.setDueDate(scope, "assign-1", first.revision, "2027-01-27", reason = "one") { true } as LoanResult.Saved).loan
        loans.setDueDate(scope, "assign-1", second.revision, "2027-02-03", reason = "two") { true }
        val rows = history()
        assertEquals(listOf(1, 2), rows.map { it.seq })
        assertEquals(listOf("one", "two"), rows.map { it.reason })
    }

    @Test
    fun extensionWithoutReasonIsNotRecorded() = runBlocking {
        val first = loanOn("2027-01-20")
        assertTrue(loans.setDueDate(scope, "assign-1", first.revision, "2027-01-27") { true } is LoanResult.Saved)
        assertTrue(history().isEmpty())
    }

    @Test
    fun movingDateEarlierIsNotRecordedEvenWithReason() = runBlocking {
        val first = loanOn("2027-01-20")
        loans.setDueDate(scope, "assign-1", first.revision, "2027-01-15", reason = "sooner") { true }
        assertTrue(history().isEmpty())
    }
}
