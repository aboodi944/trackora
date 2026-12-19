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
class LicenseRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var repository: LicenseRepository
    private val scope = WorkspaceScope.Account("licenses-a")
    private val other = WorkspaceScope.Account("licenses-b")
    private var sequence = 0

    @Before fun open() {
        db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext())
        repository = LicenseRepository(db, clock = { 100L }, id = { "license-${++sequence}" })
    }

    @After fun close() = db.close()

    private val valid = LicenseDraft(
        name = "  Microsoft 365  ", vendor = "Microsoft", category = LicenseCategory.PRODUCTIVITY,
        totalSeats = "50", usedSeats = "38", annualCost = "1200.5", renewalDate = "2027-03-01"
    )

    @Test fun createsTrimmedScopedLicense() = runBlocking {
        val saved = (repository.save(scope, null, null, valid) { true } as LicenseResult.Saved).license
        assertEquals("Microsoft 365", saved.name)
        assertEquals(50, saved.totalSeats)
        assertEquals(38, saved.usedSeats)
        assertEquals(1_200_500L, saved.annualCostMilli)
        assertEquals("2027-03-01", saved.renewalDate)
        assertEquals(LicenseCategory.PRODUCTIVITY, saved.licenseCategory)
        assertEquals(listOf(saved), repository.licenses(scope).first())
        assertTrue(repository.licenses(other).first().isEmpty())
    }

    @Test fun validationMatchesOriginalSeatRules() = runBlocking {
        fun invalid(error: LicenseError, draft: LicenseDraft) = runBlocking {
            assertEquals(LicenseResult.Invalid(error), repository.save(scope, null, null, draft) { true })
        }
        invalid(LicenseError.NAME_REQUIRED, valid.copy(name = " "))
        invalid(LicenseError.CATEGORY_REQUIRED, valid.copy(category = null))
        invalid(LicenseError.TOTAL_SEATS, valid.copy(totalSeats = "0"))
        invalid(LicenseError.TOTAL_SEATS, valid.copy(totalSeats = "abc"))
        invalid(LicenseError.USED_SEATS, valid.copy(usedSeats = "51"))
        invalid(LicenseError.COST, valid.copy(annualCost = "-5"))
        invalid(LicenseError.RENEWAL_DATE, valid.copy(renewalDate = "2027-02-30"))
        invalid(LicenseError.RENEWAL_DATE, valid.copy(renewalDate = "01/03/2027"))
        invalid(LicenseError.TOO_LONG, valid.copy(name = "x".repeat(121)))
        assertTrue(repository.licenses(scope).first().isEmpty())
        // Used seats default to zero; Arabic-Indic digits are accepted.
        val saved = (repository.save(scope, null, null,
            valid.copy(usedSeats = "", totalSeats = "١٠", renewalDate = "")) { true } as LicenseResult.Saved).license
        assertEquals(0, saved.usedSeats)
        assertEquals(10, saved.totalSeats)
        assertEquals("", saved.renewalDate)
    }

    @Test fun editAndArchiveRequireExactRevision() = runBlocking {
        val created = (repository.save(scope, null, null, valid) { true } as LicenseResult.Saved).license
        val edited = (repository.save(scope, created.id, created.revision,
            valid.copy(usedSeats = "50", category = LicenseCategory.SECURITY)) { true } as LicenseResult.Saved).license
        assertEquals(2L, edited.revision)
        assertEquals(50, edited.usedSeats)
        assertEquals(LicenseResult.Stale, repository.save(scope, created.id, created.revision, valid) { true })
        val archived = (repository.setArchived(scope, created.id, edited.revision, true) { true }
            as LicenseResult.Saved).license
        assertTrue(archived.archived)
        assertEquals(LicenseResult.Stale, repository.save(scope, created.id, archived.revision, valid) { true })
        assertEquals(LicenseResult.NotFound, repository.save(other, created.id, archived.revision, valid) { true })
        val restored = (repository.setArchived(scope, created.id, archived.revision, false) { true }
            as LicenseResult.Saved).license
        assertFalse(restored.archived)
    }

    @Test fun workspaceChangeFailsClosed() = runBlocking {
        assertEquals(LicenseResult.WorkspaceChanged, repository.save(scope, null, null, valid) { false })
        assertTrue(repository.licenses(scope).first().isEmpty())
    }

    @Test fun renewalStatesAndDates() {
        assertEquals("2027-03-01", LicenseRules.normalizeDate("٢٠٢٧-٠٣-٠١"))
        assertEquals("", LicenseRules.normalizeDate("  "))
        assertNull(LicenseRules.normalizeDate("2027-13-01"))
        assertEquals(29L, LicenseRules.daysUntil("2027-03-01", "2027-01-31"))
        val license = SoftwareLicense("s", "l", "n", "", "PRODUCTIVITY", 1, 0, 0, "2027-03-01", "", false, 1, 0, 0)
        assertEquals(RenewalState.DUE_SOON, LicenseRules.renewalState(license, "2027-02-15"))
        assertEquals(RenewalState.OK, LicenseRules.renewalState(license, "2026-12-01"))
        assertEquals(RenewalState.EXPIRED, LicenseRules.renewalState(license, "2027-03-02"))
        assertEquals(RenewalState.NONE, LicenseRules.renewalState(license.copy(renewalDate = ""), "2027-03-02"))
    }
}
