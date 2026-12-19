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
import com.example.ui.screens.LocalRepairRepository
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en")
class RepairsUiRobolectricTest {
    @get:Rule val ui = createComposeRule()

    private fun click(tag: String) {
        ui.waitUntil(10_000) {
            ui.onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithTag(tag).performClick()
    }

    private fun waitFor(tag: String) = ui.waitUntil(10_000) {
        ui.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun openingRepairTicketFromAssetDetailsMarksDeviceUnderMaintenance() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = AppDatabase.createInMemory(context)
        val assetRepository = AssetRepository(db.assetDao(), clock = { 100L }) { "asset-id" }
        val ids = AtomicInteger()
        val repairs = RepairRepository(db, clock = { 200L }) { "repair-${ids.incrementAndGet()}" }
        val store = ViewModelStore()
        try {
            val created = runBlocking {
                assetRepository.createAsset(
                    WorkspaceScope.DEFAULT.id,
                    AssetDraft(
                        assetTag = "0007", manufacturer = "Fixture", model = "Laptop",
                        serialNumber = "0000123", category = AssetCategory.LAPTOP,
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
                CompositionLocalProvider(LocalRepairRepository provides repairs) {
                    MyApplicationTheme(darkTheme = false) { TrackoraApp(model) }
                }
            }
            ui.waitUntil(10_000) { model.inventoryState.value.assets.any { it.id == asset.id } }

            // The workspace report starts empty.
            click("nav_settings")
            ui.onNodeWithTag("open_repairs").performScrollTo()
            click("open_repairs")
            waitFor("repairs_report_empty")
            click("repairs_back")

            // Open a ticket from the device's details.
            click("nav_assets")
            click("asset_item_0007")
            waitFor("asset_repairs_button")
            ui.onNodeWithTag("asset_repairs_button").performScrollTo()
            ui.onNodeWithTag("asset_repairs_button").assertTextEquals("Repairs (0)")
            click("asset_repairs_button")
            waitFor("repairs_empty")
            ui.onNodeWithTag("repairs_new_ticket").performScrollTo()
            click("repairs_new_ticket")
            ui.onNodeWithTag("repair_issue").performTextInput("Screen flicker")
            ui.onNodeWithTag("repair_cost").performTextInput("12.5")
            ui.onNodeWithTag("repair_save").performScrollTo()
            click("repair_save")

            ui.waitUntil(10_000) {
                ui.onAllNodes(hasTestTag("repair_error")).fetchSemanticsNodes().isNotEmpty() || runBlocking {
                    assetRepository.getAssetById(WorkspaceScope.DEFAULT.id, asset.id)?.availability
                } == AssetAvailability.MAINTENANCE.storageKey
            }
            ui.onAllNodes(hasTestTag("repair_error")).assertCountEquals(0)
            assertEquals(AssetAvailability.MAINTENANCE.storageKey, runBlocking {
                assetRepository.getAssetById(WorkspaceScope.DEFAULT.id, asset.id)?.availability
            })
            val ticket = runBlocking { repairs.allTickets(WorkspaceScope.DEFAULT).first().single() }
            assertEquals("Screen flicker", ticket.issue)
            assertEquals(12_500L, ticket.costMilli)
            assertEquals(RepairStatus.OPEN, ticket.repairStatus)
            assertEquals("0007", ticket.assetTag)
            assertEquals("0000123", ticket.serialNumber)
            waitFor("repair_ticket_${ticket.id}")
            ui.onNodeWithTag("repairs_notice").assertTextEquals("Repair saved.")
            ui.onNodeWithTag("repair_status_${ticket.id}").assertTextEquals("Open")
            // A second ticket cannot be opened while one is active.
            ui.onAllNodes(hasTestTag("repairs_new_ticket")).assertCountEquals(0)
            ui.onNodeWithTag("repair_update_${ticket.id}").assertExists()
            click("asset_repairs_close")
            ui.waitUntil(10_000) {
                ui.onAllNodes(hasTestTag("asset_repairs_button") and hasText("Repairs (1)"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
        } finally {
            store.clear()
            db.close()
        }
    }
}
