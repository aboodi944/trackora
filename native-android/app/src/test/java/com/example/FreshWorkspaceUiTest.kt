package com.example

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.AssetRepository
import com.example.data.WorkspaceScope
import com.example.ui.AssetViewModel
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FreshWorkspaceUiTest {
    @get:Rule val ui = createComposeRule()

    private fun emptyForm() {
        ui.onNodeWithTag("home_empty_card").assertIsDisplayed()
        ui.onNodeWithTag("home_add_asset_button").performClick()
        for (field in listOf("asset_tag", "manufacturer", "model", "serial", "location")) {
            val node = ui.onNodeWithTag("input_$field").performScrollTo().assertIsDisplayed()
            assertEquals(field, "", node.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        }
    }

    private fun switchWithDraft(dark: Boolean) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = AppDatabase.createInMemory(context)
        val store = ViewModelStore()
        try {
            val gateway = FakeAuthGateway("ownerA")
            val factory = AssetViewModel.provideFactory(AssetRepository(db.assetDao()), gateway)
            val model = ViewModelProvider(store, factory)[AssetViewModel::class.java]
            ui.setContent { MyApplicationTheme(darkTheme = dark) { TrackoraApp(model) } }
            emptyForm()
            val draft = "0000817"
            ui.onNodeWithTag("input_serial").performScrollTo().performTextInput(draft)
            ui.onNodeWithText(draft).assertIsDisplayed()
            ui.runOnIdle {
                assertEquals(WorkspaceScope.Account("ownerA"), model.inventoryState.value.scope)
                gateway.currentUid = "ownerB"
                requireNotNull(gateway.listener).invoke("ownerB", null)
                val next = model.inventoryState.value
                assertEquals(WorkspaceScope.Account("ownerB"), next.scope)
                assertEquals(0, next.assets.size)
                assertEquals(0, next.pendingMutationCount)
            }
            ui.onNodeWithTag("input_serial").assertDoesNotExist()
            ui.onNodeWithText(draft).assertDoesNotExist()
            emptyForm()
        } finally {
            store.clear()
            db.close()
        }
    }

    @Test @Config(qualifiers = "en")
    fun newOwnerStartsEmptyInLightMode() = switchWithDraft(false)

    @Test @Config(qualifiers = "ar-ldrtl")
    fun newOwnerStartsEmptyInArabicDarkMode() = switchWithDraft(true)
}
