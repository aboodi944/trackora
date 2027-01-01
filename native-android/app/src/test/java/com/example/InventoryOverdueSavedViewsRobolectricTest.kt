package com.example

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.ui.AssetViewModel
import com.example.ui.screens.LocalAssetScanner
import com.example.ui.screens.LocalFinancialsRepository
import com.example.ui.screens.LocalLicenseToday
import com.example.ui.screens.LocalLoanRepository
import com.example.ui.screens.LocalSavedViewsIoDispatcher
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.Dispatchers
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
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en")
class InventoryOverdueSavedViewsRobolectricTest {
    private val ui = createComposeRule()
    private val viewModels = ViewModelStore()
    private lateinit var db: AppDatabase

    // Same real navigation and dialog configuration as the saved-view scanner test,
    // with an independently seeded account and Room disposed after the Compose host.
    @get:Rule
    val rules: TestRule = RuleChain.outerRule(object : ExternalResource() {
        override fun after() {
            try {
                viewModels.clear()
            } finally {
                if (this@InventoryOverdueSavedViewsRobolectricTest::db.isInitialized) db.close()
            }
        }
    }).around(ui)

    @Test
    fun overdueReturnsSavedViewsApplyAndCloseClearTransientFilter() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.createInMemory(context)
        val account = "overdue-saved-views-fixture"
        val scope = WorkspaceScope.Account(account)
        val fixtureView = SavedAssetView("Overdue-" + UUID.randomUUID().toString().take(8),
            "L-TODAY", AssetCategory.LAPTOP, AssetAvailability.ASSIGNED, false)
        val savedViews = SavedAssetViewStore(context)
        var saved = false
        try {
            runBlocking {
                suspend fun seed(id: String, tag: String, due: String) {
                    db.assetDao().insertAsset(AssetEntity(id = id, workspaceId = scope.id,
                        assetTag = tag, normalizedTag = AssetValidator.normalizeTag(tag),
                        manufacturer = "Fixture", model = "Device", serialNumber = "000042",
                        category = AssetCategory.LAPTOP.storageKey,
                        availability = AssetAvailability.ASSIGNED.storageKey, createdAt = 0L, updatedAt = 0L))
                    db.custodyDao().insertEvent(CustodyEvent(workspaceId = scope.id, id = "assign-$id",
                        kind = CustodyEvent.ASSIGN, assetId = id, assetTag = tag, serialNumber = "000042",
                        personId = "fixture-person", personName = "Fixture custodian", employeeId = "",
                        condition = "Good", notes = "", custodianSignature = "0,0;1,1", issuerName = "IT",
                        issuerSignature = "0,0;1,1", createdAt = 0L))
                    db.custodyDao().insertActive(ActiveCustody(scope.id, id, "assign-$id", "fixture-person", 0L))
                    db.loanDao().insert(CustodyLoan(scope.id, "assign-$id", id, tag,
                        "Fixture custodian", due, due, 0, 1L, 0L, 0L))
                }
                db.withTransaction {
                    seed("overdue", "L-OVERDUE", "2027-01-09")
                    seed("today", "L-TODAY", "2027-01-10")
                }
            }
            val model = ViewModelProvider(viewModels, AssetViewModel.provideFactory(
                AssetRepository(db.assetDao()), FakeAuthGateway(account)))[AssetViewModel::class.java]
            val loans = LoanRepository(db)
            val financials = FinancialsRepository(db)
            ui.setContent {
                CompositionLocalProvider(
                    LocalAssetScanner provides { null },
                    LocalLoanRepository provides loans,
                    LocalFinancialsRepository provides financials,
                    LocalSavedViewsIoDispatcher provides Dispatchers.Unconfined,
                    LocalLicenseToday provides { "2027-01-10" }
                ) { MyApplicationTheme(darkTheme = false) { TrackoraApp(model) } }
            }
            ui.waitUntil(10_000) {
                val state = model.inventoryState.value
                state.scope == scope && state.assets.map { it.assetTag }.toSet() ==
                    setOf("L-OVERDUE", "L-TODAY")
            }
            fun click(tag: String) {
                ui.waitUntil(10_000) {
                    ui.onAllNodes(hasTestTag(tag) and hasClickAction()).fetchSemanticsNodes().size == 1
                }
                ui.onNodeWithTag(tag).assertIsDisplayed().assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
                ui.waitForIdle()
            }
            click("nav_assets")
            val chipTag = "filter_overdue_returns_chip"
            val count = context.getString(R.string.filter_overdue_returns_count, 1)
            ui.waitUntil(10_000) {
                ui.onAllNodes(hasTestTag(chipTag) and hasText(count, substring = false))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            val chip = ui.onNodeWithTag(chipTag)
            fun selectOverdue() {
                chip.performScrollTo().assertIsDisplayed().assertIsEnabled()
                    .assertTextContains(count).performSemanticsAction(SemanticsActions.OnClick)
                chip.assertIsSelected()
            }
            fun visibleAsset(tag: String) {
                ui.onNodeWithTag("asset_list").performScrollToNode(hasTestTag("asset_item_$tag"))
                ui.onNodeWithTag("asset_item_$tag").assertIsDisplayed()
            }
            fun openSavedViews(stage: String) {
                try {
                    ui.onNodeWithTag("saved_views_button").performScrollTo()
                    click("saved_views_button")
                    ui.onNodeWithTag("saved_views_dialog").assertIsDisplayed()
                } catch (failure: RuntimeException) {
                    throw AssertionError("Saved-view modal failed at $stage", failure)
                } catch (failure: AssertionError) {
                    throw AssertionError("Saved-view modal assertion failed at $stage", failure)
                }
            }
            fun closeSavedViews() {
                ui.onNodeWithText(context.getString(R.string.saved_views_close))
                    .assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
            }
            fun clearOrdinaryFilters() {
                ui.runOnIdle {
                    model.setSearchQuery("")
                    model.setCategoryFilter(null)
                    model.setAvailabilityFilter(null)
                }
            }
            // Diagnostic control: create the actual view using the existing, unselected
            // inventory dialog before testing either selected-filter transition.
            ui.runOnIdle {
                model.setSearchQuery(fixtureView.query)
                model.setCategoryFilter(fixtureView.category)
                model.setAvailabilityFilter(fixtureView.availability)
            }
            openSavedViews("create without attention filter")
            ui.waitUntil(10_000) {
                ui.onAllNodes(hasTestTag("saved_view_name") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithTag("saved_view_name").performTextInput(fixtureView.name)
            ui.onNodeWithTag("saved_view_save").performScrollTo().performClick()
            ui.waitUntil(10_000) {
                ui.onAllNodes(hasTestTag("saved_view_apply_${fixtureView.name}") and isEnabled())
                    .fetchSemanticsNodes().isNotEmpty()
            }
            saved = true
            assertEquals(fixtureView, savedViews.load(scope).single { it.name == fixtureView.name })
            closeSavedViews()
            clearOrdinaryFilters()

            selectOverdue()
            visibleAsset("L-OVERDUE")
            ui.onNodeWithTag("asset_item_L-TODAY").assertDoesNotExist()
            openSavedViews("apply from selected attention filter")
            ui.onNodeWithTag("saved_view_apply_${fixtureView.name}").performScrollTo()
                .assertIsDisplayed().assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
            chip.performScrollTo().assertIsDisplayed().assertIsNotSelected()
            visibleAsset("L-TODAY")
            ui.runOnIdle {
                assertEquals(fixtureView.query, model.inventoryState.value.searchQuery)
                assertEquals(fixtureView.category, model.inventoryState.value.selectedCategory)
                assertEquals(fixtureView.availability, model.inventoryState.value.selectedAvailability)
            }
            clearOrdinaryFilters()
            selectOverdue()
            visibleAsset("L-OVERDUE")
            openSavedViews("close from selected attention filter")
            closeSavedViews()
            chip.performScrollTo().assertIsDisplayed().assertIsNotSelected()
            visibleAsset("L-TODAY")
        } finally {
            // Clean up only the uniquely named synthetic fixture, including partial saves.
            if (saved || savedViews.load(scope).any { it.name == fixtureView.name }) {
                assertTrue(savedViews.remove(scope, fixtureView.name))
            }
        }
    }
}
