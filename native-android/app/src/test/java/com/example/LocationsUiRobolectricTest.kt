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
import com.example.ui.screens.LocalLocationTransferRepository
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en")
class LocationsUiRobolectricTest {
    private val ui = createComposeRule()
    private lateinit var db: AppDatabase
    private lateinit var store: ViewModelStore

    // The Compose rule owns the host lifecycle and its Room flow collectors. Tear it down
    // before closing the fixture database, including when a test assertion fails.
    @get:Rule val rules: TestRule = RuleChain.outerRule(object : ExternalResource() {
        override fun before() {
            db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext<Context>())
            store = ViewModelStore()
        }

        override fun after() {
            try {
                store.clear()
            } finally {
                db.close()
            }
        }
    }).around(ui)

    private fun click(tag: String) {
        ui.waitUntil(10_000) {
            ui.onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithTag(tag).performClick()
    }

    @Test fun locationDirectoryTransfersAvailableAssetAndShowsImmutableHistory() {
        val assetRepository = AssetRepository(db.assetDao(), clock = { 100L }) { "asset-id" }
        val ids = AtomicInteger()
        val locations = LocationTransferRepository(db, clock = { 200L }) { "location-id-${ids.incrementAndGet()}" }
        run {
            val created = runBlocking {
                assetRepository.createAsset(
                    WorkspaceScope.DEFAULT.id,
                    AssetDraft(
                        assetTag = "0007",
                        manufacturer = "Fixture",
                        model = "Laptop",
                        serialNumber = "0000123",
                        location = "",
                        category = AssetCategory.LAPTOP,
                        availability = AssetAvailability.AVAILABLE
                    )
                )
            }
            val asset = (created as AssetWriteResult.Success).asset
            val model = ViewModelProvider(
                store,
                AssetViewModel.provideFactory(assetRepository, FakeAuthGateway())
            )[AssetViewModel::class.java]
            ui.setContent {
                CompositionLocalProvider(LocalLocationTransferRepository provides locations) {
                    MyApplicationTheme(darkTheme = false) { TrackoraApp(model) }
                }
            }
            ui.waitUntil(10_000) { model.inventoryState.value.assets.any { it.id == asset.id } }

            click("nav_settings")
            ui.onNodeWithTag("open_locations").performScrollTo()
            click("open_locations")
            click("locations_add")
            ui.onNodeWithTag("location_name").performTextInput("North Clinic")
            ui.onNodeWithTag("location_code").performTextInput("001")
            ui.onNodeWithTag("location_notes").performTextInput("Second floor")
            click("location_save")

            // Saving is asynchronous. The screen closes the dialog only after LocationResult.Saved.
            // Wait for that success signal before reading the committed row from Room.
            ui.waitUntil(10_000) {
                ui.onAllNodes(hasTestTag("location_save")).fetchSemanticsNodes().isEmpty()
            }
            val location = runBlocking { locations.locations(WorkspaceScope.DEFAULT).first().single() }
            ui.waitUntil(10_000) { ui.onAllNodes(hasText("North Clinic")).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("Code: 001").assertExists()

            click("locations_transfer")
            click("transfer_asset_${asset.id}")
            click("transfer_location_${location.id}")
            ui.onNodeWithTag("transfer_performed_by").performTextInput("Fixture Operator")
            ui.onNodeWithTag("transfer_notes").performTextInput("Approved move")
            click("transfer_review")
            click("transfer_confirm")

            ui.waitUntil(10_000) {
                runBlocking { assetRepository.getAssetById(WorkspaceScope.DEFAULT.id, asset.id)?.location } == "North Clinic"
            }
            val event = runBlocking { locations.transfers(WorkspaceScope.DEFAULT).first().single() }
            assertEquals(asset.id, event.assetId)
            assertEquals("0007", event.assetTag)
            assertEquals("0000123", event.serialNumber)
            assertEquals("", event.fromLocationName)
            assertEquals("North Clinic", event.toLocationName)
            assertEquals("001", event.toLocationCode)
            assertEquals("Fixture Operator", event.performedBy)
            assertEquals(1L, event.baseAssetVersion)
            assertEquals(2L, event.targetAssetVersion)
            assertEquals(2, runBlocking {
                assetRepository.getPendingMutations(WorkspaceScope.DEFAULT.id).size
            })
            ui.onNodeWithTag("locations_screen").performScrollToNode(hasTestTag("transfer_row_${event.id}"))
            ui.onNodeWithTag("transfer_row_${event.id}").assertExists()
            ui.onNodeWithText("Unassigned → North Clinic").assertExists()
            ui.onNodeWithText("Recorded by Fixture Operator").assertExists()
            ui.onNodeWithText("Approved move").assertExists()

            ui.onNodeWithTag("locations_screen").performScrollToNode(hasTestTag("location_row_${location.id}"))
            ui.waitUntil(10_000) {
                ui.onAllNodes(hasTestTag("location_counts_${location.id}") and hasText("1 assets · 1 available"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            click("location_assets_${location.id}")
            ui.onNodeWithTag("location_asset_roster").assertExists()
            ui.onNodeWithTag("location_asset_${asset.id}").assertExists()
            ui.onNodeWithTag("location_asset_tag_${asset.id}").assertTextEquals("0007")
            ui.onNodeWithTag("location_asset_serial_${asset.id}").assertTextEquals("0000123")
            click("location_assets_close")

            // Read the same immutable local event from the asset's details.
            ui.onNodeWithContentDescription("Back").performClick()
            click("nav_assets")
            click("asset_item_0007")
            ui.waitUntil(10_000) {
                ui.onAllNodes(hasTestTag("asset_transfer_history_button")).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithTag("asset_transfer_history_button").performScrollTo()
            click("asset_transfer_history_button")
            ui.waitUntil(10_000) {
                ui.onAllNodes(hasTestTag("asset_transfer_event_${event.id}"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithTag("asset_transfer_event_${event.id}").assertExists()
            ui.onNodeWithTag("transfer_reference_${event.id}")
                .assertTextEquals("Local reference: ${event.recordCode()}")
            ui.onNodeWithText("Unassigned → North Clinic").assertExists()
            ui.onNodeWithText("Recorded by Fixture Operator").assertExists()
            click("asset_transfer_history_close")
            ui.onNodeWithTag("asset_transfer_history_dialog").assertDoesNotExist()
        }
    }

    @Test fun locationsRemainInvisibleAfterWorkspaceSwitch() {
        val assetRepository = AssetRepository(db.assetDao())
        val locations = LocationTransferRepository(db)
        run {
            runBlocking {
                assertTrue(
                    locations.saveLocation(
                        WorkspaceScope.DEFAULT, null, null,
                        LocationDraft("Default-only site", "D-01"), { true }
                    ) is LocationResult.Saved
                )
            }
            val model = ViewModelProvider(
                store,
                AssetViewModel.provideFactory(assetRepository, FakeAuthGateway())
            )[AssetViewModel::class.java]
            ui.setContent {
                CompositionLocalProvider(LocalLocationTransferRepository provides locations) {
                    MyApplicationTheme(darkTheme = false) { TrackoraApp(model) }
                }
            }
            click("nav_settings")
            ui.onNodeWithTag("open_locations").performScrollTo()
            click("open_locations")
            val defaultLocation = runBlocking {
                locations.locations(WorkspaceScope.DEFAULT).first().single()
            }
            ui.onNodeWithTag("locations_screen")
                .performScrollToNode(hasTestTag("location_row_${defaultLocation.id}"))
            ui.onNodeWithText("Default-only site").assertExists()
            ui.onNodeWithTag("locations_search").performTextInput("missing")
            ui.onNodeWithText("Default-only site").assertDoesNotExist()
            ui.onNodeWithText("No locations match this search.").assertExists()
            ui.onNodeWithTag("locations_search").performTextClearance()
            ui.onNodeWithText("Default-only site").assertExists()

            model.setWorkspace(WorkspaceScope.GUEST)
            ui.waitUntil(10_000) { model.inventoryState.value.scope == WorkspaceScope.GUEST }
            click("nav_settings")
            ui.onNodeWithTag("open_locations").performScrollTo()
            click("open_locations")
            ui.onNodeWithText("Default-only site").assertDoesNotExist()
            assertTrue(runBlocking { locations.locations(WorkspaceScope.GUEST).first().isEmpty() })
            assertEquals("Default-only site", runBlocking {
                locations.locations(WorkspaceScope.DEFAULT).first().single().name
            })
        }
    }
}
