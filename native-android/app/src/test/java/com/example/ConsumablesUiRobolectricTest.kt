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
import com.example.ui.screens.LocalConsumableRepository
import com.example.ui.screens.LocalLicenseToday
import com.example.ui.screens.LocalReminderDatabase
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
class ConsumablesUiRobolectricTest {
    @get:Rule val ui = createComposeRule()

    private fun click(tag: String) {
        ui.waitUntil(10_000) { ui.onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun waitFor(tag: String) = ui.waitUntil(10_000) {
        ui.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun addItemStockOutAndSeeLowStockReminder() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = AppDatabase.createInMemory(context)
        val assetRepository = AssetRepository(db.assetDao(), clock = { 100L }) { "asset-id" }
        val ids = AtomicInteger()
        val stock = ConsumableRepository(db, clock = { 200L + ids.get() }) { "item-${ids.incrementAndGet()}" }
        val store = ViewModelStore()
        try {
            val model = ViewModelProvider(store, AssetViewModel.provideFactory(assetRepository, FakeAuthGateway()))[AssetViewModel::class.java]
            ui.setContent {
                CompositionLocalProvider(
                    LocalConsumableRepository provides stock,
                    LocalReminderDatabase provides db,
                    LocalLicenseToday provides { "2027-01-10" }
                ) { MyApplicationTheme(darkTheme = false) { TrackoraApp(model) } }
            }
            click("nav_settings")
            ui.onNodeWithTag("open_consumables").performScrollTo()
            click("open_consumables")
            waitFor("stock_empty")
            click("stock_add")
            waitFor("stock_add_form")
            ui.onNodeWithTag("stock_name").performTextInput("Toner")
            ui.onNodeWithTag("stock_location").performTextInput("Store")
            ui.onNodeWithTag("stock_opening").performTextInput("3")
            ui.onNodeWithTag("stock_minimum").performTextInput("2")
            click("stock_save_item")
            waitFor("stock_item_item-1")
            ui.onNodeWithTag("stock_notice").assertTextEquals("Stock saved.")
            ui.onNodeWithTag("stock_quantity_item-1", useUnmergedTree = true).assertTextEquals("On hand 3 · Minimum 2")

            click("stock_out_item-1")
            waitFor("stock_editor")
            ui.onNodeWithTag("stock_amount").performTextInput("2")
            click("stock_confirm")
            waitFor("stock_low_item-1")
            ui.onNodeWithTag("stock_quantity_item-1", useUnmergedTree = true).assertTextEquals("On hand 1 · Minimum 2")
            ui.onAllNodes(hasTestTag("stock_error")).assertCountEquals(0)
            assertEquals(1L, runBlocking { stock.items(WorkspaceScope.DEFAULT).first().single().quantity })

            click("stock_back")
            ui.onNodeWithTag("open_reminders").performScrollTo()
            click("open_reminders")
            waitFor("reminder_stock_item-1")
            ui.onNodeWithTag("reminder_detail_item-1", useUnmergedTree = true).assertTextEquals("1 below minimum")
            ui.onNodeWithTag("reminders_summary").assertTextEquals("Needs action · 0 · Coming up · 1")
        } finally {
            store.clear()
            db.close()
        }
    }
}
