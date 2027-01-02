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
import androidx.compose.ui.unit.dp
import com.example.data.*
import com.example.ui.AssetViewModel
import com.example.ui.screens.LocalAssetScanner
import com.example.ui.screens.LocalFinancialsRepository
import com.example.ui.screens.LocalLicenseToday
import com.example.ui.screens.LocalLoanRepository
import com.example.ui.screens.LocalReservationRepository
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
// Keep the tall test viewport, but use Robolectric’s default width for its Dialog/TextField.
// Explicit width qualifiers can cause repeated dialog measurement (Robolectric issue #8460).
@Config(sdk = [36], qualifiers = "en-h900dp")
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
        var stage = "seed scoped inventory"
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
                    db.reservationDao().insert(AssetReservation(scope.id, "pickup-today", "today",
                        "L-TODAY", "000042", ReservationKind.EMPLOYEE.key, "Fixture recipient",
                        "2027-01-10", "2027-01-10", ReservationState.BOOKED.key, 1L, 0L, 0L))
                }
            }
            val model = ViewModelProvider(viewModels, AssetViewModel.provideFactory(
                AssetRepository(db.assetDao()), FakeAuthGateway(account)))[AssetViewModel::class.java]
            val loans = LoanRepository(db)
            val financials = FinancialsRepository(db)
            val reservations = ReservationRepository(db)
            stage = "compose real navigation host"
            ui.setContent {
                CompositionLocalProvider(
                    LocalAssetScanner provides { null },
                    LocalLoanRepository provides loans,
                    LocalReservationRepository provides reservations,
                    LocalFinancialsRepository provides financials,
                    LocalSavedViewsIoDispatcher provides Dispatchers.Unconfined,
                    LocalLicenseToday provides { "2027-01-10" }
                ) { MyApplicationTheme(darkTheme = false) { TrackoraApp(model) } }
            }
            stage = "await exact seeded inventory"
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
            stage = "navigate to assets"
            click("nav_assets")
            stage = "await overdue count"
            val chipTag = "filter_overdue_returns_chip"
            val count = context.getString(R.string.filter_overdue_returns_count, 1)
            ui.waitUntil(10_000) {
                ui.onAllNodes(hasTestTag(chipTag) and hasText(count, substring = false))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            val chip = ui.onNodeWithTag(chipTag)
            fun selectOverdue(step: String) {
                stage = "$step / scroll to attention chip"
                chip.performScrollTo().assertIsDisplayed().assertIsEnabled().assertTextContains(count)
                ui.waitForIdle()
                stage = "$step / select attention chip"
                chip.performSemanticsAction(SemanticsActions.OnClick)
                chip.assertIsSelected()
            }
            fun visibleAsset(step: String, tag: String, index: Int = 0) {
                stage = "$step / exact asset $tag at index $index"
                // Only two known synthetic rows exist. Avoid performScrollToNode's
                // open-ended search if a result list is clipped or the row is absent.
                ui.onNodeWithTag("asset_list").assertHeightIsAtLeast(48.dp).performScrollToIndex(index)
                ui.onNodeWithTag("asset_item_$tag").assertIsDisplayed()
            }
            fun openSavedViews(step: String) {
                stage = "$step / bring saved views button into viewport"
                ui.onNodeWithTag("saved_views_button").performScrollTo().assertIsDisplayed()
                ui.waitForIdle()
                stage = "$step / invoke saved views with controlled frame"
                // Opening the separate Dialog requires both Compose frames and Android
                // window layout. The previous run got stuck in automatic frame pumping
                // until Robolectric's idling timeout before any dialog assertion.
                // Drive a bounded frame sequence, then restore and require normal idle.
                val clock = ui.mainClock
                val previousAutoAdvance = clock.autoAdvance
                try {
                    clock.autoAdvance = false
                    ui.onNodeWithTag("saved_views_button").assertIsDisplayed().assertIsEnabled()
                        .performSemanticsAction(SemanticsActions.OnClick)
                    stage = "$step / first dialog frame and window layout"
                    clock.advanceTimeByFrame()
                    ui.waitForIdle()
                    stage = "$step / finish dialog transition frames"
                    // Virtual Compose time, not a wall-clock delay.
                    repeat(24) {
                        clock.advanceTimeByFrame()
                        ui.waitForIdle()
                    }
                    stage = "$step / verify dialog on controlled clock"
                    ui.onNodeWithTag("saved_views_dialog").assertIsDisplayed()
                } finally {
                    clock.autoAdvance = previousAutoAdvance
                }
                stage = "$step / require normal idle after dialog open"
                ui.waitForIdle()
                stage = "$step / verify modal visible"
                ui.onNodeWithTag("saved_views_dialog").assertIsDisplayed()
            }
            fun closeSavedViews(step: String) {
                stage = "$step / dismiss modal"
                ui.onNodeWithText(context.getString(R.string.saved_views_close))
                    .assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
                ui.waitForIdle()
                ui.onNodeWithTag("saved_views_dialog").assertDoesNotExist()
            }
            fun clearOrdinaryFilters(step: String) {
                stage = "$step / clear ordinary filters"
                ui.runOnIdle {
                    model.setSearchQuery("")
                    model.setCategoryFilter(null)
                    model.setAvailabilityFilter(null)
                }
                ui.waitForIdle()
            }
            // Diagnostic control: create the actual view using the existing, unselected
            // inventory dialog before testing either selected-filter transition.
            stage = "set ordinary saved-view filters"
            ui.runOnIdle {
                model.setSearchQuery(fixtureView.query)
                model.setCategoryFilter(fixtureView.category)
                model.setAvailabilityFilter(fixtureView.availability)
            }
            openSavedViews("create without attention filter")
            stage = "enter unique saved view name"
            ui.waitUntil(10_000) {
                ui.onAllNodes(hasTestTag("saved_view_name") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithTag("saved_view_name").performTextInput(fixtureView.name)
            stage = "save and verify exact preferences entry"
            ui.onNodeWithTag("saved_view_save").performScrollTo().performClick()
            ui.waitUntil(10_000) {
                ui.onAllNodes(hasTestTag("saved_view_apply_${fixtureView.name}") and isEnabled())
                    .fetchSemanticsNodes().isNotEmpty()
            }
            saved = true
            assertEquals(fixtureView, savedViews.load(scope).single { it.name == fixtureView.name })
            closeSavedViews("initial create")
            clearOrdinaryFilters("before apply case")

            selectOverdue("apply case")
            visibleAsset("apply case", "L-OVERDUE")
            ui.onNodeWithTag("asset_item_L-TODAY").assertDoesNotExist()
            openSavedViews("apply from selected attention filter")
            stage = "apply saved view"
            ui.onNodeWithTag("saved_view_apply_${fixtureView.name}").performScrollTo()
                .assertIsDisplayed().assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
            ui.waitForIdle()
            ui.onNodeWithTag("saved_views_dialog").assertDoesNotExist()
            stage = "verify apply cleared attention"
            chip.performScrollTo().assertIsDisplayed().assertIsNotSelected()
            visibleAsset("apply result", "L-TODAY")
            stage = "verify exact restored ordinary filters"
            ui.runOnIdle {
                assertEquals(fixtureView.query, model.inventoryState.value.searchQuery)
                assertEquals(fixtureView.category, model.inventoryState.value.selectedCategory)
                assertEquals(fixtureView.availability, model.inventoryState.value.selectedAvailability)
            }
            clearOrdinaryFilters("before close case")
            selectOverdue("close case")
            visibleAsset("close case", "L-OVERDUE")
            openSavedViews("close from selected attention filter")
            closeSavedViews("close case")
            stage = "verify close cleared attention"
            chip.performScrollTo().assertIsDisplayed().assertIsNotSelected()
            // Both assets have equal updatedAt; the DAO sorts by assetTag ASC.
            visibleAsset("close result", "L-OVERDUE", 0)
            visibleAsset("close result", "L-TODAY", 1)

            stage = "select pickups before opening saved views"
            val pickupTag = "filter_pickups_today_chip"
            val pickupCount = context.getString(R.string.filter_pickups_today_count, 1)
            ui.waitUntil(10_000) {
                ui.onAllNodes(hasTestTag(pickupTag) and hasText(pickupCount, substring = false))
                    .fetchSemanticsNodes().size == 1
            }
            val pickup = ui.onNodeWithTag(pickupTag).performScrollTo()
                .assertIsDisplayed().assertIsEnabled()
            pickup.performSemanticsAction(SemanticsActions.OnClick)
            pickup.assertIsSelected()
            visibleAsset("pickup before saved view", "L-TODAY")
            ui.onNodeWithTag("asset_item_L-OVERDUE").assertDoesNotExist()
            openSavedViews("apply from pickups")
            stage = "apply saved view from pickups"
            ui.onNodeWithTag("saved_view_apply_${fixtureView.name}").performScrollTo()
                .assertIsDisplayed().assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
            ui.waitForIdle()
            ui.onNodeWithTag("saved_views_dialog").assertDoesNotExist()
            pickup.performScrollTo().assertIsDisplayed().assertIsNotSelected()
            visibleAsset("pickup apply result", "L-TODAY")
            clearOrdinaryFilters("after pickup apply")
            visibleAsset("pickup apply clears hidden filter", "L-OVERDUE", 0)
            visibleAsset("pickup apply restores full inventory", "L-TODAY", 1)
        } catch (failure: RuntimeException) {
            throw AssertionError("Overdue saved-view verification failed at: $stage", failure)
        } catch (failure: AssertionError) {
            throw AssertionError("Overdue saved-view assertion failed at: $stage", failure)
        } finally {
            // Clean up only the uniquely named synthetic fixture, including partial saves.
            if (saved || savedViews.load(scope).any { it.name == fixtureView.name }) {
                assertTrue(savedViews.remove(scope, fixtureView.name))
            }
        }
    }
}
