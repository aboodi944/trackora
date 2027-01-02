package com.example

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.ui.AssetViewModel
import com.example.ui.screens.AssetListScreen
import com.example.ui.screens.InventorySort
import com.example.ui.screens.LocalFinancialsRepository
import com.example.ui.screens.LocalLicenseToday
import com.example.ui.screens.LocalLoanRepository
import com.example.ui.screens.LocalReservationRepository
import com.example.ui.theme.MyApplicationTheme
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-w360dp-h900dp")
class InventorySortRobolectricTest {
    private val ui = createComposeRule()
    private val store = ViewModelStore()
    private lateinit var db: AppDatabase
    private val a = WorkspaceScope.DEFAULT
    private val b = WorkspaceScope.GUEST
    private val buttonTag = "inventory_sort_button"
    private val chooserTag = "inventory_sort_chooser"
    private val mounted = mutableStateOf(true)

    @get:Rule
    val rules: TestRule = RuleChain.outerRule(object : ExternalResource() {
        override fun after() {
            try { store.clear() }
            finally { if (this@InventorySortRobolectricTest::db.isInitialized) db.close() }
        }
    }).around(ui)

    private fun asset(scope: WorkspaceScope, id: String, tag: String, time: Long,
                      category: AssetCategory = AssetCategory.LAPTOP, archived: Boolean = false) =
        AssetEntity(id = id, workspaceId = scope.id, assetTag = tag, normalizedTag = AssetValidator.normalizeTag(tag),
            manufacturer = "Fixture", model = "Device", serialNumber = "000042",
            category = category.storageKey, availability = AssetAvailability.AVAILABLE.storageKey,
            isArchived = archived, createdAt = time, updatedAt = time)

    private fun seed(): AssetViewModel {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.createInMemory(context)
        runBlocking {
            listOf(
                asset(a, "shared-id", "TAG-10", 30, AssetCategory.DESKTOP),
                asset(a, "2", "TAG-2", 20),
                asset(a, "1", "TAG-001", 10),
                asset(a, "archive", "ARCHIVED", 40, archived = true),
                asset(b, "shared-id", "GUEST-10", 50),
                asset(b, "2", "GUEST-2", 40)
            ).forEach { db.assetDao().insertAsset(it) }
        }
        return ViewModelProvider(store, AssetViewModel.provideFactory(
            AssetRepository(db.assetDao()), FakeAuthGateway()))[AssetViewModel::class.java]
    }

    private fun content(model: AssetViewModel, large: Boolean = false) {
        val financials = FinancialsRepository(db)
        val loans = LoanRepository(db)
        val reservations = ReservationRepository(db)
        ui.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, if (large) 2f else density.fontScale),
                LocalFinancialsRepository provides financials,
                LocalLoanRepository provides loans,
                LocalReservationRepository provides reservations,
                LocalLicenseToday provides { "2027-01-10" }
            ) {
                MyApplicationTheme(darkTheme = large) {
                    if (mounted.value) AssetListScreen(model, {}, {})
                }
            }
        }
    }

    private fun summary(sort: InventorySort): String {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return context.getString(R.string.inventory_sort_summary, context.getString(sort.labelRes))
    }

    private fun awaitScope(model: AssetViewModel, scope: WorkspaceScope, generation: Long, tags: Set<String>) {
        try {
            ui.waitUntil(10_000) {
                val buttonReady = ui.onAllNodes(hasTestTag(buttonTag) and
                    hasText(summary(InventorySort.RECENTLY_UPDATED), substring = false)).fetchSemanticsNodes().size == 1
                val state = model.inventoryState.value
                buttonReady && state.scope == scope && state.generation == generation &&
                    state.assets.all { it.workspaceId == scope.id } && state.assets.map { it.assetTag }.toSet() == tags
            }
        } catch (failure: ComposeTimeoutException) {
            val state = model.inventoryState.value
            throw AssertionError("Expected ${scope.id}/$generation/$tags; actual ${state.scope.id}/${state.generation}/" +
                state.assets.map { it.workspaceId to it.assetTag }, failure)
        }
    }

    private fun choose(previous: InventorySort, next: InventorySort) {
        ui.onNodeWithTag(buttonTag).performScrollTo().assertIsDisplayed().assertTextEquals(summary(previous)).performClick()
        ui.onNodeWithTag(chooserTag).assertIsDisplayed()
        ui.onNodeWithTag("inventory_sort_${previous.name}").performScrollTo().assertIsSelected()
        ui.onNodeWithTag("inventory_sort_${next.name}").performScrollTo().assertIsDisplayed().performClick()
        ui.onNodeWithTag(chooserTag).assertDoesNotExist()
        ui.onNodeWithTag(buttonTag).assertTextEquals(summary(next)).assertIsNotSelected()
    }

    // Explicitly dispose the screen's collectors before the existing outer rule clears
    // the ViewModelStore and Room. No global timeout/idling or animation policy changes.
    private fun finishScreen() {
        ui.onNodeWithTag(chooserTag).assertDoesNotExist()
        ui.waitForIdle()
        ui.runOnIdle { mounted.value = false }
        ui.waitForIdle()
        ui.onNodeWithTag(buttonTag).assertDoesNotExist()
    }

    private fun assertOrder(vararg tags: String) {
        ui.onNodeWithTag("asset_list").performScrollToIndex(0)
        val tops = tags.map { ui.onNodeWithTag("asset_item_$it").assertIsDisplayed().getUnclippedBoundsInRoot().top }
        assertTrue("Visible order ${tags.toList()} at $tops", tops.zipWithNext().all { (left, right) -> left < right })
    }

    @Test fun sortChangesVisibleOrderWithoutChangingFiltersIdentifiersOrScopes() {
        val model = seed()
        content(model)
        val aTags = setOf("TAG-10", "TAG-2", "TAG-001", "ARCHIVED")
        awaitScope(model, a, model.inventoryState.value.generation, aTags)
        assertOrder("TAG-10", "TAG-2", "TAG-001")
        choose(InventorySort.RECENTLY_UPDATED, InventorySort.TAG_ASC)
        assertOrder("TAG-001", "TAG-2", "TAG-10")
        choose(InventorySort.TAG_ASC, InventorySort.TAG_DESC)
        assertOrder("TAG-10", "TAG-2", "TAG-001")

        val filters = ui.onNodeWithTag("toggle_filters_button")
        filters.performClick()
        ui.onNodeWithTag("filter_category_LAPTOP").performScrollTo().performClick().assertIsSelected()
        filters.performClick()
        assertOrder("TAG-2", "TAG-001")
        ui.onNodeWithTag("asset_item_TAG-10").assertDoesNotExist()
        choose(InventorySort.TAG_DESC, InventorySort.TAG_ASC)
        assertOrder("TAG-001", "TAG-2")
        val search = ui.onNodeWithTag("search_asset_input")
        search.performTextInput("TAG-0")
        search.performImeAction()
        ui.waitUntil(10_000) {
            ui.onAllNodes(hasTestTag("asset_item_TAG-001")).fetchSemanticsNodes().size == 1 &&
                model.inventoryState.value.searchQuery == "TAG-0" &&
                model.inventoryState.value.computeFilteredAssets().map { it.assetTag } == listOf("TAG-001")
        }
        ui.onNodeWithTag("asset_item_TAG-001").assertIsDisplayed()
        ui.onNode(hasTestTag("asset_card_serial") and hasAnyAncestor(hasTestTag("asset_item_TAG-001")),
            useUnmergedTree = true).assertTextEquals("000042")
        ui.onNodeWithTag("asset_item_TAG-2").assertDoesNotExist()
        ui.onNodeWithTag("clear_search_button").performClick()
        assertOrder("TAG-001", "TAG-2")

        // Changing archive visibility or opening/dismissing the chooser never mutates filters or sort.
        ui.onNodeWithTag("filter_archived_chip").performScrollTo().performClick()
        ui.onNodeWithTag("asset_item_ARCHIVED").assertIsDisplayed()
        ui.onNodeWithTag("filter_active_chip").performScrollTo().performClick()
        ui.onNodeWithTag(buttonTag).performScrollTo().assertTextEquals(summary(InventorySort.TAG_ASC)).performClick()
        ui.onNodeWithTag("inventory_sort_TAG_ASC").assertIsSelected()
        ui.onNodeWithTag("inventory_sort_cancel").performScrollTo().assertIsDisplayed().performClick()
        ui.onNodeWithTag(chooserTag).assertDoesNotExist()
        ui.onNodeWithTag(buttonTag).assertTextEquals(summary(InventorySort.TAG_ASC)).assertIsNotSelected()
        // Reopening and toggling the trigger is another non-mutating dismissal.
        ui.onNodeWithTag(buttonTag).performScrollTo().performClick().assertIsSelected()
        ui.onNodeWithTag(chooserTag).assertIsDisplayed()
        ui.onNodeWithTag(buttonTag).performClick().assertIsNotSelected()
        ui.onNodeWithTag(chooserTag).assertDoesNotExist()
        assertOrder("TAG-001", "TAG-2")

        val generation = model.inventoryState.value.generation
        ui.runOnIdle {
            model.setWorkspace(b)
            assertEquals(b, model.inventoryState.value.scope)
            assertEquals(generation + 1, model.inventoryState.value.generation)
        }
        awaitScope(model, b, generation + 1, setOf("GUEST-10", "GUEST-2"))
        assertOrder("GUEST-10", "GUEST-2")
        ui.onNodeWithTag("asset_item_TAG-10").assertDoesNotExist()
        choose(InventorySort.RECENTLY_UPDATED, InventorySort.TAG_ASC)
        assertOrder("GUEST-2", "GUEST-10")
        ui.runOnIdle {
            model.setWorkspace(a)
            assertEquals(a, model.inventoryState.value.scope)
            assertEquals(generation + 2, model.inventoryState.value.generation)
        }
        awaitScope(model, a, generation + 2, aTags)
        assertOrder("TAG-10", "TAG-2", "TAG-001")
        ui.onNodeWithTag("asset_item_GUEST-10").assertDoesNotExist()
        finishScreen()
    }

    @Test @Config(qualifiers = "ar-ldrtl-w360dp-h900dp")
    fun sortControlsRemainReachableAndReadableAtTwoTimesArabicText() {
        val model = seed()
        content(model, large = true)
        val context = ApplicationProvider.getApplicationContext<Context>()
        fun readable(tag: String, label: String) {
            val node = ui.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            val layouts = mutableListOf<TextLayoutResult>()
            ui.onNode(hasText(label, substring = false) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action -> assertTrue(action(layouts)) }
            assertTrue("Unreadable $tag, bounds=${node.getUnclippedBoundsInRoot()}, layouts=" +
                layouts.map { "size=${it.size}, constraints=${it.layoutInput.constraints}, " +
                    "overflow=(${it.didOverflowWidth},${it.didOverflowHeight}), lines=${it.lineCount}" },
                layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
        }
        awaitScope(model, a, model.inventoryState.value.generation, setOf("TAG-10", "TAG-2", "TAG-001", "ARCHIVED"))
        readable(buttonTag, summary(InventorySort.RECENTLY_UPDATED))
        ui.onNodeWithTag(buttonTag).performClick()
        for (sort in InventorySort.entries) {
            readable("inventory_sort_${sort.name}", context.getString(sort.labelRes))
        }
        ui.onNodeWithTag("inventory_sort_RECENTLY_UPDATED").assertIsSelected()
        ui.onNodeWithTag("inventory_sort_TAG_DESC").performScrollTo().performClick()
        ui.onNodeWithTag(chooserTag).assertDoesNotExist()
        readable(buttonTag, summary(InventorySort.TAG_DESC))
        finishScreen()
    }
}
