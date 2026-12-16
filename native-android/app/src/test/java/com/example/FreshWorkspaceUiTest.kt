package com.example

import androidx.compose.runtime.CompositionLocalProvider
import com.example.ui.screens.LocalAssetScanner
import com.example.ui.screens.ScanField
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.performTextReplacement
import com.example.data.AssetDraft
import com.example.data.AssetWriteResult
import kotlinx.coroutines.runBlocking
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

    private fun field(name: String) = ui.onNodeWithTag("input_$name").performScrollTo()
        .fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun tap(name: String) = ui.onNodeWithTag(name).performScrollTo().performClick()

    private fun withScanner(scanner: suspend (Context) -> String?, block: (FakeAuthGateway, AssetViewModel) -> Unit) {
        val db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext<Context>())
        val store = ViewModelStore()
        try {
            val gateway = FakeAuthGateway("ownerA")
            val factory = AssetViewModel.provideFactory(AssetRepository(db.assetDao()), gateway)
            val model = ViewModelProvider(store, factory)[AssetViewModel::class.java]
            ui.setContent {
                CompositionLocalProvider(LocalAssetScanner provides scanner) {
                    MyApplicationTheme(darkTheme = false) { TrackoraApp(model) }
                }
            }
            emptyForm()
            block(gateway, model)
        } finally {
            store.clear()
            db.close()
        }
    }

    @Test fun scanRequiresConfirmationAndTargetsOnlyTheRequestedField() {
        var payload: String? = "0000931a"
        withScanner({ payload }) { _, model ->
            ui.onNodeWithTag("input_asset_tag").performScrollTo().performTextInput("IT-08")
            tap("scan_serial")
            ui.onNodeWithTag("scan_cancel").performClick()
            assertEquals("", field("serial"))
            tap("scan_serial")
            ui.onNodeWithTag("scan_use").performClick()
            assertEquals("0000931a", field("serial"))
            assertEquals("IT-08", field("asset_tag"))
            payload = "0007-A"
            tap("scan_tag")
            ui.onNodeWithTag("scan_use").performClick()
            assertEquals("0007-A", field("asset_tag"))
            assertEquals("0000931a", field("serial"))
            payload = null
            tap("scan_serial")
            ui.onNodeWithTag("scan_use").assertDoesNotExist()
            assertEquals("0000931a", field("serial"))
            assertEquals(0, model.inventoryState.value.assets.size)
            assertEquals(0, model.inventoryState.value.pendingMutationCount)
        }
    }

    @Test fun lateScanIsDiscardedAfterOwnerSwitch() {
        val pending = CompletableDeferred<String>()
        var started = false
        withScanner({ started = true; pending.await() }) { gateway, _ ->
            tap("scan_serial")
            ui.runOnIdle {
                assertTrue(started)
                gateway.currentUid = "ownerB"
                requireNotNull(gateway.listener).invoke("ownerB", null)
                pending.complete("004321")
            }
            ui.onNodeWithTag("scan_use").assertDoesNotExist()
            ui.onNodeWithText("004321").assertDoesNotExist()
            emptyForm()
        }
    }

    @Test @Config(qualifiers = "ar-ldrtl")
    fun scannerErrorAllowsManualEntry() {
        withScanner({ error("unavailable") }) { _, _ ->
            tap("scan_serial")
            ui.onNodeWithText("تعذّر تشغيل الماسح", substring = true).assertExists()
            ui.onNodeWithTag("input_serial").performScrollTo().performTextInput("0001")
            assertEquals("0001", field("serial"))
            ui.onNodeWithText("تعذّر تشغيل الماسح", substring = true).assertDoesNotExist()
            assertEquals("", field("asset_tag"))
        }
    }

    @Test fun scannedIdentifiersNeverGetSilentlyTruncated() {
        assertTrue(ScanField.TAG.accepts("A".repeat(80)))
        assertTrue(ScanField.SERIAL.accepts("0".repeat(128)))
        assertFalse(ScanField.TAG.accepts("A".repeat(81)))
        assertFalse(ScanField.SERIAL.accepts("0".repeat(129)))
        for (bad in listOf("", " ", " 004", "00\n2", "00\u202E2", "x\u0000y")) {
            assertFalse(ScanField.TAG.accepts(bad))
            assertFalse(ScanField.SERIAL.accepts(bad))
        }
    }

    @Test fun excessiveManualInputIsEditableAndCannotBeSaved() {
        withScanner({ null }) { _, model ->
            val serial = "0".repeat(129)
            val fieldNode = ui.onNodeWithTag("input_serial")
            fieldNode.performScrollTo().performTextReplacement(serial)
            assertEquals(serial, field("serial"))
            ui.onNodeWithText("Maximum 128 characters").assertExists()
            ui.onNodeWithTag("save_asset_button").assertIsNotEnabled()
            fieldNode.performScrollTo().performTextReplacement(serial.take(128))
            ui.onNodeWithTag("save_asset_button").assertIsEnabled()
            ui.onNodeWithText("Maximum 128 characters").assertDoesNotExist()
            assertEquals(0, model.inventoryState.value.pendingMutationCount)
        }
    }

    @Test fun oversizedDraftNeverEntersTheUploadQueue() {
        val db = AppDatabase.createInMemory(ApplicationProvider.getApplicationContext<Context>())
        try {
            runBlocking {
                val repo = AssetRepository(db.assetDao())
                val owner = WorkspaceScope.Account("ownerA").id
                val edge = AssetDraft("A".repeat(80), "B".repeat(120), "C".repeat(160),
                    "0".repeat(128), "D".repeat(200))
                val invalid = listOf(edge.copy(assetTag = edge.assetTag + "1"),
                    edge.copy(manufacturer = edge.manufacturer + "1"), edge.copy(model = edge.model + "1"),
                    edge.copy(serialNumber = edge.serialNumber + "1"), edge.copy(location = edge.location + "1"))
                for (draft in invalid) assertTrue(repo.createAsset(owner, draft) is AssetWriteResult.ValidationFailed)
                assertTrue(repo.getPendingMutations(owner).isEmpty())
                val saved = (repo.createAsset(owner, edge) as AssetWriteResult.Success).asset
                val queue = repo.getPendingMutations(owner)
                assertEquals(1, queue.size)
                for (draft in invalid) {
                    assertTrue(repo.updateAsset(owner, saved.id, saved.version, draft) is AssetWriteResult.ValidationFailed)
                }
                assertEquals(saved, repo.getAssetById(owner, saved.id))
                assertEquals(queue, repo.getPendingMutations(owner))
            }
        } finally {
            db.close()
        }
    }
}
