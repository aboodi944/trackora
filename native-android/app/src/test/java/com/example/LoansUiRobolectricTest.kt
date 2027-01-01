package com.example

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.ui.AssetViewModel
import com.example.ui.screens.LocalLicenseToday
import com.example.ui.screens.LocalLoanRepository
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en")
class LoansUiRobolectricTest {
    @get:Rule val ui = createComposeRule()

    private fun click(tag: String) {
        ui.waitUntil(10_000) { ui.onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        // Invoke the action directly: content can sit below the Robolectric viewport.
        ui.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun waitFor(tag: String) = ui.waitUntil(10_000) {
        ui.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun setReturnDateWithQuickChipAndSeeStatus() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = AppDatabase.createInMemory(context)
        val assetRepository = AssetRepository(db.assetDao(), clock = { 100L }) { "asset-id" }
        val loans = LoanRepository(db, clock = { 200L }, today = { "2027-01-10" })
        val store = ViewModelStore()
        val workspace = WorkspaceScope.DEFAULT.id
        try {
            runBlocking {
                db.custodyDao().insertEvent(CustodyEvent(workspaceId = workspace, id = "assign-1", kind = CustodyEvent.ASSIGN,
                    assetId = "asset-1", assetTag = "LAP-7", serialNumber = "SN7", personId = "p1", personName = "Sara",
                    employeeId = "E1", condition = "Good", notes = "", custodianSignature = "0,0;1,1", issuerName = "IT",
                    issuerSignature = "0,0;1,1", createdAt = 10L))
                db.custodyDao().insertActive(ActiveCustody(workspace, "asset-1", "assign-1", "p1", 10L))
            }
            val model = ViewModelProvider(store, AssetViewModel.provideFactory(assetRepository, FakeAuthGateway()))[AssetViewModel::class.java]
            ui.setContent {
                CompositionLocalProvider(
                    LocalLoanRepository provides loans,
                    LocalLicenseToday provides { "2027-01-10" }
                ) { MyApplicationTheme(darkTheme = false) { TrackoraApp(model) } }
            }
            click("nav_settings")
            ui.onNodeWithTag("open_loans").performScrollTo()
            click("open_loans")
            waitFor("loan_out_assign-1")
            ui.onNodeWithTag("loan_status_assign-1", useUnmergedTree = true).assertTextEquals("No return date")

            click("loan_edit_assign-1")
            waitFor("loan_editor")
            click("loan_plus_7")
            ui.onNodeWithTag("loan_due").assertTextContains("2027-01-17")
            click("loan_save")
            ui.waitUntil(10_000) {
                ui.onAllNodes(hasTestTag("loans_notice")).fetchSemanticsNodes().isNotEmpty() ||
                    ui.onAllNodes(hasTestTag("loan_error")).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onAllNodes(hasTestTag("loan_error")).assertCountEquals(0)
            ui.onNodeWithTag("loans_notice").assertTextEquals("Return date saved.")
            // The save notice can precede Room's observable loan-list update.
            // Wait for the exact new state, then retain the original UI and persistence assertions.
            ui.waitUntil(10_000) {
                ui.onAllNodes(hasTestTag("loan_status_assign-1") and
                    hasText("Return by 2027-01-17 · 7 days left", substring = false),
                    useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithTag("loan_status_assign-1", useUnmergedTree = true)
                .assertTextEquals("Return by 2027-01-17 · 7 days left")
            ui.onNodeWithTag("loans_overdue").assertTextEquals("Overdue · 0")
            assertEquals("2027-01-17", runBlocking { loans.loans(WorkspaceScope.DEFAULT).first().single().dueDate })
        } finally {
            store.clear()
            db.close()
        }
    }
}
