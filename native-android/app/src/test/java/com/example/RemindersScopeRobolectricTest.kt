package com.example

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.ui.AssetViewModel
import com.example.ui.screens.LocalLicenseToday
import com.example.ui.screens.LocalReminderDatabase
import com.example.ui.screens.RemindersScreen
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-w360dp-h900dp")
class RemindersScopeRobolectricTest {
    private val ui = createComposeRule()
    private val store = ViewModelStore()
    private lateinit var db: AppDatabase
    private lateinit var model: AssetViewModel
    private val a = WorkspaceScope.DEFAULT
    private val b = WorkspaceScope.GUEST
    private val today = "2027-01-10"

    // Dispose the host and collectors before closing the synthetic Room database.
    @get:Rule
    val rules: TestRule = RuleChain.outerRule(object : ExternalResource() {
        override fun after() {
            try { store.clear() }
            finally { if (this@RemindersScopeRobolectricTest::db.isInitialized) db.close() }
        }
    }).around(ui)

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.createInMemory(context)
    }

    private fun seed() = runBlocking {
        fun asset(scope: WorkspaceScope, id: String, tag: String, archived: Boolean = false) =
            AssetEntity(id = id, workspaceId = scope.id, assetTag = tag, normalizedTag = tag,
                manufacturer = "Fixture", model = "Device", serialNumber = "000042",
                category = "LAPTOP", availability = "AVAILABLE", isArchived = archived,
                createdAt = 0L, updatedAt = 0L)
        fun finance(scope: WorkspaceScope, id: String) =
            AssetFinancials(scope.id, id, "", "2027-01-20", 0L, 0L, 36, 1L, 0L)

        db.assetDao().insertAsset(asset(a, "shared", "000071"))
        db.assetDao().insertAsset(asset(b, "shared", "000072"))
        db.assetDao().insertAsset(asset(a, "archived", "000073", archived = true))
        db.financialsDao().insert(finance(a, "shared"))
        db.financialsDao().insert(finance(b, "shared"))
        db.financialsDao().insert(finance(a, "archived"))
        db.financialsDao().insert(finance(a, "orphan"))
        db.consumableDao().insert(Consumable(a.id, "default-stock", "Default toner", "Store",
            "default toner", "store", 2, 0, 1, 0, 0))

        // Same assignment ID across workspaces, but only B has active custody.
        val loan = CustodyLoan(a.id, "shared-event", "shared", "000071", "Default custodian",
            "2027-01-08", "2027-01-08", 0, 1, 0, 0)
        db.loanDao().insert(loan)
        db.loanDao().insert(loan.copy(workspaceId = b.id, assetTag = "000072", personName = "Guest custodian"))
        db.custodyDao().insertActive(ActiveCustody(b.id, "shared", "shared-event", "guest-person", 1))
    }

    @Test fun reminderCardsAndFilterResetOnWorkspaceAndGenerationSwitches() {
        seed()
        model = ViewModelProvider(store, AssetViewModel.provideFactory(
            AssetRepository(db.assetDao()), FakeAuthGateway()))[AssetViewModel::class.java]
        var opened: Reminder? = null
        val initial = model.inventoryState.value
        ui.setContent {
            CompositionLocalProvider(LocalReminderDatabase provides db,
                LocalLicenseToday provides { today }) {
                MyApplicationTheme {
                    RemindersScreen(model, onBack = {}, onOpen = { opened = it })
                }
            }
        }
        val warrantyTag = "reminder_warranty_shared"
        val stockTag = "reminder_stock_default-stock"
        val loanTag = "reminder_loan_shared-event"
        val all = ui.onNodeWithTag("reminders_filter_all")
        val warrantyFilter = ui.onNodeWithTag("reminders_filter_warranty")

        fun waitForScope(scope: WorkspaceScope, generation: Long, title: String, urgentTag: String) {
            try {
                ui.waitUntil(10_000) {
                    val state = model.inventoryState.value
                    state.scope == scope && state.generation == generation &&
                        state.assets.any { it.id == "shared" && it.workspaceId == scope.id } &&
                        ui.onAllNodes(
                            hasTestTag("reminders_summary") and
                                hasText("Needs action · 1 · Coming up · 1", substring = false)
                        ).fetchSemanticsNodes().isNotEmpty()
                }
                // The prior filter interaction can leave the LazyColumn positioned on its chip row.
                // Scroll the real container before asserting a newly scoped card.
                ui.onNodeWithTag("reminders_screen")
                    .performScrollToNode(hasTestTag(warrantyTag))
                ui.waitUntil(10_000) {
                    ui.onAllNodes(hasTestTag(warrantyTag) and hasText(title, substring = false))
                        .fetchSemanticsNodes().isNotEmpty() &&
                        ui.onAllNodes(hasTestTag(urgentTag)).fetchSemanticsNodes().isNotEmpty()
                }
            } catch (failure: ComposeTimeoutException) {
                val state = model.inventoryState.value
                val tree = runCatching { ui.onRoot(useUnmergedTree = true).printToString() }
                    .getOrElse { "Unable to read semantics: ${it.message}" }
                throw AssertionError(
                    "Reminders expected scope=${scope.id}, generation=$generation, title=$title, urgent=$urgentTag; " +
                        "actual scope=${state.scope.id}, generation=${state.generation}, " +
                        "assets=${state.assets.map { "${it.workspaceId}/${it.id}:${it.assetTag}" }}, " +
                        "dbCount=${runBlocking { db.assetDao().workspaceAssetCount(scope.id) }}, " +
                        "dbRow=${runBlocking { db.assetDao().deviceRow(scope.id, "shared")?.raw?.workspaceId }}\n$tree",
                    failure
                )
            }
            all.assertIsSelected()
            ui.onNodeWithTag("reminders_summary").assertTextEquals("Needs action · 1 · Coming up · 1")
            ui.onNodeWithTag(warrantyTag).assertIsDisplayed().assertTextContains(title)
            ui.onNodeWithTag(urgentTag).assertIsDisplayed()
            ui.onNodeWithTag("reminder_warranty_archived").assertDoesNotExist()
            ui.onNodeWithTag("reminder_warranty_orphan").assertDoesNotExist()
        }

        fun selectWarranty() {
            warrantyFilter.performScrollTo().performClick().assertIsSelected()
            ui.onNodeWithTag(warrantyTag).assertIsDisplayed()
        }

        waitForScope(a, initial.generation, "000071 · Fixture Device", stockTag)
        ui.onNodeWithTag(loanTag).assertDoesNotExist()
        selectWarranty()
        ui.onNodeWithTag(stockTag).assertDoesNotExist()

        ui.runOnIdle {
            model.setWorkspace(b)
            assertEquals(b, model.inventoryState.value.scope)
            assertEquals(initial.generation + 1L, model.inventoryState.value.generation)
        }
        waitForScope(b, initial.generation + 1L, "000072 · Fixture Device", loanTag)
        ui.onNodeWithTag(stockTag).assertDoesNotExist()
        ui.onNodeWithTag(loanTag).assertTextContains("000072 · Guest custodian")
        ui.onNodeWithTag(warrantyTag).performClick()
        ui.runOnIdle { assertEquals("000072 · Fixture Device", opened?.title) }
        selectWarranty()

        ui.runOnIdle {
            model.setWorkspace(a)
            assertEquals(a, model.inventoryState.value.scope)
            assertEquals(initial.generation + 2L, model.inventoryState.value.generation)
        }
        waitForScope(a, initial.generation + 2L, "000071 · Fixture Device", stockTag)
        ui.onNodeWithTag(loanTag).assertDoesNotExist()
        selectWarranty()

        // Two synchronous switches can be conflated into a same-scope emission.
        // The generation still changes and must clear the old selection.
        val generation = model.inventoryState.value.generation
        ui.runOnIdle {
            model.setWorkspace(b)
            model.setWorkspace(a)
            assertEquals(generation + 2L, model.inventoryState.value.generation)
        }
        waitForScope(a, initial.generation + 4L, "000071 · Fixture Device", stockTag)
        ui.onNodeWithTag(loanTag).assertDoesNotExist()
        ui.onNodeWithTag(warrantyTag).performClick()
        ui.runOnIdle {
            assertEquals(initial.generation + 4L, model.inventoryState.value.generation)
            assertEquals("shared", opened?.id)
            assertEquals("000071 · Fixture Device", opened?.title)
            assertEquals("000042", model.inventoryState.value.assets.single { it.id == "shared" }.serialNumber)
        }
    }
}
