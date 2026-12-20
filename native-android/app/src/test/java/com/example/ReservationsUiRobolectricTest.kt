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
import com.example.ui.screens.LocalReservationRepository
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
class ReservationsUiRobolectricTest {
    @get:Rule val ui = createComposeRule()

    private fun click(tag: String) {
        ui.waitUntil(10_000) {
            ui.onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        // Invoke the click action directly: tall editor content can sit below the Robolectric viewport.
        ui.onNodeWithTag(tag).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    }

    private fun waitFor(tag: String) = ui.waitUntil(10_000) {
        ui.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun bookDeviceAndBlockOverlappingDates() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = AppDatabase.createInMemory(context)
        val assetRepository = AssetRepository(db.assetDao(), clock = { 100L }) { "asset-id" }
        val ids = AtomicInteger()
        val reservations = ReservationRepository(db, clock = { 200L }, today = { "2027-01-10" }) {
            "booking-${ids.incrementAndGet()}"
        }
        val store = ViewModelStore()
        try {
            val asset = (runBlocking {
                assetRepository.createAsset(WorkspaceScope.DEFAULT.id, AssetDraft(
                    assetTag = "0007", manufacturer = "Fixture", model = "Laptop", serialNumber = "0000123",
                    location = "Store", availability = AssetAvailability.AVAILABLE))
            } as AssetWriteResult.Success).asset
            val model = ViewModelProvider(store, AssetViewModel.provideFactory(assetRepository, FakeAuthGateway()))[AssetViewModel::class.java]
            ui.setContent {
                CompositionLocalProvider(
                    LocalReservationRepository provides reservations,
                    LocalLicenseToday provides { "2027-01-10" }
                ) { MyApplicationTheme(darkTheme = false) { TrackoraApp(model) } }
            }
            ui.waitUntil(10_000) { model.inventoryState.value.assets.any { it.id == asset.id } }

            click("nav_settings")
            ui.onNodeWithTag("open_reservations").performScrollTo()
            click("open_reservations")
            waitFor("reservations_empty")
            click("reservations_new")
            click("reservations_device_${asset.id}")
            waitFor("reservation_editor")
            ui.onNodeWithTag("reservation_recipient").performTextInput("Sara")
            ui.onNodeWithTag("reservation_pickup").performTextInput("2027-01-10")
            ui.onNodeWithTag("reservation_due").performTextInput("2027-01-12")
            click("reservation_save")

            ui.waitUntil(10_000) {
                ui.onAllNodes(hasTestTag("reservation_error")).fetchSemanticsNodes().isNotEmpty() ||
                    ui.onAllNodes(hasTestTag("reservations_notice")).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onAllNodes(hasTestTag("reservation_error")).fetchSemanticsNodes().firstOrNull()?.let {
                fail("Save failed: " + it.config.toString())
            }
            val booking = runBlocking { reservations.reservations(WorkspaceScope.DEFAULT).first().single() }
            assertEquals("Sara", booking.recipient)
            assertEquals("0007", booking.assetTag)
            waitFor("reservation_${booking.id}")
            ui.onNodeWithTag("reservations_notice").assertTextEquals("Reservation saved on this device.")
            ui.onNodeWithTag("reservations_ready").assertTextEquals("Pickup window open · 1")

            // An overlapping booking is flagged before saving and the button stays disabled.
            click("reservations_new")
            click("reservations_device_${asset.id}")
            waitFor("reservation_editor")
            ui.onNodeWithTag("reservation_recipient").performTextInput("Omar")
            ui.onNodeWithTag("reservation_pickup").performTextInput("2027-01-12")
            ui.onNodeWithTag("reservation_due").performTextInput("2027-01-14")
            waitFor("reservation_conflict")
            ui.onNodeWithTag("reservation_conflict").assertTextEquals("Already booked 2027-01-10 – 2027-01-12.")
            ui.onNodeWithTag("reservation_save").assertIsNotEnabled()
            assertEquals(1, runBlocking { reservations.reservations(WorkspaceScope.DEFAULT).first().size })
        } finally {
            store.clear()
            db.close()
        }
    }
}
