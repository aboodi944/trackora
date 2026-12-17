package com.example.ui.update

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en")
class PlayUpdatesUiTest {
    @get:Rule val ui = createComposeRule()

    @Test fun updateDialogIsOptionalAndCanBeDismissed() {
        val visible = mutableStateOf(true)
        var later = 0
        ui.setContent {
            MyApplicationTheme(darkTheme = false) {
                if (visible.value) UpdateAvailableDialog(50, { later++; visible.value = false }, { false })
            }
        }
        ui.onNodeWithTag("update_available_dialog").assertIsDisplayed()
        ui.onNodeWithTag("update_later").performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
        assertEquals(1, later)
        ui.onNodeWithTag("update_available_dialog").assertDoesNotExist()
    }

    @Test fun storeFailureIsVisibleAndRetryCanOpen() {
        val visible = mutableStateOf(true)
        var opens = 0
        ui.setContent {
            MyApplicationTheme(darkTheme = false) {
                if (visible.value) UpdateAvailableDialog(50, { visible.value = false }, {
                    opens++
                    if (opens > 1) { visible.value = false; true } else false
                })
            }
        }
        ui.onNodeWithTag("update_open_play").performSemanticsAction(SemanticsActions.OnClick)
        ui.onNodeWithTag("update_open_failed").assertIsDisplayed()
        ui.onNodeWithTag("update_open_play").performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
        assertEquals(2, opens)
        ui.onNodeWithTag("update_available_dialog").assertDoesNotExist()
    }

    @Test fun manualStoreActionShowsInstalledVersionAndError() {
        var clicks = 0
        ui.setContent {
            MyApplicationTheme(darkTheme = false) { AppUpdatesCard("2.0.0-alpha06", 49) { clicks++; false } }
        }
        ui.onNodeWithTag("installed_version").assertTextContains("2.0.0-alpha06", substring = true)
        ui.onNodeWithTag("check_updates").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        ui.onNodeWithTag("update_open_failed").assertIsDisplayed()
        assertEquals(1, clicks)
    }
}
