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
import com.example.ui.screens.LocalAssetScanner
import com.example.ui.screens.LocalAuditRepository
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en")
class AuditsUiRobolectricTest {
    @get:Rule val ui = createComposeRule()

    @Test fun auditTabStartsVerifiesAndCompletesExistingInventoryWithoutChangingIt() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val inventory = AppDatabase.createInMemory(context)
        val audits = AuditDatabase.inMemory(context)
        val repo = AuditRepository(audits)
        val store = ViewModelStore()
        val owner = WorkspaceScope.Account("audit-owner")
        try {
            val assetRepo = AssetRepository(inventory.assetDao())
            runBlocking {
                assertTrue(assetRepo.createAsset(owner.id, AssetDraft(assetTag = "AUDIT-001", manufacturer = "Test", model = "Laptop", serialNumber = "00001", location = "Lab")) is AssetWriteResult.Success)
            }
            val model = ViewModelProvider(store, AssetViewModel.provideFactory(assetRepo, FakeAuthGateway(owner.uid)))[AssetViewModel::class.java]
            ui.setContent {
                CompositionLocalProvider(LocalAuditRepository provides repo, LocalAssetScanner provides { "00001" }) {
                    MyApplicationTheme(darkTheme = false) { TrackoraApp(model) }
                }
            }
            ui.waitUntil(timeoutMillis = 10_000) { model.inventoryState.value.scope == owner && model.inventoryState.value.assets.size == 1 }
            val before = model.inventoryState.value.assets.single()
            ui.onNodeWithTag("nav_audits").performClick()
            fun click(tag: String) {
                ui.waitUntil(timeoutMillis = 10_000) { ui.onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithTag(tag).performScrollTo().performClick()
            }
            click("audit_start_button")
            click("audit_camera_button")
            ui.waitUntil(timeoutMillis = 10_000) {
                ui.onAllNodes(hasTestTag("audit_scan_status")).fetchSemanticsNodes().isNotEmpty()
            }
            ui.onNodeWithTag("audit_scan_status").assertTextEquals("Asset verified")
            ui.onNodeWithTag("audit_screen").performScrollToNode(hasTestTag("audit_review_button"))
            click("audit_review_button")
            ui.onNodeWithTag("audit_complete_button").performClick()
            ui.waitUntil(timeoutMillis = 10_000) { ui.onAllNodes(hasTestTag("audit_report_dialog")).fetchSemanticsNodes().isNotEmpty() }
            val saved = runBlocking { repo.load(owner) { true }!! }
            assertNull(saved.draft)
            assertEquals(1, saved.history.single().verifiedCount)
            assertEquals(0, saved.history.single().missingCount)
            assertEquals(before, model.inventoryState.value.assets.single())
        } finally {
            store.clear()
            audits.close()
            inventory.close()
        }
    }
}
