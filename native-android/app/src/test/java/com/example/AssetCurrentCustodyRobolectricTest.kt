package com.example

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.ui.AssetViewModel
import com.example.ui.screens.AssetDetailScreen
import com.example.ui.screens.LocalFinancialsRepository
import com.example.ui.screens.LocalLicenseToday
import com.example.ui.screens.LocalLoanRepository
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// All records in these tests are synthetic, in an isolated in-memory database.
private val scopeA = WorkspaceScope.DEFAULT
private val scopeB = WorkspaceScope.GUEST
private const val today = "2027-01-10"

private fun asset(scope: WorkspaceScope, id: String, tag: String) =
    AssetEntity(id = id, workspaceId = scope.id, assetTag = tag,
        normalizedTag = AssetValidator.normalizeTag(tag), manufacturer = "Fixture",
        model = "Device", serialNumber = "000042", category = AssetCategory.LAPTOP.storageKey,
        availability = AssetAvailability.MAINTENANCE.storageKey, createdAt = 1L, updatedAt = 1L)

private fun event(scope: WorkspaceScope, id: String, assetId: String, name: String,
                  personId: String = "person", kind: String = CustodyEvent.ASSIGN,
                  assignment: String? = null, employeeId: String = "000007") =
    CustodyEvent(workspaceId = scope.id, id = id, kind = kind, assetId = assetId,
        assetTag = "000010", serialNumber = "000042", personId = personId,
        personName = name, employeeId = employeeId, condition = "Fixture",
        notes = "", custodianSignature = "0,0;1,1", issuerName = "Fixture",
        issuerSignature = "0,0;1,1", createdAt = 1L, assignmentEventId = assignment)

private fun loan(scope: WorkspaceScope, id: String, assetId: String, due: String) =
    CustodyLoan(scope.id, id, assetId, "000010", "Unused historical name", due, due,
        extensions = 0, revision = 1L, createdAt = 1L, updatedAt = 1L)

private suspend fun AppDatabase.assign(scope: WorkspaceScope, assetId: String, eventId: String,
                                        name: String, due: String? = null) {
    withTransaction {
        custodyDao().insertEvent(event(scope, eventId, assetId, name))
        custodyDao().insertActive(ActiveCustody(scope.id, assetId, eventId, "person", 1L))
        if (due != null) loanDao().insert(loan(scope, eventId, assetId, due))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssetCurrentCustodyProjectionTest {
    @Test fun projectionJoinsExactScopeAssetPersonAndAssignmentAndExcludesReturnedHistory() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = AppDatabase.createInMemory(context)
        try {
            runBlocking {
                db.assign(scopeA, "same-asset", "same-event", "Owner A", "2027-01-09")
                db.assign(scopeB, "same-asset", "same-event", "Owner B", "2027-01-10")
                val repo = LoanRepository(db)
                suspend fun row(scope: WorkspaceScope, id: String) =
                    repo.assetCurrentCustody(scope, id).first().single()
                val a = row(scopeA, "same-asset")
                val b = row(scopeB, "same-asset")
                assertEquals(AssetCurrentCustody(scopeA.id, "same-asset", "same-event",
                    "Owner A", "000007", "2027-01-09"), a)
                assertEquals("Owner B", b.personName)
                assertEquals("2027-01-10", b.dueDate)
                assertEquals(scopeB.id, b.workspaceId)
                assertTrue(repo.assetCurrentCustody(scopeA, "absent").first().isEmpty())

                // A stale active pointer must not reveal a returned assignment even if history remains.
                db.custodyDao().insertEvent(event(scopeA, "return-old", "same-asset", "Owner A",
                    kind = CustodyEvent.RETURN, assignment = "same-event"))
                val stale = row(scopeA, "same-asset")
                assertNull(stale.personName)
                assertNull(stale.employeeId)
                assertNull(stale.dueDate)
                assertEquals(1, db.custodyDao().finish(scopeA.id, "same-asset", "same-event"))
                assertTrue(repo.assetCurrentCustody(scopeA, "same-asset").first().isEmpty())
                db.assign(scopeA, "same-asset", "new-event", "New custodian")
                val reassigned = row(scopeA, "same-asset")
                assertEquals("new-event", reassigned.assignmentEventId)
                assertEquals("New custodian", reassigned.personName)
                assertNull(reassigned.dueDate)
                assertEquals("Owner B", row(scopeB, "same-asset").personName)
            }
        } finally { db.close() }
    }

    @Test fun incompleteLockNeverAttachesMismatchedOrForeignDetailsOrLoan() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = AppDatabase.createInMemory(context)
        try {
            runBlocking {
                val dao = db.custodyDao()
                val repo = LoanRepository(db)
                db.assign(scopeB, "foreign", "foreign-event", "Foreign person", "2027-01-09")
                dao.insertActive(ActiveCustody(scopeA.id, "foreign", "foreign-event", "person", 1L))
                dao.insertEvent(event(scopeA, "wrong-person", "p", "Wrong", personId = "other"))
                dao.insertActive(ActiveCustody(scopeA.id, "p", "wrong-person", "person", 1L))
                dao.insertEvent(event(scopeA, "wrong-asset", "other", "Wrong"))
                dao.insertActive(ActiveCustody(scopeA.id, "a", "wrong-asset", "person", 1L))
                dao.insertEvent(event(scopeA, "wrong-kind", "k", "Wrong", kind = CustodyEvent.RETURN))
                dao.insertActive(ActiveCustody(scopeA.id, "k", "wrong-kind", "person", 1L))
                for (id in listOf("foreign", "p", "a", "k")) {
                    val result = repo.assetCurrentCustody(scopeA, id).first().single()
                    assertEquals(scopeA.id, result.workspaceId)
                    assertEquals(id, result.assetId)
                    assertNull(result.personName)
                    assertNull(result.employeeId)
                    assertNull(result.dueDate)
                }
                db.assign(scopeA, "loan-asset", "loan-event", "Verified name")
                db.loanDao().insert(loan(scopeA, "loan-event", "different-asset", "2027-01-09"))
                val result = repo.assetCurrentCustody(scopeA, "loan-asset").first().single()
                assertEquals("Verified name", result.personName)
                assertNull(result.dueDate)
            }
        } finally { db.close() }
    }

    @Test fun returnDaysValidateRealCanonicalDatesAndInclusiveLocalToday() {
        val row = AssetCurrentCustody(scopeA.id, "asset", "event", "Fixture", "000007", null)
        assertNull(row.returnDays(today))
        assertEquals(-1L, row.copy(dueDate = "2027-01-09").returnDays(today))
        assertEquals(0L, row.copy(dueDate = today).returnDays(today))
        assertEquals(1L, row.copy(dueDate = "2027-01-11").returnDays(today))
        for (invalid in listOf("", "2027-02-30", "2027-13-01", "2027-1-10", " 2027-01-10", "٢٠٢٧-٠١-١٠")) {
            assertNull(invalid, row.copy(dueDate = invalid).returnDays(today))
        }
        assertNull(row.copy(dueDate = today).returnDays("2027-02-30"))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-w360dp-h900dp")
class AssetCurrentCustodyRobolectricTest {
    private val ui = createComposeRule()
    private val store = ViewModelStore()
    private lateinit var db: AppDatabase
    private val mounted = mutableStateOf(true)
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @get:Rule
    val rules: TestRule = RuleChain.outerRule(object : ExternalResource() {
        override fun after() {
            try { store.clear() }
            finally { if (this@AssetCurrentCustodyRobolectricTest::db.isInitialized) db.close() }
        }
    }).around(ui)

    private fun seed(name: String): AssetViewModel {
        db = AppDatabase.createInMemory(context)
        runBlocking {
            db.assetDao().insertAsset(asset(scopeA, "shared", "000010"))
            db.assetDao().insertAsset(asset(scopeB, "shared", "000020"))
            db.assign(scopeA, "shared", "assignment", name, "2027-01-09")
            db.assign(scopeB, "shared", "assignment", "Other workspace", "2027-01-11")
        }
        return ViewModelProvider(store, AssetViewModel.provideFactory(
            AssetRepository(db.assetDao()), FakeAuthGateway()))[AssetViewModel::class.java]
    }

    private fun content(model: AssetViewModel, large: Boolean = false) {
        val repository = LoanRepository(db)
        val financials = FinancialsRepository(db)
        ui.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, if (large) 2f else density.fontScale),
                LocalLoanRepository provides repository,
                LocalFinancialsRepository provides financials,
                LocalLicenseToday provides { today }
            ) {
                MyApplicationTheme(darkTheme = large) {
                    if (mounted.value) AssetDetailScreen(model, "shared", {}, {})
                }
            }
        }
    }

    private fun awaitText(tag: String, expected: String) {
        ui.waitUntil(10_000) {
            ui.onAllNodes(hasTestTag(tag) and hasText(expected, substring = false),
                useUnmergedTree = true).fetchSemanticsNodes().size == 1
        }
        ui.onNodeWithTag(tag, useUnmergedTree = true).performScrollTo()
            .assertIsDisplayed().assertTextEquals(expected)
    }

    private fun unmount() {
        ui.waitForIdle()
        ui.runOnIdle { mounted.value = false }
        ui.waitForIdle()
        ui.onNodeWithTag("detail_custody_card").assertDoesNotExist()
    }

    @Test fun currentCustodyChangesWithLoanReturnAndReassignmentWithoutRetargetingOldScreen() {
        val vm = seed("Fixture A")
        content(vm)
        awaitText("detail_custodian_value", "Fixture A")
        awaitText("detail_custodian_employee_value", "000007")
        awaitText("detail_custody_due_value", "2027-01-09")
        awaitText("detail_custody_due_status", context.getString(R.string.loans_overdue_by, 1))
        ui.onNodeWithTag("detail_asset_tag_value").assertTextEquals("000010")
        ui.onNodeWithTag("detail_serial_value").assertTextEquals("000042")

        runBlocking {
            assertEquals(1, db.loanDao().update(scopeA.id, "assignment", 1L, today, 1, 2L))
        }
        awaitText("detail_custody_due_value", today)
        awaitText("detail_custody_due_status", context.getString(R.string.loans_due_today))
        runBlocking {
            db.withTransaction {
                db.custodyDao().insertEvent(event(scopeA, "return", "shared", "Fixture A",
                    kind = CustodyEvent.RETURN, assignment = "assignment"))
                assertEquals(1, db.custodyDao().finish(scopeA.id, "shared", "assignment"))
            }
        }
        awaitText("detail_custody_message", context.getString(R.string.detail_custody_none))
        ui.onNodeWithTag("detail_custodian_value", useUnmergedTree = true).assertDoesNotExist()
        ui.onNodeWithTag("detail_custody_due_value", useUnmergedTree = true).assertDoesNotExist()
        runBlocking { db.assign(scopeA, "shared", "new-assignment", "Fixture A2", "2027-02-30") }
        awaitText("detail_custodian_value", "Fixture A2")
        awaitText("detail_custody_due_status", context.getString(R.string.detail_custody_invalid_due))
        ui.onNodeWithTag("detail_custody_due_value", useUnmergedTree = true).assertDoesNotExist()
        runBlocking {
            assertEquals(1, db.loanDao().delete(scopeA.id, "new-assignment", 1L))
        }
        awaitText("detail_custody_due_status", context.getString(R.string.loans_no_date))

        val openedGeneration = vm.inventoryState.value.generation
        ui.runOnIdle { vm.setWorkspace(scopeB) }
        ui.waitUntil(10_000) {
            vm.inventoryState.value.scope == scopeB &&
                vm.inventoryState.value.generation == openedGeneration + 1 &&
                ui.onAllNodes(hasTestTag("detail_custody_card")).fetchSemanticsNodes().isEmpty()
        }
        ui.onNodeWithText("Fixture A2").assertDoesNotExist()
        ui.onNodeWithText("Other workspace").assertDoesNotExist()
        // Even switching back to A must not revive the original open screen.
        ui.runOnIdle { vm.setWorkspace(scopeA) }
        ui.waitForIdle()
        assertEquals(openedGeneration + 2, vm.inventoryState.value.generation)
        ui.onNodeWithTag("detail_custody_card").assertDoesNotExist()
        ui.onNodeWithText("Fixture A2").assertDoesNotExist()
        ui.runOnIdle { vm.setWorkspace(scopeB) }
        ui.waitForIdle()
        assertEquals(openedGeneration + 3, vm.inventoryState.value.generation)
        unmount()
        ui.runOnIdle { mounted.value = true }
        awaitText("detail_custodian_value", "Other workspace")
        awaitText("detail_custody_due_value", "2027-01-11")
        ui.runOnIdle { vm.setWorkspace(scopeA) }
        ui.waitUntil(10_000) {
            vm.inventoryState.value.scope == scopeA &&
                vm.inventoryState.value.generation == openedGeneration + 4 &&
                ui.onAllNodes(hasTestTag("detail_custody_card")).fetchSemanticsNodes().isEmpty()
        }
        ui.onNodeWithText("Other workspace").assertDoesNotExist()
        unmount()
        ui.runOnIdle { mounted.value = true }
        awaitText("detail_custodian_value", "Fixture A2")
        awaitText("detail_custody_due_status", context.getString(R.string.loans_no_date))
        ui.onNodeWithTag("detail_serial_value").assertTextEquals("000042")
        runBlocking {
            db.withTransaction {
                assertEquals(1, db.custodyDao().finish(scopeA.id, "shared", "new-assignment"))
                db.custodyDao().insertActive(ActiveCustody(scopeA.id, "shared", "missing-event", "person", 1L))
            }
        }
        awaitText("detail_custody_message", context.getString(R.string.detail_custody_incomplete))
        ui.onNodeWithTag("detail_custodian_value", useUnmergedTree = true).assertDoesNotExist()
        ui.onNodeWithTag("detail_custody_due_status", useUnmergedTree = true).assertDoesNotExist()
        unmount()
    }

    @Test @Config(qualifiers = "ar-ldrtl-w360dp-h900dp")
    fun custodyFieldsWrapAtTwoTimesArabicTextAndRetainExactIdentifiers() {
        val name = "اسم الموظف التجريبي الطويل في قسم تقنية المعلومات"
        val vm = seed(name)
        content(vm, large = true)
        val fields = listOf(
            "detail_custodian_label" to context.getString(R.string.detail_custody_person),
            "detail_custodian_value" to name,
            "detail_custodian_employee_label" to context.getString(R.string.people_id),
            "detail_custodian_employee_value" to "000007",
            "detail_custody_due_label" to context.getString(R.string.detail_custody_due),
            "detail_custody_due_value" to "2027-01-09",
            "detail_custody_due_status" to context.getString(R.string.loans_overdue_by, 1)
        )
        for ((tag, text) in fields) {
            awaitText(tag, text)
            val layouts = mutableListOf<TextLayoutResult>()
            ui.onNodeWithTag(tag, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            assertTrue("$tag layouts: " + layouts.map { "size=${it.size}, constraints=${it.layoutInput.constraints}, " +
                "lines=${it.lineCount}, overflow=${it.hasVisualOverflow}" },
                layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
        }
        ui.onNodeWithTag("detail_asset_tag_value").assertTextEquals("000010")
        ui.onNodeWithTag("detail_serial_value").assertTextEquals("000042")
        unmount()
    }
}
