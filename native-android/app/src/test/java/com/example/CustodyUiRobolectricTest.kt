package com.example

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.example.data.*
import com.example.ui.AssetViewModel
import com.example.ui.screens.LocalCustodyPeopleRepository
import com.example.ui.screens.LocalCustodyRepository
import com.example.ui.screens.LocalPeopleRepository
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en")
class CustodyUiRobolectricTest {
    @get:Rule val ui = createComposeRule()

    @Test fun signedHandoverAndReturnAreUsableFromMore() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val inventory = AppDatabase.createInMemory(context)
        val directory = PeopleDatabase.inMemory(context)
        val owner = WorkspaceScope.Account("custody-ui")
        val people = PeopleRepository(directory) { s, id -> inventory.custodyDao().activeForPerson(s.id, id) }
        var sequence = 0
        val custody = CustodyRepository(inventory, people) { "ui-event-${++sequence}" }
        val store = ViewModelStore()
        try {
            runBlocking {
                people.save(owner, null, PersonDraft("Fixture Employee", "E-01"), 1) { true }
                AssetRepository(inventory.assetDao(), clock = { 2 }).createAsset(
                    owner.id, AssetDraft("LT-0007", "Framework", "16", "00007"))
            }
            val model = ViewModelProvider(store, AssetViewModel.provideFactory(
                AssetRepository(inventory.assetDao()), FakeAuthGateway(owner.uid)))[AssetViewModel::class.java]
            ui.setContent {
                CompositionLocalProvider(
                    LocalPeopleRepository provides people,
                    LocalCustodyPeopleRepository provides people,
                    LocalCustodyRepository provides custody
                ) { MyApplicationTheme { TrackoraApp(model) } }
            }
            ui.waitUntil(10_000) { model.inventoryState.value.scope == owner && model.inventoryState.value.assets.size == 1 }
            fun click(tag: String, scroll: Boolean = false) {
                ui.waitUntil(10_000) { ui.onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
                val node = ui.onNodeWithTag(tag)
                if (scroll) node.performScrollTo().performClick() else node.performClick()
            }
            click("nav_settings"); click("open_custody", scroll = true); click("custody_new", scroll = true)
            ui.onNodeWithTag("custody_save").assertIsNotEnabled()
            click("custody_asset_${model.inventoryState.value.assets.single().id}")
            click("custody_person_${runBlocking { people.load(owner) { true }!!.single().id }}", scroll = true)
            ui.onNodeWithTag("custody_condition").performScrollTo().performTextInput("Good")
            ui.onNodeWithTag("custody_issuer").performScrollTo().performTextInput("IT Supervisor")
            ui.onNodeWithTag("custody_signature_person").performScrollTo().performTouchInput {
                swipe(Offset(12f, 35f), Offset(220f, 70f), 300)
            }
            ui.onNodeWithTag("custody_signature_issuer").performScrollTo().performTouchInput {
                swipe(Offset(15f, 80f), Offset(210f, 30f), 300)
            }
            click("custody_save")
            ui.waitUntil(10_000) { runBlocking { custody.active(owner).first().size == 1 } }
            ui.onNodeWithTag("custody_active_${model.inventoryState.value.assets.single().id}").performScrollTo().assertIsDisplayed()
            assertEquals(AssetAvailability.ASSIGNED.storageKey,
                runBlocking { inventory.assetDao().deviceRow(owner.id, model.inventoryState.value.assets.single().id)!!.visible().availability })
            click("custody_return_${model.inventoryState.value.assets.single().id}", scroll = true)
            ui.onNodeWithTag("custody_condition").performScrollTo().performTextInput("Returned good")
            ui.onNodeWithTag("custody_issuer").performScrollTo().performTextInput("IT Supervisor")
            ui.onNodeWithTag("custody_signature_person").performScrollTo().performTouchInput {
                swipe(Offset(12f, 35f), Offset(220f, 70f), 300)
            }
            ui.onNodeWithTag("custody_signature_issuer").performScrollTo().performTouchInput {
                swipe(Offset(15f, 80f), Offset(210f, 30f), 300)
            }
            click("custody_save")
            ui.waitUntil(10_000) { runBlocking { custody.active(owner).first().isEmpty() } }
            val events = runBlocking { custody.history(owner).first() }
            assertEquals(listOf(CustodyEvent.RETURN, CustodyEvent.ASSIGN), events.map { it.kind })
            assertEquals(AssetAvailability.AVAILABLE.storageKey,
                runBlocking { inventory.assetDao().deviceRow(owner.id, model.inventoryState.value.assets.single().id)!!.visible().availability })
            ui.onNodeWithTag("custody_pdf_${events.first().id}").performScrollTo().assertIsDisplayed()
            ui.onNodeWithTag("custody_code_${events.first().id}").performScrollTo()
                .assertTextContains("T2C-", substring = true)
            ui.onNodeWithTag("custody_reference_${events.first().id}").performScrollTo()
                .assertTextContains(events.last().id, substring = true)
        } finally { store.clear(); directory.close(); inventory.close() }
    }
    @Test fun signedBatchHandoverAndReturnShowSharedReference() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val inventory = AppDatabase.createInMemory(context)
        val directory = PeopleDatabase.inMemory(context)
        val owner = WorkspaceScope.Account("custody-ui")
        val people = PeopleRepository(directory) { s, id -> inventory.custodyDao().activeForPerson(s.id, id) }
        var sequence = 0
        val custody = CustodyRepository(inventory, people) { "ui-event-${++sequence}" }
        val store = ViewModelStore()
        try {
            runBlocking {
                people.save(owner, null, PersonDraft("Fixture Employee", "E-01"), 1) { true }
                AssetRepository(inventory.assetDao(), clock = { 2 }).createAsset(
                    owner.id, AssetDraft("LT-0007", "Framework", "16", "00007"))
                AssetRepository(inventory.assetDao(), clock = { 3 }).createAsset(
                    owner.id, AssetDraft("LT-0008", "Framework", "13", "00008"))
            }
            val model = ViewModelProvider(store, AssetViewModel.provideFactory(
                AssetRepository(inventory.assetDao()), FakeAuthGateway(owner.uid)))[AssetViewModel::class.java]
            ui.setContent {
                CompositionLocalProvider(
                    LocalPeopleRepository provides people,
                    LocalCustodyPeopleRepository provides people,
                    LocalCustodyRepository provides custody
                ) { MyApplicationTheme { TrackoraApp(model) } }
            }
            ui.waitUntil(10_000) { model.inventoryState.value.scope == owner && model.inventoryState.value.assets.size == 2 }
            fun click(tag: String, scroll: Boolean = false) {
                ui.waitUntil(10_000) { ui.onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
                val node = ui.onNodeWithTag(tag)
                if (scroll) node.performScrollTo().performClick() else node.performClick()
            }
            click("nav_settings"); click("open_custody", scroll = true); click("custody_new", scroll = true)
            ui.onNodeWithTag("custody_save").assertIsNotEnabled()
            val selected = model.inventoryState.value.assets.sortedBy { it.assetTag }
            selected.forEach { click("custody_asset_${it.id}", scroll = true) }
            click("custody_person_${runBlocking { people.load(owner) { true }!!.single().id }}", scroll = true)
            ui.onNodeWithTag("custody_condition").performScrollTo().performTextInput("Good")
            ui.onNodeWithTag("custody_issuer").performScrollTo().performTextInput("IT Supervisor")
            ui.onNodeWithTag("custody_signature_person").performScrollTo().performTouchInput {
                swipe(Offset(12f, 35f), Offset(220f, 70f), 300)
            }
            ui.onNodeWithTag("custody_signature_issuer").performScrollTo().performTouchInput {
                swipe(Offset(15f, 80f), Offset(210f, 30f), 300)
            }
            click("custody_save")
            ui.waitUntil(10_000) { runBlocking { custody.active(owner).first().size == 2 } }
            ui.onNodeWithTag("custody_active_${selected.first().id}").performScrollTo().assertIsDisplayed()
            assertEquals(AssetAvailability.ASSIGNED.storageKey,
                runBlocking { inventory.assetDao().deviceRow(owner.id, selected.first().id)!!.visible().availability })
            click("custody_return_${selected.first().id}", scroll = true)
            click("custody_asset_${selected.last().id}", scroll = true)
            ui.onNodeWithTag("custody_condition").performScrollTo().performTextInput("Returned good")
            ui.onNodeWithTag("custody_issuer").performScrollTo().performTextInput("IT Supervisor")
            ui.onNodeWithTag("custody_signature_person").performScrollTo().performTouchInput {
                swipe(Offset(12f, 35f), Offset(220f, 70f), 300)
            }
            ui.onNodeWithTag("custody_signature_issuer").performScrollTo().performTouchInput {
                swipe(Offset(15f, 80f), Offset(210f, 30f), 300)
            }
            click("custody_save")
            ui.waitUntil(10_000) { runBlocking { custody.active(owner).first().isEmpty() } }
            val events = runBlocking { custody.history(owner).first() }
            assertEquals(4, events.size)
            val returns = events.filter { it.kind == CustodyEvent.RETURN }
            val assignments = events.filter { it.kind == CustodyEvent.ASSIGN }
            assertEquals(2, returns.size)
            assertEquals(2, assignments.size)
            assertNotNull(returns.first().batchId)
            assertEquals(1, returns.map { it.batchId }.distinct().size)
            assertEquals(assignments.map { it.id }.toSet(), returns.mapNotNull { it.assignmentEventId }.toSet())
            assertEquals(AssetAvailability.AVAILABLE.storageKey,
                runBlocking { inventory.assetDao().deviceRow(owner.id, selected.first().id)!!.visible().availability })
            ui.onNodeWithTag("custody_screen").performScrollToNode(hasTestTag("custody_batch_${returns.first().id}"))
            ui.onNodeWithTag("custody_batch_${returns.first().id}").performScrollTo()
                .assertTextContains(returns.first().batchId!!, substring = true)
            ui.onNodeWithTag("custody_reference_${returns.first().id}").performScrollTo()
                .assertTextContains(returns.first().assignmentEventId!!, substring = true)
            val batchPdfTag = "custody_batch_pdf_${returns.first().batchId}"
            ui.onNodeWithTag("custody_screen").performScrollToNode(hasTestTag(batchPdfTag))
            ui.onNodeWithTag(batchPdfTag).assertIsDisplayed().assertTextContains("Save batch PDF (2 items)")
        } finally { store.clear(); directory.close(); inventory.close() }
    }
}
