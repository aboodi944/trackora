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
import com.example.ui.screens.LocalLicenseRepository
import com.example.ui.screens.LocalLicenseToday
import com.example.ui.screens.LocalLicenseSeatRepository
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
class LicensesUiRobolectricTest {
    private val ui = createComposeRule()
    private lateinit var db: AppDatabase
    private val store = ViewModelStore()

    // Stop Compose collectors before closing the in-memory fixture.
    @get:Rule
    val rules: TestRule = RuleChain.outerRule(object : ExternalResource() {
        override fun after() {
            try {
                store.clear()
            } finally {
                if (this@LicensesUiRobolectricTest::db.isInitialized) db.close()
            }
        }
    }).around(ui)

    private fun click(tag: String) {
        ui.waitUntil(10_000) {
            ui.onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithTag(tag).performClick()
    }

    private fun waitFor(tag: String) = ui.waitUntil(10_000) {
        ui.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun addLicenseShowsSeatsCostAndRenewalWarning() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AppDatabase.createInMemory(context)
        val assetRepository = AssetRepository(db.assetDao(), clock = { 100L }) { "asset-id" }
        val ids = AtomicInteger()
        val licenses = LicenseRepository(db, clock = { 200L }) { "license-${ids.incrementAndGet()}" }
        val seats = LicenseSeatRepository(db)
        val model = ViewModelProvider(
            store,
            AssetViewModel.provideFactory(assetRepository, FakeAuthGateway())
        )[AssetViewModel::class.java]
        ui.setContent {
            CompositionLocalProvider(
                LocalLicenseRepository provides licenses,
                LocalLicenseSeatRepository provides seats,
                LocalLicenseToday provides { "2027-02-20" }
            ) {
                MyApplicationTheme(darkTheme = false) { TrackoraApp(model) }
            }
        }
        click("nav_settings")
        ui.onNodeWithTag("open_licenses").performScrollTo()
        click("open_licenses")
        waitFor("licenses_empty")
        click("licenses_add")
        waitFor("license_form")
        ui.onNodeWithTag("license_name").performTextInput("Microsoft 365")
        ui.onNodeWithTag("license_vendor").performTextInput("Microsoft")
        click("license_category_PRODUCTIVITY")
        ui.onNodeWithTag("license_total_seats").performScrollTo().performTextInput("50")
        ui.onNodeWithTag("license_used_seats").performScrollTo().performTextInput("38")
        ui.onNodeWithTag("license_cost").performScrollTo().performTextInput("1200.5")
        ui.onNodeWithTag("license_renewal").performScrollTo().performTextInput("2027-03-01")
        ui.onNodeWithTag("license_save").performScrollTo()
        click("license_save")

        // onDone closes the form only after the save call completes. Avoid blocking
        // Room reads inside the Compose polling loop; verify persistence directly below.
        ui.waitUntil(10_000) {
            ui.onAllNodes(hasTestTag("license_error")).fetchSemanticsNodes().isNotEmpty() ||
                ui.onAllNodes(hasTestTag("license_form")).fetchSemanticsNodes().isEmpty()
        }
        ui.onAllNodes(hasTestTag("license_error")).assertCountEquals(0)
        val saved = runBlocking { licenses.licenses(WorkspaceScope.DEFAULT).first().single() }
        assertEquals("Microsoft 365", saved.name)
        assertEquals(1_200_500L, saved.annualCostMilli)
        val list = ui.onNodeWithTag("licenses_screen")
        list.assertIsDisplayed().performScrollToIndex(0)
        try {
            // The Room-backed summary must actually reflect the saved row before
            // looking for a lazily composed card that may be below the viewport.
            ui.waitUntil(10_000) {
                ui.onAllNodes(hasTestTag("licenses_seats_summary") and hasText("38 / 50 seats in use"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithTag("licenses_seats_summary").assertTextEquals("38 / 50 seats in use")
            ui.onNodeWithTag("licenses_annual_spend").assertTextEquals("Annual cost: 1200.5")
            ui.onNodeWithTag("licenses_attention").assertTextEquals("1 need renewal attention")
            list.performScrollToNode(hasTestTag("licenses_notice"))
            ui.onNodeWithTag("licenses_notice").assertTextEquals("License saved.")
            list.performScrollToNode(hasTestTag("license_${saved.id}"))
            ui.onNodeWithTag("license_${saved.id}").assertIsDisplayed()
            ui.onNodeWithTag("license_renewal_${saved.id}", useUnmergedTree = true)
                .assertTextEquals("Renewal due in 9 days")
        } catch (failure: AssertionError) {
            throw AssertionError(
                "Saved license ${saved.id} not rendered as expected. " +
                    "Rows=${runBlocking { licenses.licenses(WorkspaceScope.DEFAULT).first().map { it.id } }}\n" +
                    ui.onRoot().printToString().take(6000), failure)
        } catch (failure: ComposeTimeoutException) {
            throw AssertionError(
                "Timed out waiting for saved license ${saved.id} summary. " +
                    "Rows=${runBlocking { licenses.licenses(WorkspaceScope.DEFAULT).first().map { it.id } }}\n" +
                    ui.onRoot().printToString().take(6000), failure)
        }
    }
}
