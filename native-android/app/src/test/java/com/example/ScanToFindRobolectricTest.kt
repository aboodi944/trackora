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
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ScanToFindRobolectricTest {
    @get:Rule val ui = createComposeRule()

    private fun withScannerTest(
        scanner: suspend (Context) -> String?,
        block: (FakeAuthGateway, AssetViewModel, AssetRepository) -> Unit
    ) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = AppDatabase.createInMemory(context)
        val store = ViewModelStore()
        try {
            val gateway = FakeAuthGateway("ownerA")
            val repo = AssetRepository(db.assetDao())
            val factory = AssetViewModel.provideFactory(repo, gateway)
            val model = ViewModelProvider(store, factory)[AssetViewModel::class.java]
            ui.setContent {
                CompositionLocalProvider(LocalAssetScanner provides scanner) {
                    MyApplicationTheme(darkTheme = false) {
                        TrackoraApp(model)
                    }
                }
            }
            ui.waitForIdle()
            block(gateway, model, repo)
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

    private fun navigateToAssetList(repo: AssetRepository, ownerId: String = owner, vararg drafts: AssetDraft) {
        click("nav_assets")
        ui.waitUntil(timeoutMillis = 5_000) {
            ui.onAllNodes(hasTestTag("search_asset_input")).fetchSemanticsNodes().isNotEmpty()
        }
        runBlocking {
            for (draft in drafts) {
                assertTrue(repo.createAsset(ownerId, draft) is AssetWriteResult.Success)
            }
        }
        ui.waitForIdle()
    }

    @Test
    fun exactTagMatchNavigatesToDetail() {
        withScannerTest({ "TAG-FIND-1" }) { _, model, repo ->
            navigateToAssetList(repo, owner, AssetDraft(assetTag = "TAG-FIND-1", manufacturer = "HP", model = "Elite", serialNumber = "SER-1"))
            ui.waitUntil(timeoutMillis = 5_000) { model.inventoryState.value.assets.isNotEmpty() }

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
        withScannerTest({ "SER-1" }) { _, model, repo ->
            navigateToAssetList(repo, owner, AssetDraft(assetTag = "TAG-FIND-1", manufacturer = "HP", model = "Elite", serialNumber = "SER-1"))
            ui.waitUntil(timeoutMillis = 5_000) { model.inventoryState.value.assets.isNotEmpty() }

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
        withScannerTest({ "UNKNOWN-CODE" }) { _, model, repo ->
            navigateToAssetList(repo, owner, AssetDraft(assetTag = "TAG-1", manufacturer = "HP", model = "Elite"))
            ui.waitUntil(timeoutMillis = 5_000) { model.inventoryState.value.assets.isNotEmpty() }
            model.setSearchQuery("existing search")
            ui.waitForIdle()

            click("scan_to_find_button")
            ui.waitUntil(timeoutMillis = 5_000) {
                ui.onAllNodes(hasTestTag("scan_message_text")).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithTag("scan_message_text").assertIsDisplayed()
            assertEquals("existing search", model.searchQuery.value)
        }
    }

    @Test
    fun duplicateMatchShowsSelectionDialog() {
        withScannerTest({ "SHARED-SER" }) { _, model, repo ->
            navigateToAssetList(repo, owner,
                AssetDraft(assetTag = "TAG-A", manufacturer = "HP", model = "Model A", serialNumber = "SHARED-SER"),
                AssetDraft(assetTag = "TAG-B", manufacturer = "Dell", model = "Model B", serialNumber = "SHARED-SER")
            )
            ui.waitUntil(timeoutMillis = 5_000) { model.inventoryState.value.assets.size >= 2 }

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
        }
    }

    @Test
    fun cancellationStaysOnInventory() {
        withScannerTest({ null }) { _, model, repo ->
            navigateToAssetList(repo, owner, AssetDraft(assetTag = "DUMMY-TAG", manufacturer = "HP", model = "Model"))
            ui.waitUntil(timeoutMillis = 5_000) { model.inventoryState.value.assets.isNotEmpty() }

            click("scan_to_find_button")
            ui.waitForIdle()
            ui.onNodeWithTag("search_asset_input").assertIsDisplayed()
        }
    }

    @Test
    fun scannerUnavailableShowsMessage() {
        withScannerTest({ throw IllegalStateException("unavailable") }) { _, model, repo ->
            navigateToAssetList(repo, owner, AssetDraft(assetTag = "DUMMY-TAG", manufacturer = "HP", model = "Model"))
            ui.waitUntil(timeoutMillis = 5_000) { model.inventoryState.value.assets.isNotEmpty() }

            click("scan_to_find_button")
            ui.waitUntil(timeoutMillis = 5_000) {
                ui.onAllNodes(hasTestTag("scan_message_text")).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithTag("scan_message_text").assertIsDisplayed()
        }
    }

    @Test
    fun invalidOrOversizedScanShowsInvalidMessage() {
        withScannerTest({ "A".repeat(129) }) { _, model, repo ->
            navigateToAssetList(repo, owner, AssetDraft(assetTag = "DUMMY-TAG", manufacturer = "HP", model = "Model"))
            ui.waitUntil(timeoutMillis = 5_000) { model.inventoryState.value.assets.isNotEmpty() }

            click("scan_to_find_button")
            ui.waitUntil(timeoutMillis = 5_000) {
                ui.onAllNodes(hasTestTag("scan_message_text")).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithTag("scan_message_text").assertIsDisplayed()
        }
    }

    @Test
    fun lateCallbackAfterWorkspaceSwitchIsDiscarded() {
        val deferred = CompletableDeferred<String>()
        var started = false
        withScannerTest({ started = true; deferred.await() }) { gateway, model, repo ->
            navigateToAssetList(repo, owner, AssetDraft(assetTag = "TAG-DEF", manufacturer = "HP", model = "Def"))
            ui.waitUntil(timeoutMillis = 5_000) { model.inventoryState.value.assets.isNotEmpty() }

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
        }) { _, model, repo ->
            navigateToAssetList(repo, owner,
                AssetDraft(assetTag = "OLD", manufacturer = "HP", model = "Model", serialNumber = "OLD-SERIAL"),
                AssetDraft(assetTag = "NEW", manufacturer = "HP", model = "Model", serialNumber = "NEW-SERIAL"))
            ui.waitUntil(timeoutMillis = 5_000) { model.inventoryState.value.assets.size == 2 }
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
