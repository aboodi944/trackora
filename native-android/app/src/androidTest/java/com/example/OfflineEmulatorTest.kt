package com.example

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Use only on a fresh, isolated emulator with no backend. Never touch existing inventory. */
class OfflineEmulatorTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun isolated() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("isolated") == "yes")
        assertTrue(BuildConfig.DEBUG)
        assertFalse(BuildConfig.LEGACY_CONFIGURED)
        assertEquals("com.trackora.itassets.debug", ui.activity.packageName)
    }

    private fun node(tag: String) = ui.onNodeWithTag(tag)
    private fun waitForTag(tag: String) {
        ui.waitUntil(20000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().size == 1 }
    }

    private fun checkInventory() {
        waitForTag("home_overview_card")
        node("nav_assets").performClick()
        waitForTag("asset_item_EMU-701")
        node("asset_item_EMU-701").performClick()
        waitForTag("detail_serial_value")
        node("detail_serial_value").assertTextEquals("000719")
    }

    @Test fun blankFormAndOfflineCreate() {
        isolated()
        waitForTag("home_empty_card")
        node("home_add_asset_button").performClick()
        waitForTag("input_asset_tag")
        val values = mapOf("input_asset_tag" to "EMU-701", "input_manufacturer" to "Test",
            "input_model" to "Offline", "input_serial" to "000719", "input_location" to "Lab")
        for (field in values.keys) {
            assertEquals("", node(field).fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        }
        node("save_asset_button").performScrollTo().performClick()
        for (id in listOf(R.string.error_tag_required, R.string.error_manufacturer_required, R.string.error_model_required)) {
            val message = ui.activity.getString(id)
            ui.waitUntil(10000) { ui.onAllNodesWithText(message, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        }
        for ((field, value) in values) node(field).performScrollTo().performTextReplacement(value)
        node("save_asset_button").performScrollTo().performClick()
        checkInventory()
    }

    // Run in a second instrumentation process after force-stopping only the disposable app.
    @Test fun savedRecordAfterProcessRestart() {
        isolated()
        checkInventory()
    }
}
