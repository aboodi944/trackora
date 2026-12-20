package com.example

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.ui.AssetViewModel
import com.example.ui.screens.LocalAssetScanner
import com.example.ui.screens.LocalSavedViewsIoDispatcher
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en")
class ScanToFindRobolectricTest {
    @get:Rule val ui = createComposeRule()

    private fun withScannerTest(
        scanner: suspend (Context) -> String?,
        vararg drafts: AssetDraft,
        block: (FakeAuthGateway, AssetViewModel) -> Unit
    ) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = AppDatabase.createInMemory(context)
        val store = ViewModelStore()
        try {
            val gateway = FakeAuthGateway("ownerA")
            val repo = AssetRepository(db.assetDao())
            // Seed the in-memory fixture before the inventory Flow is collected. This avoids
            // depending on Robolectric's scheduling of Room invalidation after navigation.
            runBlocking {
                drafts.forEach { draft ->
                    assertTrue(repo.createAsset(owner, draft) is AssetWriteResult.Success)
                }
            }
            val factory = AssetViewModel.provideFactory(repo, gateway)
            val model = ViewModelProvider(store, factory)[AssetViewModel::class.java]
            ui.setContent {
                CompositionLocalProvider(LocalAssetScanner provides scanner,
                    LocalSavedViewsIoDispatcher provides Dispatchers.Unconfined) {
                    MyApplicationTheme(darkTheme = false) {
                        TrackoraApp(model)
                    }
                }
            }
            ui.waitUntil(timeoutMillis = 5_000) {
                val state = model.inventoryState.value
                state.scope == WorkspaceScope.Account("ownerA") &&
                    state.assets.map { it.assetTag }.toSet() == drafts.map { it.assetTag }.toSet()
            }
            navigateToAssetList()
            block(gateway, model)
        } finally {
            store.clear()
            db.close()
        }
    }

    private val owner = WorkspaceScope.Account("ownerA").id

    private fun click(tag: String) {
        ui.waitUntil(timeoutMillis = 5_000) {
            ui.onAllNodes(hasTestTag(tag) and hasClickAction()).fetchSemanticsNodes().size == 1
        }
        ui.onNodeWithTag(tag).assertIsDisplayed().assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }

    private fun navigateToAssetList() {
        click("nav_assets")
        ui.waitUntil(timeoutMillis = 5_000) {
            ui.onAllNodes(hasTestTag("search_asset_input")).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun homeScanInvokesScannerOnceAndNavigatesToMatchingAsset() {
        val calls = java.util.concurrent.atomic.AtomicInteger(0)
        withScannerTest({ calls.incrementAndGet(); "HOME-SCAN" },
            AssetDraft(assetTag = "HOME-SCAN", manufacturer = "HP", model = "Elite", serialNumber = "000004")) { _, _ ->
            click("nav_home")
            ui.onNodeWithTag("home_scan_button").performScrollTo().performClick()
            ui.waitUntil(timeoutMillis = 5_000) {
                ui.onAllNodes(hasTestTag("detail_serial_value")).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithTag("detail_serial_value").assertTextContains("000004")
            assertEquals(1, calls.get())
        }
    }

    @Test
    fun dashboardMetricOpensMatchingAssetsAndClearsStaleFilters() {
        withScannerTest({ null },
            AssetDraft(assetTag = "READY-ASSET", manufacturer = "HP", model = "Elite"),
            AssetDraft(assetTag = "REPAIR-ASSET", manufacturer = "HP", model = "Pro", availability = AssetAvailability.MAINTENANCE)) { _, model ->
            model.setSearchQuery("stale")
            model.setCategoryFilter(AssetCategory.SERVER)
            model.setShowArchived(true)
            click("nav_home")
            ui.onNodeWithTag("home_metric_maintenance").performScrollTo().performClick()
            ui.waitUntil(timeoutMillis = 5_000) {
                model.inventoryState.value.computeFilteredAssets().map { it.assetTag } == listOf("REPAIR-ASSET")
            }
            assertEquals(AssetAvailability.MAINTENANCE, model.inventoryState.value.selectedAvailability)
            assertEquals("", model.inventoryState.value.searchQuery)
            assertNull(model.inventoryState.value.selectedCategory)
            assertFalse(model.inventoryState.value.showArchived)
            val snapshot = model.inventoryState.value
            assertFalse(model.showDashboardInventory(snapshot.scope, snapshot.generation - 1, AssetAvailability.AVAILABLE))
            assertEquals(AssetAvailability.MAINTENANCE, model.inventoryState.value.selectedAvailability)
        }
    }

    @Test
    fun savedViewRestoresNamedFiltersForTheCurrentWorkspace() {
        val uniqueName = "Repairs-" + java.util.UUID.randomUUID().toString().take(8)
        withScannerTest({ null },
            AssetDraft(assetTag = "REPAIR-01", manufacturer = "HP", model = "Pro", availability = AssetAvailability.MAINTENANCE)) { _, model ->
            model.setSearchQuery("REPAIR")
            model.setCategoryFilter(AssetCategory.LAPTOP)
            model.setAvailabilityFilter(AssetAvailability.MAINTENANCE)
            ui.waitForIdle()
            click("saved_views_button")
            ui.onNodeWithTag("saved_views_dialog").assertIsDisplayed()
            ui.waitUntil(timeoutMillis = 10_000) {
                ui.onAllNodes(hasTestTag("saved_view_name") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithTag("saved_view_name").performTextInput(uniqueName)
            ui.onNodeWithTag("saved_view_save").performScrollTo().performClick()
            ui.waitUntil(timeoutMillis = 10_000) {
                ui.onAllNodes(hasTestTag("saved_view_apply_$uniqueName") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithText("Close").performClick()
            model.setSearchQuery("stale")
            model.setCategoryFilter(AssetCategory.SERVER)
            model.setAvailabilityFilter(AssetAvailability.ASSIGNED)
            ui.waitForIdle()
            click("saved_views_button")
            ui.onNodeWithTag("saved_views_dialog").assertIsDisplayed()
            ui.waitUntil(timeoutMillis = 5_000) {
                ui.onAllNodes(hasTestTag("saved_view_apply_$uniqueName") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithTag("saved_view_apply_$uniqueName").performScrollTo().performClick()
            ui.waitUntil(timeoutMillis = 5_000) {
                model.inventoryState.value.computeFilteredAssets().map { it.assetTag } == listOf("REPAIR-01")
            }
            val current = model.inventoryState.value
            assertEquals("REPAIR", current.searchQuery)
            assertEquals(AssetCategory.LAPTOP, current.selectedCategory)
            assertEquals(AssetAvailability.MAINTENANCE, current.selectedAvailability)
            assertFalse(model.applySavedView(current.scope, current.generation - 1,
                SavedAssetView("Stale", "bad", null, null, false)))
            val context = ApplicationProvider.getApplicationContext<Context>()
            assertTrue(SavedAssetViewStore(context).remove(current.scope, uniqueName))
        }
    }

    @Test
    fun savedViewsStorageFailureDisablesWritesAndRetryRestoresPersistedViews() {
        withScannerTest({ null }) { _, model ->
            val context = ApplicationProvider.getApplicationContext<Context>()
            val scope = model.inventoryState.value.scope
            val preferences = context.getSharedPreferences("trackora2_saved_views", Context.MODE_PRIVATE)
            val key = "workspace_" + java.security.MessageDigest.getInstance("SHA-256")
                .digest(scope.id.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(java.util.Locale.ROOT, it.toInt() and 0xff) }
            val previous = preferences.getString(key, null)
            val fixture = SavedAssetView("Retry fixture", "REPAIR", AssetCategory.LAPTOP, null, false)
            try {
                assertTrue(preferences.edit().putString(key, "[]").commit())
                assertEquals(ViewSaveResult.SAVED, SavedAssetViewStore(preferences).save(scope, fixture))
                val valid = requireNotNull(preferences.getString(key, null))
                assertTrue(preferences.edit().putString(key, "not-json").commit())
                click("saved_views_button")
                ui.waitUntil(10_000) { ui.onAllNodesWithTag("saved_view_retry").fetchSemanticsNodes().size == 1 }
                ui.onNodeWithTag("saved_view_error").assertExists()
                ui.onNodeWithTag("saved_view_name").assertIsNotEnabled()
                ui.onNodeWithTag("saved_view_save").assertIsNotEnabled()
                assertEquals("not-json", preferences.getString(key, null))
                assertTrue(preferences.edit().putString(key, valid).commit())
                ui.onNodeWithTag("saved_view_retry").performScrollTo().performClick()
                ui.waitUntil(10_000) {
                    ui.onAllNodes(hasTestTag("saved_view_apply_${fixture.name}") and isEnabled())
                        .fetchSemanticsNodes().size == 1
                }
                ui.onNodeWithTag("saved_view_error").assertDoesNotExist()
                ui.onNodeWithTag("saved_view_name").assertIsEnabled()
                assertEquals(listOf(fixture), SavedAssetViewStore(preferences).load(scope))
                ui.onNodeWithText("Close").performClick()
            } finally {
                val edit = preferences.edit()
                if (previous == null) edit.remove(key) else edit.putString(key, previous)
                assertTrue(edit.commit())
            }
        }
    }

    @Test
    fun exactTagMatchNavigatesToDetail() {
        withScannerTest({ "TAG-FIND-1" }, AssetDraft(assetTag = "TAG-FIND-1", manufacturer = "HP", model = "Elite", serialNumber = "SER-1")) { _, _ ->

            click("scan_to_find_button")
            ui.waitForIdle()
            ui.waitUntil(timeoutMillis = 5_000) {
                ui.onAllNodes(hasTestTag("detail_serial_value")).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithTag("detail_serial_value").assertTextContains("SER-1")
        }
    }

    @Test
    fun exactSerialMatchNavigatesToDetail() {
        withScannerTest({ "SER-1" }, AssetDraft(assetTag = "TAG-FIND-1", manufacturer = "HP", model = "Elite", serialNumber = "SER-1")) { _, _ ->

            click("scan_to_find_button")
            ui.waitForIdle()
            ui.waitUntil(timeoutMillis = 5_000) {
                ui.onAllNodes(hasTestTag("detail_serial_value")).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithTag("detail_serial_value").assertTextContains("SER-1")
        }
    }

    @Test
    fun noMatchShowsMessageAndPreservesSearch() {
        withScannerTest({ "UNKNOWN-CODE" }, AssetDraft(assetTag = "TAG-1", manufacturer = "HP", model = "Elite")) { _, model ->
            model.setSearchQuery("existing search")
            ui.waitForIdle()

            click("scan_to_find_button")
            ui.waitUntil(timeoutMillis = 5_000) {
                ui.onAllNodes(hasTestTag("scan_message_text")).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithTag("scan_message_text").assertTextEquals("No asset found matching scanned code.").assertIsDisplayed()
            assertEquals("existing search", model.searchQuery.value)
        }
    }

    @Test
    fun duplicateMatchShowsSelectionDialog() {
        withScannerTest({ "SHARED-SER" },
                AssetDraft(assetTag = "TAG-A", manufacturer = "HP", model = "Model A", serialNumber = "SHARED-SER"),
                AssetDraft(assetTag = "TAG-B", manufacturer = "Dell", model = "Model B", serialNumber = "SHARED-SER")
        ) { _, _ ->

            click("scan_to_find_button")
            ui.waitForIdle()
            ui.waitUntil(timeoutMillis = 5_000) {
                ui.onAllNodes(hasTestTag("scan_multiple_dialog")).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithTag("scan_multiple_dialog").assertIsDisplayed()
            ui.onNodeWithTag("scan_match_item_TAG-B").assertExists()
            ui.waitUntil(timeoutMillis = 5_000) {
                ui.onAllNodes(hasTestTag("scan_match_item_TAG-A")).fetchSemanticsNodes().isNotEmpty()
            }
            click("scan_match_item_TAG-A")
            ui.waitForIdle()
            ui.waitUntil(timeoutMillis = 5_000) {
                ui.onAllNodes(hasTestTag("detail_serial_value")).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithTag("detail_serial_value").assertTextContains("SHARED-SER")
            ui.onNodeWithTag("detail_asset_tag_value").assertTextEquals("TAG-A").assertIsDisplayed()
            ui.onNodeWithText("TAG-B", substring = false).assertDoesNotExist()
        }
    }

    @Test
    fun cancellationStaysOnInventory() {
        withScannerTest({ null }, AssetDraft(assetTag = "DUMMY-TAG", manufacturer = "HP", model = "Model")) { _, _ ->

            click("scan_to_find_button")
            ui.waitForIdle()
            ui.onNodeWithTag("search_asset_input").assertIsDisplayed()
            ui.onNodeWithTag("scan_message_text").assertDoesNotExist()
            ui.onNodeWithTag("detail_serial_value").assertDoesNotExist()
        }
    }

    @Test
    fun scannerUnavailableShowsMessage() {
        withScannerTest({ throw IllegalStateException("unavailable") }, AssetDraft(assetTag = "DUMMY-TAG", manufacturer = "HP", model = "Model")) { _, _ ->

            click("scan_to_find_button")
            ui.waitUntil(timeoutMillis = 5_000) {
                ui.onAllNodes(hasTestTag("scan_message_text")).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithTag("scan_message_text").assertTextEquals("Scanner unavailable. Enter the value manually or check Google Play services.").assertIsDisplayed()
        }
    }

    @Test
    fun invalidOrOversizedScanShowsInvalidMessage() {
        withScannerTest({ "A".repeat(129) }, AssetDraft(assetTag = "DUMMY-TAG", manufacturer = "HP", model = "Model")) { _, _ ->

            click("scan_to_find_button")
            ui.waitUntil(timeoutMillis = 5_000) {
                ui.onAllNodes(hasTestTag("scan_message_text")).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithTag("scan_message_text").assertTextEquals("Invalid or oversized code. Check the label and try again.").assertIsDisplayed()
        }
    }

    @Test
    fun lateCallbackAfterWorkspaceSwitchIsDiscarded() {
        val deferred = CompletableDeferred<String>()
        var started = false
        withScannerTest({ started = true; deferred.await() }, AssetDraft(assetTag = "TAG-DEF", manufacturer = "HP", model = "Def")) { gateway, model ->

            click("scan_to_find_button")
            ui.waitUntil(timeoutMillis = 5_000) { started }
            ui.runOnIdle {
                gateway.currentUid = "ownerB"
                requireNotNull(gateway.listener).invoke("ownerB", null)
                deferred.complete("TAG-DEF")
            }
            ui.waitForIdle()
            assertEquals(WorkspaceScope.Account("ownerB"), model.inventoryState.value.scope)
            ui.onNodeWithTag("home_empty_card").assertIsDisplayed()
            click("nav_assets")
            ui.onNodeWithTag("search_asset_input").assertIsDisplayed()
            ui.onNodeWithTag("detail_serial_value").assertDoesNotExist()
            ui.onNodeWithTag("asset_item_TAG-DEF").assertDoesNotExist()
        }
    }

    @Test
    fun rapidConsecutiveScansInvalidatesOlderCallback() {
        val def1 = CompletableDeferred<String>()
        val def2 = CompletableDeferred<String>()
        var callCount = 0
        withScannerTest({
            callCount++
            if (callCount == 1) def1.await() else def2.await()
        },
                AssetDraft(assetTag = "OLD", manufacturer = "HP", model = "Model", serialNumber = "OLD-SERIAL"),
                AssetDraft(assetTag = "NEW", manufacturer = "HP", model = "Model", serialNumber = "NEW-SERIAL")
        ) { _, _ ->
            click("scan_to_find_button")
            click("scan_to_find_button")

            ui.runOnIdle {
                assertEquals(2, callCount)
                def1.complete("OLD")
            }
            ui.waitForIdle()
            ui.onNodeWithTag("search_asset_input").assertIsDisplayed()
            ui.onNodeWithTag("detail_serial_value").assertDoesNotExist()
            ui.runOnIdle { def2.complete("NEW") }
            ui.waitUntil(timeoutMillis = 5_000) {
                ui.onAllNodes(hasTestTag("detail_serial_value")).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithTag("detail_serial_value").assertTextContains("NEW-SERIAL")
        }
    }
}
