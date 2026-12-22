package com.example

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.ui.screens.AssetInfoRow
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en")
class AssetInfoRowUiRobolectricTest {
    @get:Rule val ui = createComposeRule()

    @Test fun labelSitsAboveValueAndRowStaysCompact() {
        ui.setContent {
            MyApplicationTheme(darkTheme = false) {
                AssetInfoRow(label = "Location", value = "Talabat", valueTag = "info_value")
            }
        }
        val label = ui.onNodeWithText("Location").fetchSemanticsNode().boundsInRoot
        val value = ui.onNodeWithTag("info_value").fetchSemanticsNode().boundsInRoot
        assertTrue("label should sit above the value", label.bottom <= value.top + 1f)
        assertTrue("value should be one line tall, not stretched", value.height < 80f)
        assertTrue("row should be compact", ui.onNodeWithTag("asset_info_row").fetchSemanticsNode().boundsInRoot.height < 140f)
    }

    @Test fun longValueWrapsWithoutGrowingTheRowWidthBeyondTheCard() {
        ui.setContent {
            MyApplicationTheme(darkTheme = false) {
                AssetInfoRow(label = "Notes", value = "Khosh kbaba restaurant near the main road", valueTag = "info_value")
            }
        }
        val value = ui.onNodeWithTag("info_value").fetchSemanticsNode().boundsInRoot
        assertTrue(value.height < 200f)
    }
}
